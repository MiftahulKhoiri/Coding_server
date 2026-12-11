"""Pemasang runtime bahasa pemrograman (dipakai API /system/runtimes & install.sh).

Dua cara pemasangan:
  * ``user`` : unduh rilis resmi ke ``~/.local/opt/<nama>`` + symlink di ``~/.local/bin`` (tanpa sudo,
               bisa dihapus lagi dari aplikasi). Tersedia untuk Node.js, Go, Java (JDK), .NET, PHP, TypeScript,
               Rust, Dart, Zig; Lua & Ruby dikompilasi dari kode sumber resmi (butuh gcc + make).
  * ``apt``  : ``sudo -n apt-get install`` (butuh sudo tanpa password; tidak tersedia bila server
               berjalan sebagai systemd service ber-NoNewPrivileges). Dipakai untuk C/C++ dan cadangan.
Runtime yang dipasang cara ``user`` dicatat di ``deployment/configuration/.installed_runtimes``
(file yang sama dengan scripts/install_runtimes.sh & uninstall.sh --remove-runtimes).

CLI:  python -m backend.services.runtime_service list
      python -m backend.services.runtime_service install go javascript ...
      python -m backend.services.runtime_service remove go
"""
from __future__ import annotations

import hashlib
import json
import os
import platform
import re
import shutil
import subprocess
import tarfile
import tempfile
import threading
import time
import urllib.request
import uuid
import zipfile
from pathlib import Path
from typing import Callable

HOME = Path.home()
OPT = HOME / ".local" / "opt"
BIN = HOME / ".local" / "bin"
UA = {"User-Agent": "CODING_SERVER-runtime-installer"}

# engine_id -> deskripsi pemasangan. "user" = nama runtime per-user (lihat _USER_INSTALLERS).
CATALOG: dict[str, dict] = {
    "python": {"builtin": True, "note": "Dipakai server sendiri, selalu tersedia."},
    "c": {"apt": ["gcc", "make"], "disk_mb": 150, "note": "Compiler GCC (via apt)."},
    "cpp": {"apt": ["g++", "make", "cmake"], "disk_mb": 200, "note": "Compiler G++ + CMake (via apt)."},
    "javascript": {"user": "node", "apt": ["nodejs", "npm"], "download_mb": 30, "disk_mb": 180,
                   "note": "Node.js LTS resmi."},
    "go": {"user": "go", "apt": ["golang"], "download_mb": 75, "disk_mb": 260, "note": "Go rilis stabil resmi."},
    "java": {"user": "jdk", "apt": ["default-jdk"], "download_mb": 190, "disk_mb": 330, "heavy": True,
             "note": "Eclipse Temurin JDK 21."},
    "csharp": {"user": "dotnet", "download_mb": 210, "disk_mb": 750, "heavy": True, "note": ".NET SDK 8."},
    "php": {"user": "php", "apt": ["php-cli"], "download_mb": 12, "disk_mb": 35, "note": "PHP CLI 8.3 statis."},
    "shell": {"apt": ["bash"], "note": "Bash."},
    "sql": {"builtin": True, "note": "SQLite bawaan Python."},
    "web": {"builtin": True, "note": "HTML/CSS/JS dijalankan di pratinjau, tanpa runtime."},
    "typescript": {"user": "typescript", "download_mb": 25, "disk_mb": 45,
                   "note": "TypeScript (tsc) + tsx via npm; Node.js ikut dipasang bila belum ada."},
    "rust": {"user": "rust", "apt": ["rustc", "cargo"], "download_mb": 110, "disk_mb": 510, "heavy": True,
             "note": "Rust stabil resmi (rustc, cargo, rust-std)."},
    "lua": {"user": "lua", "apt": ["lua5.4"], "download_mb": 1, "disk_mb": 3,
            "note": "Lua 5.4 dikompilasi dari sumber resmi (±1 menit)."},
    "perl": {"apt": ["perl"], "note": "Perl 5 (bawaan hampir semua Linux)."},
    "ruby": {"user": "ruby", "apt": ["ruby"], "download_mb": 23, "disk_mb": 95,
             "note": "Ruby stabil dikompilasi dari sumber resmi (±15 menit di Pi 5; YAML butuh libyaml-dev)."},
    "dart": {"user": "dart", "download_mb": 290, "disk_mb": 720, "heavy": True, "note": "Dart SDK stabil resmi."},
    "zig": {"user": "zig", "download_mb": 55, "disk_mb": 400, "note": "Zig rilis stabil resmi."},
}

USER_DIRS = {"node": OPT / "node", "go": OPT / "go", "jdk": OPT / "jdk", "php": OPT / "php", "dotnet": HOME / ".dotnet",
             "typescript": OPT / "typescript", "rust": OPT / "rust", "lua": OPT / "lua", "ruby": OPT / "ruby",
             "dart": OPT / "dart", "zig": OPT / "zig"}
USER_LINKS = {
    "node": {"node": "bin/node", "npm": "bin/npm", "npx": "bin/npx"},
    "go": {"go": "bin/go", "gofmt": "bin/gofmt"},
    "jdk": {"java": "bin/java", "javac": "bin/javac", "jar": "bin/jar"},
    "php": {"php": "php"},
    "dotnet": {"dotnet": "dotnet"},
    "typescript": {"tsc": "node_modules/typescript/bin/tsc", "tsx": "node_modules/tsx/dist/cli.mjs"},
    "rust": {"rustc": "bin/rustc", "cargo": "bin/cargo", "rustdoc": "bin/rustdoc"},
    "lua": {"lua5.4": "bin/lua", "luac5.4": "bin/luac", "lua": "bin/lua", "luac": "bin/luac"},
    "ruby": {"ruby": "bin/ruby", "gem": "bin/gem", "irb": "bin/irb", "bundle": "bin/bundle"},
    "dart": {"dart": "bin/dart"},
    "zig": {"zig": "zig"},
}

Log = Callable[[str], None]


def machine() -> str:
    return platform.machine().lower()


def _arch(kind: str) -> str | None:
    m = machine()
    if kind in ("lua", "ruby"):  # dikompilasi dari sumber
        return m if shutil.which("gcc") and shutil.which("make") else None
    if kind == "typescript":
        kind = "node"
    table = {
        "node": {"aarch64": "arm64", "arm64": "arm64", "x86_64": "x64", "amd64": "x64", "armv7l": "armv7l"},
        "go": {"aarch64": "arm64", "arm64": "arm64", "x86_64": "amd64", "amd64": "amd64", "armv7l": "armv6l",
               "armv6l": "armv6l"},
        "jdk": {"aarch64": "aarch64", "arm64": "aarch64", "x86_64": "x64", "amd64": "x64", "armv7l": "arm"},
        "php": {"aarch64": "aarch64", "arm64": "aarch64", "x86_64": "x86_64", "amd64": "x86_64"},
        "dotnet": {"aarch64": "arm64", "arm64": "arm64", "x86_64": "x64", "amd64": "x64", "armv7l": "arm"},
        "rust": {"aarch64": "aarch64-unknown-linux-gnu", "arm64": "aarch64-unknown-linux-gnu",
                 "x86_64": "x86_64-unknown-linux-gnu", "amd64": "x86_64-unknown-linux-gnu",
                 "armv7l": "armv7-unknown-linux-gnueabihf"},
        "dart": {"aarch64": "arm64", "arm64": "arm64", "x86_64": "x64", "amd64": "x64", "armv7l": "arm"},
        "zig": {"aarch64": "aarch64", "arm64": "aarch64", "x86_64": "x86_64", "amd64": "x86_64", "armv7l": "arm"},
    }
    return table.get(kind, {}).get(m)


def manifest_path() -> Path:
    from backend.config import BASE_DIR

    base = Path(os.environ.get("CS_BASE_DIR", str(BASE_DIR)))
    return base / "deployment" / "configuration" / ".installed_runtimes"


def managed() -> set[str]:
    p = manifest_path()
    return {ln.strip() for ln in p.read_text().splitlines() if ln.strip()} if p.is_file() else set()


def _record(name: str, add: bool) -> None:
    p = manifest_path()
    names = managed()
    names = names | {name} if add else names - {name}
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text("".join(f"{n}\n" for n in sorted(names)))


def can_sudo() -> bool:
    if os.geteuid() == 0:
        return True
    if not shutil.which("sudo"):
        return False
    try:
        return subprocess.run(["sudo", "-n", "true"], capture_output=True, timeout=10).returncode == 0
    except Exception:
        return False


def _total_mb() -> int:
    from backend.config import _total_memory_mb

    return _total_memory_mb()


def methods(engine_id: str, sudo: bool | None = None) -> list[str]:
    spec = CATALOG.get(engine_id, {})
    out = []
    if spec.get("user") and _arch(spec["user"]):
        out.append("user")
    if spec.get("apt") and shutil.which("apt-get") and (can_sudo() if sudo is None else sudo):
        out.append("apt")
    return out


# ---------------------------------------------------------------- unduh & ekstrak
def _get_json(url: str):
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
        return json.loads(r.read())


def _sha_from_list(text: str, filename: str) -> str | None:
    """Cari SHA-256 untuk ``filename`` di daftar gaya ``sha256sum`` (``<hash>  <nama>``)."""
    for line in text.splitlines():
        parts = line.split()
        if len(parts) >= 2 and re.fullmatch(r"[0-9a-fA-F]{64}", parts[0]) and parts[-1].lstrip("*") == filename:
            return parts[0].lower()
    return None


def _download(url: str, dest: Path, log: Log, sha256: str | None = None) -> None:
    """Unduh ``url``; bila ``sha256`` diberikan (dari daftar checksum resmi), isi file diverifikasi dan
    unduhan yang tidak cocok ditolak sebelum diekstrak/dijalankan."""
    log(f"Mengunduh {url}")
    h = hashlib.sha256()
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=120) as r, open(dest, "wb") as f:
        total = int(r.headers.get("Content-Length") or 0)
        done, step = 0, 10
        while chunk := r.read(1 << 16):
            f.write(chunk)
            h.update(chunk)
            done += len(chunk)
            if total and done * 100 // total >= step:
                log(f"  {done * 100 // total}% ({done >> 20}/{total >> 20} MB)")
                step += 10
    if not total:
        log(f"  selesai ({dest.stat().st_size >> 20} MB)")
    if sha256:
        if h.hexdigest() != sha256.lower():
            dest.unlink(missing_ok=True)
            raise RuntimeError(f"Checksum SHA-256 tidak cocok untuk {url} — unduhan ditolak")
        log("  checksum SHA-256 cocok ✓")
    else:
        log("  (penyedia tidak menerbitkan checksum; diunduh lewat HTTPS)")


def _unpack(archive: Path, dest: Path) -> None:
    """Ekstrak tar(.gz/.xz) atau zip ke ``dest`` dengan aman (izin eksekusi zip dipertahankan)."""
    if zipfile.is_zipfile(archive):
        with zipfile.ZipFile(archive) as zf:
            for info in zf.infolist():
                parts = Path(info.filename).parts
                if info.filename.startswith("/") or ".." in parts:
                    raise RuntimeError(f"Arsip berisi path berbahaya: {info.filename}")
                out = Path(zf.extract(info, dest))
                mode = (info.external_attr >> 16) & 0o777
                if mode and not info.is_dir():
                    out.chmod(mode)
        return
    with tarfile.open(archive) as tf:
        try:
            tf.extractall(dest, filter="data")
        except TypeError:  # Python lama tanpa parameter filter
            for m in tf.getmembers():
                if m.name.startswith("/") or ".." in Path(m.name).parts:
                    raise RuntimeError(f"Arsip berisi path berbahaya: {m.name}")
            tf.extractall(dest)


def _single_root(d: Path) -> Path:
    entries = list(d.iterdir())
    return entries[0] if len(entries) == 1 and entries[0].is_dir() else d


def _extract_into(archive: Path, target: Path, log: Log) -> None:
    """Ekstrak arsip; bila isinya satu folder induk, isi folder itu yang menjadi ``target``."""
    log(f"Mengekstrak ke {target}")
    tmp = Path(tempfile.mkdtemp(prefix="cs-rt-", dir=str(target.parent)))
    try:
        _unpack(archive, tmp)
        entries = list(tmp.iterdir())
        src = entries[0] if len(entries) == 1 and entries[0].is_dir() else tmp
        old = target.with_name(target.name + ".old")
        if target.exists():
            shutil.rmtree(old, ignore_errors=True)
            target.rename(old)
        src.rename(target)
        shutil.rmtree(old, ignore_errors=True)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def _link(name: str) -> None:
    BIN.mkdir(parents=True, exist_ok=True)
    for cmd, rel in USER_LINKS[name].items():
        src = USER_DIRS[name] / rel
        if not src.exists():
            continue
        dst = BIN / cmd
        if dst.is_symlink() or dst.exists():
            dst.unlink()
        dst.symlink_to(src)


def _fetch_install(name: str, url: str, log: Log, suffix: str = ".tar.gz", sha256: str | None = None) -> None:
    OPT.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=f"cs-{name}-", suffix=suffix, dir=str(OPT))
    os.close(fd)
    try:
        _download(url, Path(tmp), log, sha256)
        _extract_into(Path(tmp), USER_DIRS[name], log)
    finally:
        Path(tmp).unlink(missing_ok=True)


def _install_node(log: Log) -> None:
    arch = _arch("node")
    rel = next(r for r in _get_json("https://nodejs.org/dist/index.json") if r.get("lts"))
    v = rel["version"]
    log(f"Node.js {v} (LTS {rel['lts']})")
    fname = f"node-{v}-linux-{arch}.tar.gz"
    sha = _sha_from_list(_get_text(f"https://nodejs.org/dist/{v}/SHASUMS256.txt"), fname)
    _fetch_install("node", f"https://nodejs.org/dist/{v}/{fname}", log, sha256=sha)


def _install_go(log: Log) -> None:
    arch = _arch("go")
    rel = next(r for r in _get_json("https://go.dev/dl/?mode=json") if r.get("stable"))
    v = rel["version"]
    log(f"Go {v}")
    fname = f"{v}.linux-{arch}.tar.gz"
    sha = next((f.get("sha256") for f in rel.get("files") or [] if f.get("filename") == fname), None)
    _fetch_install("go", f"https://go.dev/dl/{fname}", log, sha256=sha)


def _install_jdk(log: Log) -> None:
    arch = _arch("jdk")
    log("Eclipse Temurin JDK 21")
    url = f"https://api.adoptium.net/v3/binary/latest/21/ga/linux/{arch}/jdk/hotspot/normal/eclipse"
    sha = None
    try:  # metadata resmi Adoptium: tautan paket + checksum SHA-256
        assets = _get_json(f"https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture={arch}"
                           "&image_type=jdk&os=linux&vendor=eclipse")
        pkg = assets[0]["binary"]["package"]
        url, sha = pkg["link"], pkg.get("checksum")
    except Exception as e:  # noqa: BLE001 - jatuh ke tautan lama tanpa checksum
        log(f"  metadata Adoptium tidak terbaca ({type(e).__name__}); unduh tanpa checksum")
    _fetch_install("jdk", url, log, sha256=sha)


def _install_php(log: Log) -> None:
    arch = _arch("php")
    log("PHP CLI 8.3 statis")
    _fetch_install("php", f"https://dl.static-php.dev/static-php-cli/common/php-8.3.14-cli-linux-{arch}.tar.gz", log)


def _install_dotnet(log: Log) -> None:
    log(".NET SDK 8 (dotnet-install.sh resmi)")
    fd, script = tempfile.mkstemp(prefix="dotnet-install-", suffix=".sh")
    os.close(fd)
    try:
        _download("https://dot.net/v1/dotnet-install.sh", Path(script), log)
        _run(["bash", script, "--channel", "8.0", "--install-dir", str(USER_DIRS["dotnet"])], log,
             env={"DOTNET_CLI_TELEMETRY_OPTOUT": "1"})
    finally:
        Path(script).unlink(missing_ok=True)


def _get_text(url: str) -> str:
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
        return r.read().decode("utf-8", "replace")


def _vkey(v: str) -> tuple[int, ...]:
    return tuple(int(x) for x in re.findall(r"\d+", v))


def _swap_in(staging: Path, target: Path) -> None:
    old = target.with_name(target.name + ".old")
    if target.exists():
        shutil.rmtree(old, ignore_errors=True)
        target.rename(old)
    staging.rename(target)
    shutil.rmtree(old, ignore_errors=True)


def _source_tree(name: str, url: str, log: Log, suffix: str = ".tar.gz", sha256: str | None = None) -> Path:
    """Unduh & ekstrak arsip sumber ke folder kerja sementara; kembalikan folder akarnya."""
    OPT.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix=f"cs-build-{name}-", dir=str(OPT)))
    arc = work / f"src{suffix}"
    _download(url, arc, log, sha256)
    (work / "src").mkdir()
    _unpack(arc, work / "src")
    arc.unlink()
    return _single_root(work / "src")


def _jobs() -> str:
    return f"-j{max(1, min(os.cpu_count() or 1, 4))}"


def _install_typescript(log: Log) -> None:
    from backend.engines.base_engine import find_executable

    if not find_executable("node"):
        log("Node.js belum ada: dipasang dulu")
        _install_node(log)
        _link("node")
        _record("node", True)
    node = find_executable("node")
    npm = find_executable("npm")
    if not node or not npm:
        raise RuntimeError("npm tidak ditemukan (pasang JavaScript/Node.js dulu)")
    target = USER_DIRS["typescript"]
    staging = target.with_name(target.name + ".new")
    shutil.rmtree(staging, ignore_errors=True)
    staging.mkdir(parents=True)
    (staging / "package.json").write_text('{"name": "cs-typescript-runtime", "private": true}\n')
    env = {"PATH": f"{Path(node).parent}:{os.environ.get('PATH', '')}", "npm_config_update_notifier": "false"}
    try:
        _run([npm, "install", "--prefix", str(staging), "--no-audit", "--no-fund", "--loglevel", "error",
              "typescript", "tsx", "@types/node"], log, env=env, timeout=1800)
        _swap_in(staging, target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
    ver = json.loads((target / "node_modules" / "typescript" / "package.json").read_text())["version"]
    log(f"TypeScript {ver} + tsx terpasang")


def _install_rust(log: Log) -> None:
    import tomllib

    triple = _arch("rust")
    log("Membaca kanal stabil Rust")
    with urllib.request.urlopen(urllib.request.Request(
            "https://static.rust-lang.org/dist/channel-rust-stable.toml", headers=UA), timeout=120) as r:
        chan = tomllib.loads(r.read().decode())
    pkg = chan["pkg"]
    log(f"Rust {pkg['rustc']['version']}")
    target = USER_DIRS["rust"]
    staging = target.with_name(target.name + ".new")
    shutil.rmtree(staging, ignore_errors=True)
    try:
        for comp in ("rustc", "cargo", "rust-std"):
            t = pkg[comp]["target"].get(triple) or {}
            if not t.get("available", True) or not (t.get("xz_url") or t.get("url")):
                raise RuntimeError(f"{comp} tidak tersedia untuk {triple}")
            xz = bool(t.get("xz_url"))
            src = _source_tree(f"rust-{comp}", t.get("xz_url") or t["url"], log, ".tar.xz" if xz else ".tar.gz",
                               t.get("xz_hash") if xz else t.get("hash"))
            try:
                _run(["sh", str(src / "install.sh"), f"--prefix={staging}", "--disable-ldconfig"], log)
            finally:
                shutil.rmtree(src.parent.parent, ignore_errors=True)
        _swap_in(staging, target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)


def _install_lua(log: Log) -> None:
    html = _get_text("https://www.lua.org/ftp/")
    vers = sorted(set(re.findall(r"lua-(5\.4\.\d+)\.tar\.gz", html)), key=_vkey)
    if not vers:
        raise RuntimeError("Versi Lua 5.4 tidak ditemukan di lua.org/ftp")
    v = vers[-1]
    log(f"Lua {v} (kompilasi dari sumber)")
    m = re.search(rf"lua-{re.escape(v)}\.tar\.gz.{{0,400}}?\b([0-9a-f]{{64}})\b", html, re.S)
    src = _source_tree("lua", f"https://www.lua.org/ftp/lua-{v}.tar.gz", log, sha256=m.group(1) if m else None)
    target = USER_DIRS["lua"]
    staging = target.with_name(target.name + ".new")
    shutil.rmtree(staging, ignore_errors=True)
    try:
        _run(["make", "-C", str(src), _jobs(), "linux"], log)
        _run(["make", "-C", str(src), "install", f"INSTALL_TOP={staging}"], log)
        _swap_in(staging, target)
    finally:
        shutil.rmtree(staging, ignore_errors=True)
        shutil.rmtree(src.parent.parent, ignore_errors=True)


def _install_ruby(log: Log) -> None:
    idx = _get_text("https://cache.ruby-lang.org/pub/ruby/index.txt")
    # index.txt: nama, url, sha1, sha256, sha512 (dipisah tab)
    rows = re.findall(r"^ruby-(\d+\.\d+\.\d+)\t(\S+\.tar\.gz)\t\S+\t([0-9a-f]{64})", idx, re.M)
    if not rows:
        raise RuntimeError("Daftar rilis Ruby tidak terbaca")
    v, url, sha = max(rows, key=lambda r: _vkey(r[0]))
    log(f"Ruby {v} (kompilasi dari sumber; di Pi 5 sekitar 5–15 menit)")
    if not any(Path(d, "yaml.h").is_file() for d in ("/usr/include", "/usr/local/include")):
        log("PERINGATAN: libyaml-dev belum terpasang -> Ruby tanpa modul 'yaml' (psych). "
            "Pasang dulu: sudo apt install libyaml-dev, lalu instal ulang Ruby.")
    src = _source_tree("ruby", url, log, sha256=sha)
    target = USER_DIRS["ruby"]
    old = target.with_name(target.name + ".old")
    shutil.rmtree(old, ignore_errors=True)
    if target.exists():
        target.rename(old)  # prefix Ruby tertanam di build: pasang langsung ke target, cadangkan yang lama
    try:
        _run(["./configure", f"--prefix={target}", "--disable-install-doc", "--enable-load-relative",
              "--enable-shared"], log, cwd=src)
        _run(["make", _jobs()], log, cwd=src, timeout=7200)
        _run(["make", "install"], log, cwd=src)
        shutil.rmtree(old, ignore_errors=True)
    except Exception:
        shutil.rmtree(target, ignore_errors=True)
        if old.exists():
            old.rename(target)
        raise
    finally:
        shutil.rmtree(src.parent.parent, ignore_errors=True)


def _install_dart(log: Log) -> None:
    arch = _arch("dart")
    base = "https://storage.googleapis.com/dart-archive/channels/stable/release/latest"
    try:
        log(f"Dart SDK {json.loads(_get_text(base + '/VERSION')).get('version')}")
    except Exception:  # noqa: BLE001 - versi hanya informasi
        log("Dart SDK (stabil terbaru)")
    fname = f"dartsdk-linux-{arch}-release.zip"
    try:
        sha = _sha_from_list(_get_text(f"{base}/sdk/{fname}.sha256sum"), fname)
    except Exception:  # noqa: BLE001
        sha = None
    _fetch_install("dart", f"{base}/sdk/{fname}", log, suffix=".zip", sha256=sha)


def _install_zig(log: Log) -> None:
    arch = _arch("zig")
    idx = _get_json("https://ziglang.org/download/index.json")
    v = max((k for k in idx if k != "master" and f"{arch}-linux" in idx[k]), key=_vkey)
    log(f"Zig {v}")
    ent = idx[v][f"{arch}-linux"]
    _fetch_install("zig", ent["tarball"], log, suffix=".tar.xz", sha256=ent.get("shasum"))


_USER_INSTALLERS = {"node": _install_node, "go": _install_go, "jdk": _install_jdk, "php": _install_php,
                    "dotnet": _install_dotnet, "typescript": _install_typescript, "rust": _install_rust,
                    "lua": _install_lua, "ruby": _install_ruby, "dart": _install_dart, "zig": _install_zig}


def _run(argv: list[str], log: Log, env: dict | None = None, timeout: int = 3600, cwd: Path | None = None) -> None:
    log("$ " + " ".join(argv))
    p = subprocess.Popen(argv, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                         env={**os.environ, **(env or {})}, cwd=str(cwd) if cwd else None)
    start = time.time()
    assert p.stdout
    for line in p.stdout:
        line = line.rstrip()
        if line:
            log("  " + line[-300:])
        if time.time() - start > timeout:
            p.kill()
            raise RuntimeError("Waktu habis")
    if p.wait() != 0:
        raise RuntimeError(f"Perintah gagal (exit {p.returncode})")


# ---------------------------------------------------------------- operasi utama
def install(engine_id: str, log: Log, method: str | None = None) -> str:
    spec = CATALOG.get(engine_id)
    if spec is None:
        raise RuntimeError(f"Bahasa tidak dikenal: {engine_id}")
    if spec.get("builtin"):
        log(f"{engine_id}: bawaan, tidak perlu dipasang")
        return "builtin"
    avail = methods(engine_id)
    if method and method not in avail:
        raise RuntimeError(f"Cara '{method}' tidak tersedia untuk {engine_id} (tersedia: {', '.join(avail) or '-'})")
    m = method or (avail[0] if avail else None)
    if m is None:
        pk = " ".join(spec.get("apt", []))
        raise RuntimeError(f"Tidak bisa dipasang otomatis di mesin ini. Pasang manual: sudo apt install {pk}"
                           if pk else f"Tidak ada rilis untuk arsitektur {machine()}")
    if m == "user":
        name = spec["user"]
        _USER_INSTALLERS[name](log)
        _link(name)
        _record(name, True)
    else:
        env = {"DEBIAN_FRONTEND": "noninteractive"}
        pre = [] if os.geteuid() == 0 else ["sudo", "-n"]
        _run([*pre, "apt-get", "update", "-q"], log, env=env)
        _run([*pre, "env", "DEBIAN_FRONTEND=noninteractive", "apt-get", "install", "-y", "-q", *spec["apt"]], log,
             env=env)
    return m


def remove(engine_id: str, log: Log) -> None:
    name = CATALOG.get(engine_id, {}).get("user")
    if not name or name not in managed():
        raise RuntimeError("Runtime ini tidak dipasang oleh CODING_SERVER (hapus manual, mis. lewat apt)")
    d = USER_DIRS[name]
    for cmd in USER_LINKS[name]:
        link = BIN / cmd
        if link.is_symlink() and str(Path(os.readlink(link))).startswith(str(d)):
            link.unlink()
    if d.exists():
        log(f"Menghapus {d}")
        shutil.rmtree(d)
    _record(name, False)


def runtimes(registry) -> list[dict]:
    from backend.services import editor_tools

    tools = editor_tools.status()
    sudo = can_sudo()
    mine = managed()
    total = _total_mb()
    out = []
    for eng in registry.all():
        st = eng.get_status()
        spec = CATALOG.get(eng.language_id, {})
        builtin = bool(spec.get("builtin"))
        m = [] if builtin else methods(eng.language_id, sudo)
        warn = None
        if spec.get("heavy") and total < 2048:
            warn = f"Berat untuk RAM {total} MB: bisa sangat lambat."
        out.append({
            "engine_id": eng.language_id, "language": eng.name,
            "installed": builtin or st["status"] == "AVAILABLE", "status": st["status"],
            "version": st.get("version"), "executable": st.get("executable"), "builtin": builtin,
            "managed": spec.get("user") in mine, "methods": m, "installable": bool(m),
            "apt_packages": spec.get("apt", []), "download_mb": spec.get("download_mb"),
            "disk_mb": spec.get("disk_mb"), "note": spec.get("note", ""), "warning": warn,
            "editor_tools": tools.get(eng.language_id),
        })
    return out


class RuntimeService:
    """Menjalankan pemasangan/penghapusan di thread latar belakang (satu job sekaligus)."""

    def __init__(self, registry) -> None:
        self.registry = registry
        self.job: dict | None = None
        self._lock = threading.Lock()

    def list(self) -> dict:
        return {"runtimes": runtimes(self.registry), "can_sudo": can_sudo(), "arch": machine(),
                "memory_mb": _total_mb(), "job": self.job_public()}

    def job_public(self, log_tail: int = 400) -> dict | None:
        if not self.job:
            return None
        j = dict(self.job)
        j["log"] = j["log"][-log_tail:]
        return j

    def start(self, action: str, engine_ids: list[str], method: str | None = None) -> dict:
        from backend.core.exceptions import AppError

        ids = [e for e in dict.fromkeys(engine_ids) if e]
        if not ids:
            raise AppError("Pilih minimal satu bahasa", code="empty")
        unknown = [e for e in ids if e not in CATALOG]
        if unknown:
            raise AppError(f"Bahasa tidak dikenal: {', '.join(unknown)}", code="unknown_runtime")
        with self._lock:
            if self.job and self.job["status"] == "running":
                raise AppError("Masih ada pemasangan yang berjalan", code="busy", status_code=409)
            self.job = {"id": uuid.uuid4().hex[:12], "action": action, "engine_ids": ids, "status": "running",
                        "current": None, "results": {}, "log": [], "started_at": time.time(), "ended_at": None}
            job = self.job
        threading.Thread(target=self._work, args=(job, method), daemon=True).start()
        return self.job_public()

    def _work(self, job: dict, method: str | None) -> None:
        def log(msg: str) -> None:
            job["log"].append(f"{time.strftime('%H:%M:%S')} {msg}")
            if len(job["log"]) > 2000:
                del job["log"][:500]

        for eid in job["engine_ids"]:
            job["current"] = eid
            log(f"== {job['action']} {eid} ==")
            try:
                from backend.services import editor_tools

                if job["action"] == "install":
                    how = install(eid, log, method)
                    job["results"][eid] = {"ok": True, "method": how}
                    editor_tools.install_for_runtime(eid, log)  # LSP & formatter; gagal = peringatan saja
                elif job["action"] == "tools":
                    editor_tools.install(eid, log)
                    job["results"][eid] = {"ok": True}
                else:
                    remove(eid, log)
                    editor_tools.remove(eid, log)
                    job["results"][eid] = {"ok": True}
            except Exception as e:  # noqa: BLE001 - pesan dikirim ke pengguna
                log(f"GAGAL: {e}")
                job["results"][eid] = {"ok": False, "error": str(e)}
            eng = self.registry.get(eid)
            if eng is not None:
                eng._status_cache = None
                st = eng.get_status(refresh=True)
                if job["action"] == "install" and job["results"][eid]["ok"]:
                    log(f"{eid}: {st['status']} {st.get('version') or ''}".rstrip())
        job["current"] = None
        job["status"] = "done" if all(r["ok"] for r in job["results"].values()) else "failed"
        job["ended_at"] = time.time()


def _cli(argv: list[str]) -> int:
    from backend.engines.registry import get_registry

    reg = get_registry()
    if not argv or argv[0] == "list":
        sudo = can_sudo()
        print(f"Arsitektur {machine()} · RAM {_total_mb()} MB · sudo tanpa password: {'ya' if sudo else 'tidak'}")
        for r in runtimes(reg):
            mark = "[x]" if r["installed"] else "[ ]"
            extra = r["version"] or ("bisa dipasang (" + "/".join(r["methods"]) + ")" if r["installable"]
                                     else "butuh: sudo apt install " + " ".join(r["apt_packages"]) if r["apt_packages"]
                                     else "tidak tersedia untuk arsitektur ini")
            print(f"  {mark} {r['engine_id']:<11} {r['language']:<20} {extra}" + (f"  ! {r['warning']}" if r["warning"] else ""))
        return 0
    action, ids = argv[0], argv[1:]
    if action not in ("install", "remove") or not ids:
        print(__doc__)
        return 2
    rc = 0
    for eid in ids:
        try:
            from backend.services import editor_tools

            if action == "install":
                install(eid, print)
                editor_tools.install_for_runtime(eid, print)
            else:
                remove(eid, print)
                editor_tools.remove(eid, print)
            print(f"[OK] {action} {eid}")
        except Exception as e:  # noqa: BLE001
            print(f"[XX] {eid}: {e}")
            rc = 1
    return rc


if __name__ == "__main__":
    import sys

    sys.exit(_cli(sys.argv[1:]))
