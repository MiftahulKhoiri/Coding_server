"""Unggah/unduh file biner HP <-> server (backend/services/transfer_service.py)."""
import asyncio
import hashlib
import io
import os
import time
import zipfile
from types import SimpleNamespace

import pytest

from backend.core.exceptions import AppError
from backend.main import app
from backend.services import transfer_service as ts

BASE = "/api/v1/files"
BLOB = bytes(range(256)) * 5000 + b"\r\n\x00akhir"  # 1,28 MB biner: melewati satu blok tulis


def svc():
    return app.state.services


def root_of(pid):
    return svc().projects.project_dir(pid)


def up(client, auth, pid, name, data=b"x", path="", **params):
    return client.post(f"{BASE}/upload", params={"project_id": pid, "name": name, "path": path, **params},
                       content=data, headers=auth)


def staged():
    d = svc().settings.cache_dir / "uploads"
    return list(d.iterdir()) if d.is_dir() else []


def code(r):
    return r.json()["error"]["code"]


@pytest.fixture()
def viewer(client, auth):
    """Header login akun lain (peran bisa dipilih) yang bukan pemilik proyek."""
    def make(role):
        name = f"tr_{role}_{time.time_ns()}"
        r = client.post("/api/v1/auth/users", json={"username": name, "password": "sandi-uji-123", "role": role}, headers=auth)
        assert r.status_code == 201, r.text
        t = client.post("/api/v1/auth/login", json={"username": name, "password": "sandi-uji-123"}).json()["access_token"]
        return {"Authorization": f"Bearer {t}"}
    return make


def test_upload_download_roundtrip_binary(client, auth, project):
    r = up(client, auth, project, "data.bin", BLOB, "aset/gambar")  # folder dibuat otomatis
    assert r.status_code == 201, r.text
    sha = hashlib.sha256(BLOB).hexdigest()
    assert r.json()["path"] == "aset/gambar/data.bin" and r.json()["sha256"] == sha and r.json()["size"] == len(BLOB)
    d = client.get(f"{BASE}/download", params={"project_id": project, "path": "aset/gambar/data.bin"}, headers=auth)
    assert d.status_code == 200 and hashlib.sha256(d.content).hexdigest() == sha
    assert d.headers["x-content-type-options"] == "nosniff" and d.headers["content-length"] == str(len(BLOB))
    assert d.headers["content-disposition"].startswith("attachment;")
    part = client.get(f"{BASE}/download", params={"project_id": project, "path": "aset/gambar/data.bin"},
                      headers={**auth, "Range": "bytes=1000-1999"})
    assert part.status_code == 206 and part.content == BLOB[1000:2000]
    assert part.headers["content-range"] == f"bytes 1000-1999/{len(BLOB)}"
    assert not staged()
    acts = [a["action"] for a in svc().db.all("SELECT action FROM audit_log WHERE target LIKE ?", (f"{project}:%",))]
    assert "file_upload" in acts and "file_download" in acts


def test_upload_empty_and_unicode_name(client, auth, project):
    assert up(client, auth, project, "kosong.txt", b"").json()["size"] == 0
    name = "foto liburan – ñ 日本 😀.jpg"
    r = up(client, auth, project, name, b"\xff\xd8")
    assert r.status_code == 201 and r.json()["name"] == name
    d = client.get(f"{BASE}/download", params={"project_id": project, "path": name}, headers=auth)
    assert d.content == b"\xff\xd8"
    from urllib.parse import quote
    assert f"filename*=utf-8''{quote(name)}" in d.headers["content-disposition"]


def test_upload_conflict_policies(client, auth, project):
    old, new = b"\x00lama\xff", b"\x00baru\xfe"
    assert up(client, auth, project, "a.tar.gz", old).status_code == 201
    r = up(client, auth, project, "a.tar.gz", new)
    assert r.status_code == 409 and code(r) == "file_exists" and r.json()["error"]["details"]["size"] == len(old)
    assert (root_of(project) / "a.tar.gz").read_bytes() == old
    r = up(client, auth, project, "a.tar.gz", new, conflict="rename")
    assert r.json()["name"] == "a (1).tar.gz" and r.json()["renamed"] is True
    assert up(client, auth, project, "a.tar.gz", new, conflict="rename").json()["name"] == "a (2).tar.gz"
    os.chmod(root_of(project) / "a.tar.gz", 0o755)
    r = up(client, auth, project, "a.tar.gz", new, conflict="overwrite")
    assert r.status_code == 201 and r.json()["renamed"] is False
    assert (root_of(project) / "a.tar.gz").read_bytes() == new
    assert (root_of(project) / "a.tar.gz").stat().st_mode & 0o777 == 0o755
    # versi lama ada di riwayat dan pulih byte demi byte (dulu dipulihkan sebagai teks: biner rusak)
    hist = client.get(f"{BASE}/history", params={"project_id": project, "path": "a.tar.gz"}, headers=auth).json()["history"]
    assert client.post(f"{BASE}/restore", json={"project_id": project, "history_id": hist[0]["id"]}, headers=auth).status_code == 200
    assert (root_of(project) / "a.tar.gz").read_bytes() == old
    # nama folder tidak pernah ditimpa
    (root_of(project) / "folder").mkdir()
    for c in ("error", "overwrite"):
        assert code(up(client, auth, project, "folder", b"x", conflict=c)) == "folder_exists"
    assert up(client, auth, project, "folder", b"x", conflict="rename").json()["name"] == "folder (1)"
    assert code(up(client, auth, project, "x", conflict="ngawur")) == "bad_conflict_policy"


def test_numbered_name_keeps_extension_and_limit():
    assert ts.numbered_name(".env", 1) == ".env (1)"
    assert ts.numbered_name("Makefile", 2) == "Makefile (2)"
    long = "é" * 125 + ".jpeg"
    out = ts.numbered_name(long, 12)
    assert out.endswith(" (12).jpeg") and len(out.encode()) <= 255
    assert len(ts.numbered_name("a." + "b" * 253, 1).encode()) <= 255


def test_upload_name_and_path_are_untrusted(client, auth, project):
    # hanya nama dasar yang dipakai
    assert up(client, auth, project, "../../etc/passwd").json()["path"] == "passwd"
    assert up(client, auth, project, "C:\\Users\\x\\dok.txt").json()["path"] == "dok.txt"
    for bad in ("..", "/", "a\nb", "a\x00b", "\x7f", "   "):
        r = up(client, auth, project, bad)
        assert r.status_code == 400 and code(r) == "bad_filename", (bad, r.text)
    assert code(up(client, auth, project, "a" * 256)) == "name_too_long"
    for folder in ("../luar", "a/../../b"):
        assert up(client, auth, project, "x", path=folder).status_code == 403
    for folder, name in ((".git", "config"), (".git/hooks", "pre-commit"), ("sub/.GIT", "x"), ("", ".git")):
        r = up(client, auth, project, name, path=folder)
        assert r.status_code == 403 and code(r) == "path_forbidden", (folder, name)
    assert not (root_of(project) / ".git").exists()
    assert code(up(client, auth, project, "x", path="main.py")) == "not_a_folder"
    assert code(up(client, auth, project, "x", path="main.py/sub")) in ("not_a_folder", "path_forbidden")


def test_symlinks_never_leave_project(client, auth, project, tmp_path):
    root = root_of(project)
    (tmp_path / "rahasia").write_text("RAHASIA")
    os.symlink(tmp_path, root / "luar")
    os.symlink(tmp_path / "rahasia", root / "tautan")
    assert up(client, auth, project, "x", path="luar").status_code == 403
    assert up(client, auth, project, "tautan", b"timpa", conflict="overwrite").status_code == 403
    assert code(up(client, auth, project, "tautan", b"timpa")) == "file_exists"
    assert (tmp_path / "rahasia").read_text() == "RAHASIA" and not (tmp_path / "x").exists()
    for p in ("tautan", "luar/rahasia", "../x"):
        assert client.get(f"{BASE}/download", params={"project_id": project, "path": p}, headers=auth).status_code == 403
    assert client.get(f"{BASE}/download-zip", params={"project_id": project, "path": "luar"}, headers=auth).status_code == 403
    r = client.get(f"{BASE}/download-zip", params={"project_id": project}, headers=auth)
    names = zipfile.ZipFile(io.BytesIO(r.content)).namelist()
    assert names == [f"{project}/main.py"]


def test_limit_cleans_temp(client, auth, project, monkeypatch):
    monkeypatch.setattr(svc().settings, "max_upload_mb", 1)
    r = up(client, auth, project, "besar.bin", BLOB)  # Content-Length sudah melewati batas
    assert r.status_code == 413 and code(r) == "upload_too_large" and r.json()["error"]["details"]["max_mb"] == 1
    # tanpa Content-Length (chunked): dihentikan saat mengalir, walau klien berbohong soal ukuran
    r = up(client, auth, project, "besar.bin", (BLOB[i:i + 65536] for i in range(0, len(BLOB), 65536)), size=5)
    assert r.status_code == 413
    assert not staged() and not (root_of(project) / "besar.bin").exists()


def test_disk_full(client, auth, project, monkeypatch):
    monkeypatch.setattr(ts.shutil, "disk_usage", lambda _p: SimpleNamespace(free=ts.DISK_RESERVE + 10))
    assert up(client, auth, project, "kecil", b"12345").status_code == 201
    r = up(client, auth, project, "a.bin", b"x" * 100)
    assert r.status_code == 507 and code(r) == "disk_full"
    assert not staged()


def test_interrupted_upload_leaves_nothing(project):
    async def broken():
        yield b"x" * (ts.MB + 5)
        assert len(staged()) == 1
        raise ConnectionError("putus")

    with pytest.raises(ConnectionError):
        asyncio.run(svc().transfer.upload(project, root_of(project), "baru", "f.bin", broken()))
    assert not staged() and not (root_of(project) / "baru").exists()


def test_race_and_stale_cleanup(project):
    root = root_of(project)

    async def rival():
        yield b"punyaku"
        (root / "sama.txt").write_text("punya orang lain")  # nama terpakai saat isi masih mengalir

    with pytest.raises(AppError) as e:
        asyncio.run(svc().transfer.upload(project, root, "", "sama.txt", rival()))
    assert e.value.code == "file_exists" and (root / "sama.txt").read_text() == "punya orang lain"
    old = svc().settings.cache_dir / "uploads" / ".cs-sisa.part"
    old.write_bytes(b"x")
    os.utime(old, (1, 1))
    svc().transfer._staging(root)
    assert not old.exists()


def test_permissions_and_ownership(client, auth, project, viewer):
    v = viewer("viewer")
    r = up(client, v, project, "x")
    assert r.status_code == 403 and code(r) == "permission_denied"
    dev = viewer("developer")
    assert up(client, dev, project, "x").status_code == 403  # proyek milik admin
    for ep in ("download", "download-zip"):
        assert client.get(f"{BASE}/{ep}", params={"project_id": project, "path": "main.py"}, headers=dev).status_code == 403
        assert client.get(f"{BASE}/{ep}", params={"project_id": project, "path": "main.py"}).status_code == 401
    assert up(client, {}, project, "x").status_code == 401
    assert up(client, auth, "tidak-ada", "x").status_code == 404
    assert not (svc().settings.projects_dir / "tidak-ada").exists()


def test_download_errors(client, auth, project):
    root = root_of(project)
    os.mkfifo(root / "pipa")
    g = lambda ep, p: client.get(f"{BASE}/{ep}", params={"project_id": project, "path": p}, headers=auth)  # noqa: E731
    assert code(g("download", "pipa")) == "not_a_file"  # tanpa menggantung menunggu penulis
    assert code(g("download", "")) == "is_folder"
    assert g("download", "tidak-ada").status_code == 404 and code(g("download", "tidak-ada")) == "not_found"
    assert code(g("download-zip", "main.py")) == "not_a_folder"
    assert zipfile.ZipFile(io.BytesIO(g("download-zip", "").content)).namelist() == [f"{project}/main.py"]


def test_zip_content(client, auth, project):
    root = root_of(project)
    for d in (".git", "node_modules/x", "src/__pycache__", "kosong", "build"):
        (root / d).mkdir(parents=True)
        if d != "kosong":
            (root / d / "f").write_text("lewati")
    (root / "src" / "berkas é.bin").write_bytes(BLOB)
    (root / "src" / "run.sh").write_text("#!/bin/sh\n")
    (root / "src" / "run.sh").chmod(0o755)
    (root / "src" / "foto.png").write_bytes(b"\x89PNG" + BLOB)
    os.utime(root / "src" / "run.sh", (0, 0))  # 1970: di luar rentang tanggal ZIP
    r = client.get(f"{BASE}/download-zip", params={"project_id": project}, headers=auth)
    assert r.status_code == 200 and r.headers["content-type"] == "application/zip"
    assert f'filename="{project}.zip"' in r.headers["content-disposition"]
    z = zipfile.ZipFile(io.BytesIO(r.content))
    assert z.testzip() is None
    p = project
    assert sorted(z.namelist()) == sorted([f"{p}/main.py", f"{p}/kosong/", f"{p}/src/berkas é.bin", f"{p}/src/run.sh",
                                           f"{p}/src/foto.png"])
    assert z.read(f"{p}/src/berkas é.bin") == BLOB and z.read(f"{p}/src/foto.png") == b"\x89PNG" + BLOB
    assert z.getinfo(f"{p}/src/run.sh").external_attr >> 16 & 0o777 == 0o755
    assert int(r.headers["x-zip-files"]) == 4
    # folder yang diminta langsung tetap bisa diunduh walau namanya termasuk daftar yang dilewati
    r = client.get(f"{BASE}/download-zip", params={"project_id": project, "path": "build"}, headers=auth)
    assert zipfile.ZipFile(io.BytesIO(r.content)).namelist() == ["build/f"]


def test_zip_limits_rejected_before_body(client, auth, project, monkeypatch):
    (root_of(project) / "besar").write_bytes(BLOB)
    monkeypatch.setattr(svc().settings, "max_zip_mb", 1)
    r = client.get(f"{BASE}/download-zip", params={"project_id": project}, headers=auth)
    assert r.status_code == 413 and code(r) == "zip_too_large"
    monkeypatch.setattr(ts, "MAX_ZIP_ENTRIES", 2)
    r = client.get(f"{BASE}/download-zip", params={"project_id": project}, headers=auth)
    assert r.status_code == 413 and code(r) == "zip_too_many_files"
