"""Alat editor (language server & formatter) untuk bahasa yang runtimenya dipasang belakangan.

| Bahasa | Language server            | Formatter      | Sumber                                          |
|--------|----------------------------|----------------|-------------------------------------------------|
| Rust   | rust-analyzer (+ rust-src) | rustfmt        | komponen resmi toolchain (versi sama dgn rustc) |
| Dart   | dart language-server       | dart format    | bawaan Dart SDK                                 |
| Zig    | zls                        | zig fmt        | builds.zigtools.org (cocok dgn versi zig)       |
| Lua    | lua-language-server        | StyLua         | rilis GitHub resmi                              |
| Ruby   | ruby-lsp                   | rufo           | RubyGems (butuh Ruby dengan modul yaml/psych)   |
| Perl   | PerlNavigator              | perltidy       | npm + CPAN                                      |

Semuanya tanpa sudo ke ``<repo>/.lsp/`` (ikut terhapus oleh uninstall.sh), kecuali komponen Rust yang harus satu
folder dengan toolchain (``~/.local/opt/rust``) agar rustfmt menemukan librustc_driver dan rust-analyzer
menemukan kode sumber std (rust-src). Rust dari apt memakai rust-analyzer/rustfmt sistem bila ada.

CLI:  python -m backend.services.editor_tools status
      python -m backend.services.editor_tools install rust lua ...
      python -m backend.services.editor_tools install-available    # semua bahasa yang runtimenya sudah ada
"""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path
from typing import Callable

from backend.services import runtime_service as rt

Log = Callable[[str], None]
LANGS = ("rust", "dart", "zig", "lua", "ruby", "perl")


def base_dir() -> Path:
    from backend.config import BASE_DIR

    return Path(os.environ.get("CS_BASE_DIR", str(BASE_DIR)))


def lsp_dir() -> Path:
    return base_dir() / ".lsp"


def _exe(*names: str) -> Path | None:
    from backend.engines.base_engine import find_executable

    found = find_executable(*names)
    return Path(found) if found else None


def _ok(p: Path | None) -> Path | None:
    return p if p is not None and p.is_file() and os.access(p, os.X_OK) else None


def home_of(exe: Path | None) -> Path | None:
    """Folder instalasi runtime (…/bin/x -> …) bila berada di $HOME; perlu diikat read-only ke sandbox."""
    if exe is None:
        return None
    root = exe.parent.parent if exe.parent.name == "bin" else exe.parent
    return root if Path.home() in root.parents else None


# ---------------------------------------------------------------- lokasi alat
def rust_home() -> Path | None:
    d = rt.USER_DIRS["rust"]
    return d if _ok(d / "bin" / "rustc") else None


def rust_analyzer() -> Path | None:
    h = rust_home()
    return _ok(h / "bin" / "rust-analyzer") if h else _exe("rust-analyzer")


def rustfmt() -> Path | None:
    h = rust_home()
    return _ok(h / "bin" / "rustfmt") if h else _exe("rustfmt")


def dart() -> Path | None:
    return _exe("dart")


def zig() -> Path | None:
    return _exe("zig")


def zls() -> Path | None:
    return _ok(lsp_dir() / "zls" / "zls") or _exe("zls")


def lua_ls() -> Path | None:
    return _ok(lsp_dir() / "lua-language-server" / "bin" / "lua-language-server")


def stylua() -> Path | None:
    return _ok(lsp_dir() / "bin" / "stylua") or _exe("stylua")


def ruby() -> Path | None:
    return _exe("ruby")


def gem_home() -> Path:
    return lsp_dir() / "ruby"


def ruby_lsp() -> Path | None:
    p = gem_home() / "bin" / "ruby-lsp"
    return p if p.is_file() and ruby() else None


def rufo() -> Path | None:
    p = gem_home() / "bin" / "rufo"
    return p if p.is_file() and ruby() else None


def perl() -> Path | None:
    return _exe("perl")


def perlnavigator() -> Path | None:
    p = lsp_dir() / "node_modules" / "perlnavigator-server" / "dist" / "serverMain.js"
    if p.is_file():
        return p
    p = lsp_dir() / "node_modules" / "perlnavigator-server" / "bin" / "perlnavigator"
    return p if p.is_file() else None


def perltidy() -> tuple[Path, Path] | None:
    """(skrip perltidy, folder lib) dari distribusi Perl-Tidy di .lsp/perltidy."""
    d = lsp_dir() / "perltidy"
    script, lib = d / "bin" / "perltidy", d / "lib"
    return (script, lib) if script.is_file() and lib.is_dir() else None


def status() -> dict:
    """Ketersediaan alat per bahasa: {bahasa: {lsp, lsp_ok, format, format_ok, runtime}}."""
    rows = {
        "rust": (rust_analyzer(), "rust-analyzer", rustfmt(), "rustfmt", _exe("rustc")),
        "dart": (dart(), "dart language-server", dart(), "dart format", dart()),
        "zig": (zls(), "zls", zig(), "zig fmt", zig()),
        "lua": (lua_ls(), "lua-language-server", stylua(), "stylua", _exe("lua", "lua5.4")),
        "ruby": (ruby_lsp(), "ruby-lsp", rufo(), "rufo", ruby()),
        "perl": (perlnavigator() if _exe("node") else None, "perlnavigator", perltidy() and perl(), "perltidy", perl()),
    }
    return {k: {"lsp": ln, "lsp_ok": bool(l), "format": fn, "format_ok": bool(f), "runtime": bool(r)}
            for k, (l, ln, f, fn, r) in rows.items()}


# ---------------------------------------------------------------- pemasangan
def _arch(kind: str) -> str | None:
    m = rt.machine()
    table = {
        "luals": {"aarch64": "linux-arm64", "arm64": "linux-arm64", "x86_64": "linux-x64", "amd64": "linux-x64"},
        "stylua": {"aarch64": "linux-aarch64", "arm64": "linux-aarch64", "x86_64": "linux-x86_64",
                   "amd64": "linux-x86_64"},
        "zls": {"aarch64": "aarch64-linux", "arm64": "aarch64-linux", "x86_64": "x86_64-linux",
                "amd64": "x86_64-linux", "armv7l": "arm-linux"},
    }
    return table.get(kind, {}).get(m)


def _tmp_file(suffix: str) -> Path:
    lsp_dir().mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix="cs-tool-", suffix=suffix, dir=str(lsp_dir()))
    os.close(fd)
    return Path(tmp)


def _github_asset(repo: str, pattern: str) -> tuple[str, str, str | None]:
    """(tag, url, sha256|None) berkas rilis GitHub terbaru; sha256 dari field ``digest`` API GitHub."""
    rel = rt._get_json(f"https://api.github.com/repos/{repo}/releases/latest")
    for a in rel.get("assets", []):
        if re.fullmatch(pattern, a["name"]):
            digest = a.get("digest") or ""
            return rel["tag_name"], a["browser_download_url"], digest[7:] if digest.startswith("sha256:") else None
    raise RuntimeError(f"Berkas rilis {pattern} tidak ada di {repo} {rel.get('tag_name')}")


def _install_rust(log: Log) -> None:
    home = rust_home()
    if home is None:
        if rust_analyzer() and rustfmt():
            log("Rust dari sistem: memakai rust-analyzer & rustfmt yang sudah ada")
            return
        raise RuntimeError("rust-analyzer/rustfmt hanya dipasang otomatis untuk Rust yang dipasang CODING_SERVER "
                           "(Rust apt: sudo apt install rust-analyzer rustfmt)")
    out = subprocess.run([str(home / "bin" / "rustc"), "--version"], capture_output=True, text=True, timeout=60).stdout
    m = re.search(r"rustc (\d+\.\d+\.\d+)", out)
    if not m:
        raise RuntimeError(f"Versi rustc tidak terbaca: {out.strip()}")
    ver = m.group(1)
    import tomllib
    import urllib.request

    log(f"Komponen editor untuk Rust {ver}: rust-analyzer, rustfmt, rust-src")
    with urllib.request.urlopen(urllib.request.Request(
            f"https://static.rust-lang.org/dist/channel-rust-{ver}.toml", headers=rt.UA), timeout=120) as r:
        pkg = tomllib.loads(r.read().decode())["pkg"]
    triple = rt._arch("rust")
    for comp, tgt in (("rust-analyzer-preview", triple), ("rustfmt-preview", triple), ("rust-src", "*")):
        t = (pkg.get(comp) or {}).get("target", {}).get(tgt) or {}
        url = t.get("xz_url") or t.get("url")
        if not t.get("available") or not url:
            log(f"  {comp} tidak tersedia untuk {tgt}, dilewati")
            continue
        src = rt._source_tree(f"rust-{comp}", url, log, ".tar.xz" if t.get("xz_url") else ".tar.gz",
                              t.get("xz_hash") if t.get("xz_url") else t.get("hash"))
        try:
            rt._run(["sh", str(src / "install.sh"), f"--prefix={home}", "--disable-ldconfig"], log)
        finally:
            shutil.rmtree(src.parent.parent, ignore_errors=True)
    if not rust_analyzer():
        raise RuntimeError("rust-analyzer tidak terpasang")


def _install_zig(log: Log) -> None:
    z = zig()
    if z is None:
        raise RuntimeError("Zig belum terpasang")
    ver = subprocess.run([str(z), "version"], capture_output=True, text=True, timeout=60).stdout.strip()
    arch = _arch("zls")
    if not arch:
        raise RuntimeError(f"zls tidak tersedia untuk {rt.machine()}")
    info = rt._get_json("https://releases.zigtools.org/v1/zls/select-version?"
                        f"zig_version={ver}&compatibility=only-runtime")
    if "code" in info or arch not in info:
        raise RuntimeError(f"zls untuk Zig {ver} belum tersedia: {info.get('message', '')}".strip())
    log(f"zls {info['version']} (untuk Zig {ver})")
    tmp = _tmp_file(".tar.xz")
    try:
        rt._download(info[arch]["tarball"], tmp, log, info[arch].get("shasum"))
        target = lsp_dir() / "zls"
        rt._extract_into(tmp, target, log)
    finally:
        tmp.unlink(missing_ok=True)
    if not zls():
        raise RuntimeError("Biner zls tidak ditemukan setelah ekstrak")


def _install_lua(log: Log) -> None:
    arch, sarch = _arch("luals"), _arch("stylua")
    if not arch or not sarch:
        raise RuntimeError(f"lua-language-server/StyLua tidak tersedia untuk {rt.machine()}")
    tag, url, sha = _github_asset("LuaLS/lua-language-server", rf"lua-language-server-[\d.]+-{arch}\.tar\.gz")
    log(f"lua-language-server {tag}")
    tmp = _tmp_file(".tar.gz")
    try:
        rt._download(url, tmp, log, sha)
        target = lsp_dir() / "lua-language-server"
        work = Path(tempfile.mkdtemp(prefix="cs-luals-", dir=str(lsp_dir())))
        try:
            rt._unpack(tmp, work)
            rt._swap_in(rt._single_root(work), target)
        finally:
            shutil.rmtree(work, ignore_errors=True)
    finally:
        tmp.unlink(missing_ok=True)
    tag, url, ssha = _github_asset("JohnnyMorganz/StyLua", rf"stylua-{sarch}\.zip")
    log(f"StyLua {tag}")
    tmp = _tmp_file(".zip")
    try:
        rt._download(url, tmp, log, ssha)
        work = Path(tempfile.mkdtemp(prefix="cs-stylua-", dir=str(lsp_dir())))
        try:
            rt._unpack(tmp, work)
            exe = next(work.rglob("stylua"))
            (lsp_dir() / "bin").mkdir(parents=True, exist_ok=True)
            dst = lsp_dir() / "bin" / "stylua"
            shutil.move(str(exe), dst)
            dst.chmod(0o755)
        finally:
            shutil.rmtree(work, ignore_errors=True)
    finally:
        tmp.unlink(missing_ok=True)


def _install_ruby(log: Log) -> None:
    rb = ruby()
    if rb is None:
        raise RuntimeError("Ruby belum terpasang")
    gem = rb.parent / "gem"
    if subprocess.run([str(rb), "-e", "require 'psych'"], capture_output=True, timeout=60).returncode != 0:
        raise RuntimeError("Ruby ini tanpa modul yaml (psych) sehingga gem tidak bisa dipasang. "
                           "Pasang libyaml-dev (sudo apt install libyaml-dev) lalu instal ulang Ruby dari aplikasi.")
    gh = gem_home()
    gh.mkdir(parents=True, exist_ok=True)
    log("ruby-lsp + rufo (RubyGems)")
    rt._run([str(gem if gem.is_file() else "gem"), "install", "--no-document", "--install-dir", str(gh),
             "--bindir", str(gh / "bin"), "ruby-lsp", "rufo"], log,
            env={"GEM_HOME": str(gh), "GEM_PATH": str(gh), "PATH": f"{rb.parent}:{os.environ.get('PATH', '')}"},
            timeout=1800)
    if not ruby_lsp() or not rufo():
        raise RuntimeError("ruby-lsp/rufo tidak terpasang")


def _install_perl(log: Log) -> None:
    if perl() is None:
        raise RuntimeError("Perl belum terpasang")
    rel = rt._get_json("https://fastapi.metacpan.org/v1/release/Perl-Tidy")
    log(f"perltidy {rel['version']} (CPAN)")
    tmp = _tmp_file(".tar.gz")
    try:
        rt._download(rel["download_url"], tmp, log)
        work = Path(tempfile.mkdtemp(prefix="cs-perltidy-", dir=str(lsp_dir())))
        try:
            rt._unpack(tmp, work)
            rt._swap_in(rt._single_root(work), lsp_dir() / "perltidy")
        finally:
            shutil.rmtree(work, ignore_errors=True)
    finally:
        tmp.unlink(missing_ok=True)
    npm, node = _exe("npm"), _exe("node")
    if not npm or not node:
        log("npm tidak ada: PerlNavigator (LSP Perl) dilewati — pasang JavaScript/Node.js lalu ulangi")
        return
    log("PerlNavigator (npm)")
    rt._run([str(npm), "install", "--prefix", str(lsp_dir()), "--no-audit", "--no-fund", "--loglevel", "error",
             "perlnavigator-server"], log, env={"PATH": f"{node.parent}:{os.environ.get('PATH', '')}"}, timeout=1800)
    if not perlnavigator():
        raise RuntimeError("PerlNavigator tidak terpasang")


_INSTALLERS = {"rust": _install_rust, "zig": _install_zig, "lua": _install_lua, "ruby": _install_ruby,
               "perl": _install_perl}


def install(lang: str, log: Log) -> None:
    if lang == "dart":
        log("Dart: language server & formatter sudah bawaan SDK")
        return
    fn = _INSTALLERS.get(lang)
    if fn is None:
        raise RuntimeError(f"Tidak ada alat editor tambahan untuk {lang}")
    fn(log)
    log(f"Alat editor {lang} siap")


def install_for_runtime(engine_id: str, log: Log) -> None:
    """Dipanggil setelah runtime terpasang; kegagalan hanya peringatan (runtime tetap bisa dipakai)."""
    if engine_id not in _INSTALLERS:
        return
    try:
        install(engine_id, log)
    except Exception as e:  # noqa: BLE001 - opsional
        log(f"PERINGATAN: alat editor {engine_id} gagal dipasang: {e}")


def remove(engine_id: str, log: Log) -> None:
    """Hapus alat editor di .lsp/ milik bahasa ini (komponen Rust ikut terhapus bersama toolchain)."""
    paths = {"zig": [lsp_dir() / "zls"], "lua": [lsp_dir() / "lua-language-server", lsp_dir() / "bin" / "stylua"],
             "ruby": [gem_home()], "perl": [lsp_dir() / "perltidy"]}.get(engine_id, [])
    for p in paths:
        if p.is_dir():
            shutil.rmtree(p, ignore_errors=True)
            log(f"Menghapus {p}")
        elif p.exists():
            p.unlink()


def install_available(log: Log) -> int:
    """Pasang alat untuk setiap bahasa yang runtimenya ada tetapi alatnya belum lengkap. Kembalikan jumlah gagal."""
    fails = 0
    for lang, st in status().items():
        if lang == "dart" or not st["runtime"] or (st["lsp_ok"] and st["format_ok"]):
            continue
        try:
            install(lang, log)
        except Exception as e:  # noqa: BLE001
            log(f"[XX] {lang}: {e}")
            fails += 1
    return fails


def _cli(argv: list[str]) -> int:
    if not argv or argv[0] == "status":
        for lang, st in status().items():
            mark = lambda ok: "ok" if ok else "--"  # noqa: E731
            print(f"  {lang:<5} runtime:{mark(st['runtime'])}  lsp:{mark(st['lsp_ok'])} ({st['lsp']})  "
                  f"format:{mark(st['format_ok'])} ({st['format']})")
        return 0
    if argv[0] == "install-available":
        return 1 if install_available(print) else 0
    if argv[0] == "install" and argv[1:]:
        rc = 0
        for lang in argv[1:]:
            try:
                install(lang, print)
            except Exception as e:  # noqa: BLE001
                print(f"[XX] {lang}: {e}")
                rc = 1
        return rc
    print(__doc__)
    return 2


if __name__ == "__main__":
    import sys

    sys.exit(_cli(sys.argv[1:]))
