"""Unduhan runtime diverifikasi dengan checksum SHA-256 resmi sebelum diekstrak."""
import hashlib

import pytest

from backend.services import runtime_service as rt


def test_sha_from_list_formats():
    h = "a" * 64
    text = f"{'b' * 64}  node-v1-linux-x64.tar.gz\n{h}  node-v1-linux-arm64.tar.gz\n"
    assert rt._sha_from_list(text, "node-v1-linux-arm64.tar.gz") == h
    assert rt._sha_from_list(f"{h} *dartsdk.zip\n", "dartsdk.zip") == h  # format sha256sum mode biner
    assert rt._sha_from_list(text, "tidak-ada.tar.gz") is None


def test_download_verifies_sha256(tmp_path):
    src = tmp_path / "runtime.tar.gz"
    src.write_bytes(b"isi arsip runtime")
    good = hashlib.sha256(src.read_bytes()).hexdigest()
    logs: list[str] = []
    dest = tmp_path / "unduh.tar.gz"
    rt._download(src.as_uri(), dest, logs.append, sha256=good)
    assert dest.read_bytes() == b"isi arsip runtime" and any("cocok" in m for m in logs)

    bad = tmp_path / "rusak.tar.gz"
    with pytest.raises(RuntimeError, match="Checksum"):
        rt._download(src.as_uri(), bad, logs.append, sha256="0" * 64)
    assert not bad.exists()  # unduhan yang tidak cocok dihapus, tidak pernah diekstrak

    rt._download(src.as_uri(), tmp_path / "tanpa.tar.gz", logs.append)  # tanpa checksum: tetap jalan, dicatat
    assert any("tidak menerbitkan checksum" in m for m in logs)
