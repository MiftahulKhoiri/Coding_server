"""Unggah & unduh file biner antara HP dan proyek.

Prinsip (Pi 3 hanya punya RAM 1 GB):
- Isi file tidak pernah ditampung di RAM: unggahan ditulis per blok ke file sementara, ZIP dibuat sambil dikirim.
- Unggahan memakai body mentah, bukan multipart: parser multipart Starlette menampung file di folder sementara
  sistem (/tmp, di Raspberry Pi OS biasanya tmpfs = RAM) SEBELUM endpoint berjalan, jadi batas ukuran, izin, dan
  konflik nama baru bisa diperiksa setelah seluruh file terlanjur diterima.
- Semua path lewat FileService.resolve (anti traversal & symlink keluar proyek).
"""
from __future__ import annotations

import hashlib
import os
import shutil
import stat
import time
import unicodedata
import uuid
import zipfile
from collections.abc import AsyncIterable, Iterator
from pathlib import Path, PurePosixPath

from starlette.concurrency import run_in_threadpool
from starlette.responses import StreamingResponse

from backend.config import Settings
from backend.core.exceptions import AppError, Conflict, NotFound, PathSecurityError
from backend.services.file_service import NAME_MAX_BYTES, FileService

MB = 1024 * 1024
WRITE_BLOCK = MB                 # unggahan ditulis per blok ini (= pemakaian RAM per unggahan)
READ_BLOCK = 256 * 1024
DISK_RESERVE = 64 * MB           # sisa disk yang selalu dijaga agar DB/log server tetap bisa menulis
STALE_SECONDS = 24 * 3600        # sisa unggahan karena server mati mendadak dibersihkan setelah ini
MAX_ZIP_ENTRIES = 20_000
CONFLICT_POLICIES = ("error", "rename", "overwrite")
# Sudah terkompresi: dikompres ulang hanya membuang CPU.
STORED_EXT = {".zip", ".gz", ".tgz", ".xz", ".bz2", ".zst", ".7z", ".rar", ".apk", ".jar", ".aar", ".png", ".jpg", ".jpeg",
              ".gif", ".webp", ".heic", ".mp3", ".m4a", ".ogg", ".opus", ".mp4", ".mkv", ".webm", ".mov", ".woff", ".woff2"}


def _printable(name: str) -> str:
    """Nama file Linux boleh berisi byte bukan UTF-8 (surrogate di Python); header & ZIP butuh teks yang sah."""
    return name.encode("utf-8", "surrogateescape").decode("utf-8", "replace")


def safe_upload_name(raw: str) -> str:
    """Nama file dari klien tidak dipercaya: ambil nama dasarnya saja, tolak yang tidak bisa dipakai."""
    name = (raw or "").replace("\\", "/").rsplit("/", 1)[-1].strip()
    if name in ("", ".", ".."):
        raise AppError("Nama file kosong atau tidak valid", code="bad_filename")
    if any(unicodedata.category(c) in ("Cc", "Cs") for c in name):
        raise AppError("Nama file mengandung karakter kontrol", code="bad_filename")
    if len(name.encode("utf-8")) > NAME_MAX_BYTES:
        raise AppError(f"Nama file terlalu panjang (maks {NAME_MAX_BYTES} byte)", code="name_too_long")
    return name


def numbered_name(name: str, n: int) -> str:
    """'foto.jpg' → 'foto (1).jpg'; ekstensi dipertahankan & hasil tetap ≤ 255 byte."""
    p = PurePosixPath(name)
    suffix = p.suffix
    if PurePosixPath(p.stem).suffix.lower() == ".tar":  # arsip.tar.gz
        suffix = PurePosixPath(p.stem).suffix + suffix
    stem = name[: len(name) - len(suffix)] if suffix else name
    tail = f" ({n}){suffix}"
    room = NAME_MAX_BYTES - len(tail.encode("utf-8"))
    if room < 1:  # "ekstensi" sangat panjang: perlakukan sebagai bagian nama
        stem, tail = name, f" ({n})"
        room = NAME_MAX_BYTES - len(tail)
    return stem.encode("utf-8")[:room].decode("utf-8", "ignore") + tail


class _ZipBuffer:
    """Tujuan tulis ZipFile yang hanya bisa maju: isinya diambil lalu dikirim, tidak menumpuk."""

    def __init__(self) -> None:
        self._parts: list[bytes] = []

    def write(self, data) -> int:
        self._parts.append(bytes(data))
        return len(data)

    def flush(self) -> None:
        pass

    def take(self) -> bytes:
        out = b"".join(self._parts)
        self._parts.clear()
        return out


class ZipResponse(StreamingResponse):
    """Menutup generator ZIP begitu respons berakhir, juga saat klien putus: tanpa ini file & folder proyek yang
    sedang dibaca tetap terbuka sampai garbage collector kebetulan berjalan."""

    def __init__(self, parts: Iterator[bytes], **kw):
        super().__init__(parts, media_type="application/zip", **kw)
        self._parts = parts

    async def __call__(self, scope, receive, send) -> None:
        try:
            await super().__call__(scope, receive, send)
        finally:
            self._parts.close()


class TransferService:
    def __init__(self, settings: Settings, files: FileService):
        self.s = settings
        self.files = files

    # ---------- unggah ----------
    def _staging(self, root: Path) -> Path:
        """Folder file sementara. Di luar proyek agar unggahan setengah jadi tidak muncul di Explorer/Git/agent;
        harus satu filesystem dengan proyek supaya pemindahan akhirnya atomik."""
        d = self.s.cache_dir / "uploads"
        d.mkdir(parents=True, exist_ok=True)
        limit = time.time() - STALE_SECONDS
        for f in d.glob("*.part"):
            try:
                if f.lstat().st_mtime < limit:
                    f.unlink()
            except OSError:
                pass
        return d if d.stat().st_dev == root.stat().st_dev else root

    def _check_size(self, size: int) -> None:
        if size > self.s.max_upload_mb * MB:
            raise AppError(f"File terlalu besar. Batas unggah server {self.s.max_upload_mb} MB (CS_MAX_UPLOAD_MB)",
                           code="upload_too_large", status_code=413, details={"max_mb": self.s.max_upload_mb})

    @staticmethod
    def _check_disk(d: Path, need: int) -> None:
        free = shutil.disk_usage(d).free
        if free - need < DISK_RESERVE:
            raise AppError(f"Ruang disk server tidak cukup (sisa {free // MB} MB)", code="disk_full", status_code=507,
                           details={"free_bytes": free, "needed_bytes": need})

    def _target(self, root: Path, folder: str, name: str) -> Path:
        """Tujuan akhir yang sudah lolos pemeriksaan path (diperiksa sebelum DAN sesudah isi diterima)."""
        if not root.is_dir():
            raise NotFound("Proyek tidak ditemukan")
        norm = self.files.normalize(folder)
        if any(part.lower() == ".git" for part in (*PurePosixPath(norm).parts, name)):
            raise PathSecurityError("Tidak boleh mengunggah ke dalam .git")
        d = self.files.resolve(root, norm)
        cur = d
        while not cur.exists():  # folder baru boleh dibuat, asal induknya bukan file
            cur = cur.parent
        if not cur.is_dir():
            raise AppError("Tujuan unggah bukan folder", code="not_a_folder")
        return self.files.resolve(root, f"{norm}/{name}", allow_root=False, follow_last=False)

    @staticmethod
    def _check_conflict(p: Path, conflict: str) -> None:
        if not os.path.lexists(p) or conflict == "rename":
            return
        if p.is_dir():
            raise Conflict("Sudah ada folder dengan nama itu", code="folder_exists")
        if conflict == "overwrite":
            if p.is_symlink():
                raise PathSecurityError("Tidak boleh menulis lewat symlink")
        else:
            st = p.lstat()
            raise Conflict(f"File \"{p.name}\" sudah ada", code="file_exists",
                           details={"name": p.name, "size": st.st_size, "modified": st.st_mtime})

    async def upload(self, project_id: str, root: Path, folder: str, name: str, chunks: AsyncIterable[bytes], *,
                     conflict: str = "error", size: int | None = None, actor: dict | None = None) -> dict:
        """Terima satu file. Bila gagal/terputus di tengah, file sementara dihapus dan proyek tidak berubah."""
        if conflict not in CONFLICT_POLICIES:
            raise AppError("Pilihan konflik: " + ", ".join(CONFLICT_POLICIES), code="bad_conflict_policy")
        name = safe_upload_name(name)
        self._check_size(size or 0)
        self._check_conflict(self._target(root, folder, name), conflict)
        staging = await run_in_threadpool(self._staging, root)
        self._check_disk(staging, size or 0)

        tmp = staging / f".cs-{uuid.uuid4().hex}.part"
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o644)
        try:
            sha = hashlib.sha256()
            total = 0
            buf = bytearray()

            def write_block(data: bytes) -> None:
                view = memoryview(data)
                while view:
                    view = view[os.write(fd, view):]
                sha.update(data)

            async def drain() -> None:
                data = bytes(buf)
                buf.clear()
                # Ukuran yang dikirim klien hanya petunjuk: sisa disk dipantau terus selama menulis.
                self._check_disk(staging, len(data))
                try:
                    await run_in_threadpool(write_block, data)
                except OSError as e:
                    raise AppError(f"Gagal menulis ke disk server: {e.strerror}", code="disk_error", status_code=507)

            async for chunk in chunks:
                total += len(chunk)
                self._check_size(total)
                buf += chunk
                if len(buf) >= WRITE_BLOCK:
                    await drain()
            if buf:
                await drain()
            digest = sha.hexdigest()
            final = await run_in_threadpool(self._commit, project_id, root, folder, name, tmp, fd, conflict, actor)
            return {**self.files.info(root, self.files.rel_of(root.resolve(), final)), "sha256": digest,
                    "renamed": final.name != name}
        finally:
            os.close(fd)
            tmp.unlink(missing_ok=True)

    def _commit(self, project_id: str, root: Path, folder: str, name: str, tmp: Path, fd: int, conflict: str,
                actor: dict | None) -> Path:
        os.fsync(fd)
        # Diperiksa ulang: selama unggahan berlangsung proyek bisa dihapus, folder diganti symlink, atau nama terpakai.
        p = self._target(root, folder, name)
        self._check_conflict(p, conflict)
        p.parent.mkdir(parents=True, exist_ok=True)
        if conflict == "overwrite" and p.exists():
            self.files._snapshot(project_id, root.resolve(), p, "write", actor, "user", "diganti lewat unggahan")
            os.fchmod(fd, p.stat().st_mode & 0o777)
            os.replace(tmp, p)
            return p
        n = 0
        while True:
            dst = p if n == 0 else p.with_name(numbered_name(name, n))
            try:
                self._place_new(tmp, dst)
                return dst
            except FileExistsError:
                if conflict == "rename":
                    n += 1
                    continue
                # Baru saja dibuat pihak lain: error untuk "error", ganti untuk "overwrite".
                self._check_conflict(dst, conflict)
                os.replace(tmp, dst)
                return dst

    @staticmethod
    def _place_new(tmp: Path, dst: Path) -> None:
        """Pindahkan tanpa pernah menimpa: hard link gagal secara atomik bila nama tujuan sudah ada."""
        try:
            os.link(tmp, dst, follow_symlinks=False)
        except FileExistsError:
            raise
        except OSError:  # filesystem tanpa hard link (FAT/exFAT)
            if os.path.lexists(dst):
                raise FileExistsError(str(dst))
            os.replace(tmp, dst)

    # ---------- unduh ----------
    def file_for_download(self, root: Path, rel: str) -> tuple[Path, str]:
        p = self.files.resolve(root, rel, must_exist=True)
        if p.is_dir():
            raise AppError("Ini folder; unduh sebagai ZIP", code="is_folder")
        real = p.resolve()
        if not real.is_file():  # symlink putus, FIFO, socket, device
            raise AppError("Bukan file biasa, tidak bisa diunduh", code="not_a_file")
        return real, _printable(p.name)

    def _walk(self, base: Path) -> Iterator[tuple[str, list[str], list[tuple[str, os.stat_result]], int]]:
        """(path relatif, subfolder, file biasa, dirfd). Symlink & file khusus dilewati; file dibuka relatif ke dirfd
        sehingga folder yang ditukar menjadi symlink di tengah jalan tidak membawa pembacaan keluar proyek."""
        skip = self.files.LIST_SKIP_DIRS
        for dirpath, dirnames, filenames, dirfd in os.fwalk(base, follow_symlinks=False):
            dirnames[:] = sorted(d for d in dirnames if d not in skip)
            found = []
            for name in sorted(filenames):
                try:
                    st = os.stat(name, dir_fd=dirfd, follow_symlinks=False)
                except OSError:
                    continue
                if stat.S_ISREG(st.st_mode):
                    found.append((name, st))
            rel = os.path.relpath(dirpath, base)
            yield "" if rel == "." else rel, dirnames, found, dirfd

    def zip_plan(self, root: Path, rel: str) -> tuple[Path, dict]:
        """Periksa ukuran SEBELUM respons dimulai, supaya penolakan berupa pesan jelas, bukan ZIP yang terpotong."""
        base = self.files.resolve(root, rel, must_exist=True)
        if not base.is_dir():
            raise AppError("Bukan folder; unduh filenya langsung", code="not_a_folder")
        base = base.resolve()
        limit = self.s.max_zip_mb * MB
        entries = size = files = 0
        for _rel, _dirs, found, _fd in self._walk(base):
            entries += 1 + len(found)
            files += len(found)
            size += sum(st.st_size for _n, st in found)
            if entries > MAX_ZIP_ENTRIES:
                raise AppError(f"Terlalu banyak file untuk satu ZIP (maks {MAX_ZIP_ENTRIES}). Unduh per folder",
                               code="zip_too_many_files", status_code=413, details={"max_entries": MAX_ZIP_ENTRIES})
            if size > limit:
                raise AppError(f"Folder terlalu besar untuk ZIP. Batas server {self.s.max_zip_mb} MB (CS_MAX_ZIP_MB). "
                               "Unduh per folder", code="zip_too_large", status_code=413,
                               details={"max_mb": self.s.max_zip_mb})
        return base, {"files": files, "size": size}

    @staticmethod
    def zip_name(top: str) -> str:
        return _printable(top) + ".zip"

    def zip_stream(self, base: Path, top: str) -> Iterator[bytes]:
        """ZIP dibuat sambil dikirim: tanpa file sementara & tanpa menunggu. Generator sinkron = dijalankan Starlette
        di threadpool, jadi kompresi tidak menahan event loop; klien putus = generator berhenti."""
        out = _ZipBuffer()
        limit = self.s.max_zip_mb * MB
        total = 0
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            for rel, dirs, found, dirfd in self._walk(base):
                prefix = _printable(f"{top}/{rel}/" if rel else f"{top}/")
                if not dirs and not found:
                    zf.writestr(self._zinfo(prefix, time.time(), 0o755, True), b"")
                for name, _st in found:
                    try:
                        fd = os.open(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=dirfd)
                    except OSError:
                        continue  # terhapus atau tak terbaca sejak dipindai
                    with os.fdopen(fd, "rb") as src:
                        st = os.fstat(fd)
                        if not stat.S_ISREG(st.st_mode):
                            continue
                        info = self._zinfo(prefix + _printable(name), st.st_mtime, st.st_mode & 0o777, False)
                        # Selalu DEFLATE (tingkat 0 untuk yang sudah terkompresi): entri STORED tanpa ukuran di depan
                        # tidak bisa dibaca ZipInputStream di Android/Java.
                        info._compresslevel = 0 if PurePosixPath(name).suffix.lower() in STORED_EXT else 1
                        info.file_size = st.st_size
                        left = st.st_size  # file yang sedang bertambah (log) dipotong di ukuran awalnya
                        with zf.open(info, "w") as dst:
                            while left > 0 and (block := src.read(min(READ_BLOCK, left))):
                                left -= len(block)
                                total += len(block)
                                if total > limit:
                                    raise RuntimeError("ZIP melewati batas ukuran karena file bertambah saat dikirim")
                                dst.write(block)
                                if data := out.take():
                                    yield data
                    if data := out.take():
                        yield data
        yield out.take()

    @staticmethod
    def _zinfo(name: str, mtime: float, mode: int, is_dir: bool) -> zipfile.ZipInfo:
        t = time.localtime(mtime)[:6]
        info = zipfile.ZipInfo(name, date_time=min(max(t, (1980, 1, 1, 0, 0, 0)), (2107, 12, 31, 23, 59, 58)))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = ((stat.S_IFDIR if is_dir else stat.S_IFREG) | mode) << 16 | (0x10 if is_dir else 0)
        return info
