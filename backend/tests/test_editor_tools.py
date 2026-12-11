"""Pemasang alat editor (LSP/formatter) tanpa jaringan: pemilihan rilis, checksum, dispatch, hapus."""
import pytest

from backend.services import editor_tools as et
from backend.services import runtime_service as rt


def test_github_asset_picks_file_and_digest(monkeypatch):
    rel = {"tag_name": "v1.2", "assets": [
        {"name": "stylua-linux-x86_64.zip", "browser_download_url": "https://x/a.zip", "digest": "sha256:" + "a" * 64},
        {"name": "stylua-linux-aarch64.zip", "browser_download_url": "https://x/b.zip", "digest": "sha256:" + "b" * 64},
        {"name": "lama.zip", "browser_download_url": "https://x/c.zip"},
    ]}
    monkeypatch.setattr(rt, "_get_json", lambda url: rel)
    assert et._github_asset("o/r", r"stylua-linux-aarch64\.zip") == ("v1.2", "https://x/b.zip", "b" * 64)
    assert et._github_asset("o/r", r"lama\.zip") == ("v1.2", "https://x/c.zip", None)  # rilis lama tanpa digest
    with pytest.raises(RuntimeError, match="tidak ada"):
        et._github_asset("o/r", r"tidak-ada\.zip")


def test_arch_tables(monkeypatch):
    monkeypatch.setattr(rt, "machine", lambda: "aarch64")
    assert et._arch("luals") == "linux-arm64" and et._arch("stylua") == "linux-aarch64"
    assert et._arch("zls") == "aarch64-linux" and et._arch("lain") is None
    monkeypatch.setattr(rt, "machine", lambda: "riscv64")
    assert et._arch("luals") is None


def test_install_dispatch_and_optional_failure(monkeypatch):
    logs: list[str] = []
    called = []
    monkeypatch.setitem(et._INSTALLERS, "lua", lambda log: called.append("lua"))
    et.install("lua", logs.append)
    assert called == ["lua"] and logs[-1] == "Alat editor lua siap"
    et.install("dart", logs.append)  # bawaan SDK, tidak memasang apa pun
    assert "bawaan SDK" in logs[-1]
    with pytest.raises(RuntimeError):
        et.install("cobol", logs.append)

    def boom(log):
        raise RuntimeError("jaringan putus")
    monkeypatch.setitem(et._INSTALLERS, "zig", boom)
    et.install_for_runtime("zig", logs.append)  # kegagalan alat editor hanya peringatan
    assert logs[-1].startswith("PERINGATAN") and "jaringan putus" in logs[-1]
    et.install_for_runtime("python", logs.append)  # bahasa tanpa alat tambahan: diam


def test_install_available_counts_failures(monkeypatch):
    monkeypatch.setattr(et, "status", lambda: {
        "lua": {"runtime": True, "lsp_ok": False, "format_ok": True},
        "zig": {"runtime": True, "lsp_ok": True, "format_ok": True},    # sudah lengkap
        "ruby": {"runtime": False, "lsp_ok": False, "format_ok": False},  # runtime belum ada
        "perl": {"runtime": True, "lsp_ok": False, "format_ok": False},
    })
    done = []
    monkeypatch.setitem(et._INSTALLERS, "lua", lambda log: done.append("lua"))

    def gagal(log):
        raise RuntimeError("x")
    monkeypatch.setitem(et._INSTALLERS, "perl", gagal)
    assert et.install_available(lambda m: None) == 1 and done == ["lua"]


def test_remove_deletes_tool_dirs(monkeypatch, tmp_path):
    monkeypatch.setattr(et, "lsp_dir", lambda: tmp_path)
    (tmp_path / "zls").mkdir()
    (tmp_path / "zls" / "zls").write_text("x")
    (tmp_path / "bin").mkdir()
    (tmp_path / "bin" / "stylua").write_text("x")
    (tmp_path / "lua-language-server").mkdir()
    logs: list[str] = []
    et.remove("zig", logs.append)
    et.remove("lua", logs.append)
    assert not (tmp_path / "zls").exists() and not (tmp_path / "bin" / "stylua").exists()
    assert not (tmp_path / "lua-language-server").exists()
