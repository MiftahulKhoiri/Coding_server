"""Pemeriksaan kompatibilitas mesin: apa yang jalan, terbatas, atau diblokir di mesin ini + cara memperbaikinya.

Hanya memakai pustaka standar Python, jadi bisa dijalankan SEBELUM paket terpasang (dipakai install.sh):

    python3 -m backend.core.compat            # laporan berwarna
    python3 -m backend.core.compat --json     # JSON (juga tersedia di API GET /api/v1/system/compat)

Setiap pemeriksaan menghasilkan {id, label, status: ok|warn|fail, detail, fix, affects}. ``fail`` berarti fitur
yang disebut di ``affects`` tidak bisa dipakai di mesin ini sampai ``fix`` dijalankan.
"""
from __future__ import annotations

import json
import os
import platform
import re
import shutil
import subprocess
import sys
from pathlib import Path

OK, WARN, FAIL = "ok", "warn", "fail"

# Debugger C/C++/Rust memakai mode DAP bawaan gdb (`gdb -i=dap`). Ada sejak gdb 14, tetapi alur
# launch → configurationDone baru berjalan benar mulai gdb 16 (gdb 15.1 menolak dengan "notStopped").
# Teruji: gdb 16.3 (Debian 13 / Pi OS trixie) jalan; gdb 15.1 (Ubuntu 24.04) gagal.
GDB_MIN = (16, 0)
_gdb_cache: dict[str, tuple[int, int] | None] = {}

# Nama paket sistem per manajer paket: git, bubblewrap, curl, venv Python.
PKG = {
    "apt": ("sudo apt install", {"git": "git", "bwrap": "bubblewrap", "curl": "curl", "venv": "python3-venv",
                                 "gdb": "gdb"}),
    "dnf": ("sudo dnf install", {"git": "git", "bwrap": "bubblewrap", "curl": "curl", "venv": "python3",
                                 "gdb": "gdb"}),
    "pacman": ("sudo pacman -S", {"git": "git", "bwrap": "bubblewrap", "curl": "curl", "venv": "python",
                                  "gdb": "gdb"}),
    "zypper": ("sudo zypper install", {"git": "git", "bwrap": "bubblewrap", "curl": "curl", "venv": "python3",
                                       "gdb": "gdb"}),
    "apk": ("sudo apk add", {"git": "git", "bwrap": "bubblewrap", "curl": "curl", "venv": "python3",
                             "gdb": "gdb"}),
}

APPARMOR_PROFILE = """abi <abi/4.0>,
include <tunables/global>

profile bwrap /usr/bin/bwrap flags=(unconfined) {
  userns,
  include if exists <local/bwrap>
}
"""


def _check(cid: str, label: str, status: str, detail: str, fix: str = "", affects: str = "") -> dict:
    return {"id": cid, "label": label, "status": status, "detail": detail, "fix": fix, "affects": affects}


def _read(path: str) -> str | None:
    try:
        return Path(path).read_text().strip()
    except OSError:
        return None


def package_manager() -> str | None:
    for pm in ("apt", "dnf", "pacman", "zypper", "apk"):
        if shutil.which("apt-get" if pm == "apt" else pm):
            return pm
    return None


def install_hint(*what: str) -> str:
    pm = package_manager()
    if pm is None:
        return "Pasang lewat manajer paket distro: " + ", ".join(what)
    cmd, names = PKG[pm]
    return f"{cmd} " + " ".join(dict.fromkeys(names.get(w, w) for w in what))


def os_release() -> dict[str, str]:
    out: dict[str, str] = {}
    for line in (_read("/etc/os-release") or "").splitlines():
        k, _, v = line.partition("=")
        out[k] = v.strip().strip('"')
    return out


def in_container() -> str | None:
    if Path("/.dockerenv").exists():
        return "docker"
    if Path("/run/.containerenv").exists():
        return "podman"
    if shutil.which("systemd-detect-virt"):
        try:
            r = subprocess.run(["systemd-detect-virt", "-c"], capture_output=True, text=True, timeout=5)
            if r.returncode == 0 and r.stdout.strip() not in ("", "none"):
                return r.stdout.strip()
        except Exception:
            pass
    return None


# ---------------------------------------------------------------- gdb
def gdb_version(gdb: str | None) -> tuple[int, int] | None:
    """Versi gdb (mayor, minor) dari `gdb --version`; None bila tidak terbaca."""
    if not gdb:
        return None
    if gdb not in _gdb_cache:
        try:
            out = subprocess.run([gdb, "--version"], capture_output=True, text=True, timeout=20).stdout
            m = re.search(r"(\d+)\.(\d+)", out.splitlines()[0] if out else "")
            _gdb_cache[gdb] = (int(m.group(1)), int(m.group(2))) if m else None
        except Exception:
            _gdb_cache[gdb] = None
    return _gdb_cache[gdb]


def gdb_problem(gdb: str | None) -> str | None:
    """Alasan debugger gdb tidak bisa dipakai (None = siap)."""
    if not gdb:
        return f"gdb belum terpasang ({install_hint('gdb')})"
    ver = gdb_version(gdb)
    if ver is None:
        return "versi gdb tidak terbaca"
    if ver < GDB_MIN:
        return (f"gdb {ver[0]}.{ver[1]} terlalu lama; debugger C/C++/Rust butuh gdb >= {GDB_MIN[0]} (mode DAP). "
                "Pakai distro lebih baru (mis. Debian 13 / Ubuntu 25.04+) atau pasang gdb baru.")
    return None


# ---------------------------------------------------------------- sandbox
def bwrap_probe() -> tuple[bool, str]:
    exe = shutil.which("bwrap")
    if not exe:
        return False, "bwrap tidak ditemukan"
    try:
        r = subprocess.run([exe, "--ro-bind", "/", "/", "--unshare-all", "--die-with-parent", "true"],
                           capture_output=True, text=True, timeout=10)
    except Exception as e:  # noqa: BLE001
        return False, str(e)
    return r.returncode == 0, (r.stderr or r.stdout).strip()


def sandbox_check() -> dict:
    affects = "Run, build, terminal, Git, LSP, debugger, AI Agent (semua yang menjalankan kode)"
    if not shutil.which("bwrap"):
        return _check("sandbox", "Sandbox (bubblewrap)", FAIL, "bubblewrap belum terpasang; server menolak "
                      "menjalankan kode tanpa sandbox.", install_hint("bwrap"), affects)
    ok, err = bwrap_probe()
    if ok:
        return _check("sandbox", "Sandbox (bubblewrap)", OK, "bubblewrap bisa membuat namespace terisolasi.")
    fixes = []
    why = f"bubblewrap gagal membuat namespace: {err or 'tanpa pesan'}."
    if _read("/proc/sys/kernel/apparmor_restrict_unprivileged_userns") == "1":
        why = ("AppArmor membatasi user namespace untuk program biasa (bawaan Ubuntu 23.10+/24.04), "
               "jadi bubblewrap ditolak.")
        fixes.append("Izinkan khusus bubblewrap (disarankan, tidak melemahkan program lain): "
                     "./scripts/install.sh --install-deps, atau manual: tulis profil AppArmor ke "
                     "/etc/apparmor.d/bwrap lalu sudo apparmor_parser -r /etc/apparmor.d/bwrap")
    if _read("/proc/sys/kernel/unprivileged_userns_clone") == "0":
        why = "Kernel mematikan user namespace untuk user biasa (kernel.unprivileged_userns_clone=0)."
        fixes.append("sudo sysctl -w kernel.unprivileged_userns_clone=1 (permanen: tambahkan ke "
                     "/etc/sysctl.d/99-userns.conf)")
    if _read("/proc/sys/user/max_user_namespaces") == "0":
        why = "user.max_user_namespaces=0: user namespace dimatikan."
        fixes.append("sudo sysctl -w user.max_user_namespaces=15000")
    ct = in_container()
    if ct:
        why += f" Server berjalan di container ({ct})."
        fixes.append("Jalankan CODING_SERVER langsung di host, atau izinkan user namespace di container "
                     "(Docker: --security-opt seccomp=unconfined --security-opt apparmor=unconfined; "
                     "LXC/Proxmox: aktifkan nesting).")
    return _check("sandbox", "Sandbox (bubblewrap)", FAIL, why, " · ".join(fixes) or "Lihat docs/TROUBLESHOOTING.md",
                  affects)


# ---------------------------------------------------------------- pemeriksaan
def run_checks(base: Path | None = None) -> list[dict]:
    base = base or Path(__file__).resolve().parents[2]
    checks: list[dict] = []

    # OS
    rel = os_release()
    name = rel.get("PRETTY_NAME") or platform.system()
    if platform.system() != "Linux":
        checks.append(_check("os", "Sistem operasi", FAIL, f"{name}: CODING_SERVER butuh Linux (bubblewrap, /proc).",
                             "Pakai Linux (PC, Raspberry Pi, VPS) atau WSL2 di Windows.", "Seluruh server"))
    else:
        checks.append(_check("os", "Sistem operasi", OK, f"{name} · kernel {platform.release()}"))

    # Arsitektur
    arch = platform.machine()
    if arch in ("aarch64", "arm64", "x86_64", "amd64"):
        checks.append(_check("arch", "Arsitektur CPU", OK, arch))
    elif arch in ("armv7l", "armv6l"):
        checks.append(_check("arch", "Arsitektur CPU", WARN, f"{arch} (32-bit): .NET dan PHP statis tidak tersedia; "
                             "sebagian paket Python mungkin dikompilasi saat instal (lambat).",
                             "Pakai OS 64-bit bila perangkat mendukung (Pi 3/4/5 bisa).", "Sebagian bahasa"))
    else:
        checks.append(_check("arch", "Arsitektur CPU", WARN, f"{arch}: belum pernah diuji.", "", "Pengunduhan runtime"))

    # libc
    libc = platform.libc_ver()[0] or ("musl" if list(Path("/lib").glob("ld-musl*")) else "")
    if libc == "musl":
        checks.append(_check("libc", "Pustaka C", WARN, "musl (mis. Alpine): runtime yang diunduh (Node, Go, JDK, "
                             "PHP) dibuat untuk glibc dan bisa gagal.", "Pasang runtime lewat apk, atau pakai distro "
                             "glibc (Debian/Ubuntu/Fedora).", "Pemasangan bahasa dari aplikasi"))

    # Python
    v = sys.version_info
    if v < (3, 10):
        checks.append(_check("python", "Python", FAIL, f"Python {v.major}.{v.minor}: butuh >= 3.10.",
                             "Pasang Python 3.10 atau lebih baru.", "Seluruh server"))
    else:
        home = str(Path.home())
        where = " (di $HOME: folder-nya ikut dibaca di sandbox)" if os.path.realpath(sys.executable).startswith(home + "/") else ""
        checks.append(_check("python", "Python", OK, f"Python {v.major}.{v.minor}.{v.micro}{where}"))

    # RAM & disk
    try:
        total = int(next(line.split()[1] for line in Path("/proc/meminfo").read_text().splitlines()
                         if line.startswith("MemTotal:"))) // 1024
    except Exception:
        total = 0
    if total and total < 900:
        checks.append(_check("ram", "RAM", WARN, f"{total} MB: sangat kecil; tutup editor/terminal yang tidak dipakai.",
                             "", "Kinerja"))
    elif total:
        checks.append(_check("ram", "RAM", OK, f"{total} MB · {os.cpu_count() or 1} CPU · batas menyesuaikan otomatis"))
    try:
        free = shutil.disk_usage(base).free // 2**20
    except OSError:
        free = -1
    if 0 <= free < 500:
        checks.append(_check("disk", "Ruang disk", FAIL, f"Sisa {free} MB di {base}.", "Kosongkan disk (butuh >= 2 GB).",
                             "Instalasi, backup"))
    elif 0 <= free < 2048:
        checks.append(_check("disk", "Ruang disk", WARN, f"Sisa {free} MB: cukup untuk server, sempit untuk runtime "
                             "bahasa & backup.", "Sediakan >= 2 GB.", "Pemasangan bahasa, backup"))
    elif free >= 0:
        checks.append(_check("disk", "Ruang disk", OK, f"Sisa {free / 1024:.1f} GB"))

    # Sandbox
    checks.append(sandbox_check())

    # Manajer paket
    pm = package_manager()
    if pm == "apt":
        checks.append(_check("pkg", "Manajer paket", OK, "apt (paket sistem bisa dipasang otomatis dengan --install-deps)"))
    elif pm:
        checks.append(_check("pkg", "Manajer paket", OK, f"{pm} (install.sh --install-deps memakai {pm})"))
    else:
        checks.append(_check("pkg", "Manajer paket", WARN, "Tidak dikenali: paket sistem harus dipasang manual.",
                             "Pasang git, bubblewrap, curl, python3-venv secara manual.", "Instalasi otomatis"))

    # Start otomatis
    if shutil.which("systemctl") and Path("/run/systemd/system").is_dir():
        checks.append(_check("autostart", "Jalan otomatis saat boot", OK, "systemd tersedia"))
    else:
        checks.append(_check("autostart", "Jalan otomatis saat boot", WARN, "Tanpa systemd: dipakai cron @reboot.",
                             "Pastikan cron aktif, atau jalankan ./scripts/start.sh manual.", "Auto-start"))

    # Git
    if shutil.which("git"):
        checks.append(_check("git", "Git", OK, "git tersedia"))
    else:
        checks.append(_check("git", "Git", WARN, "git belum terpasang.", install_hint("git"), "Fitur Git, profil model"))

    # Debugger
    gdb = shutil.which("gdb")
    prob = gdb_problem(gdb)
    if prob is None:
        ver = gdb_version(gdb)
        checks.append(_check("debugger", "Debugger C/C++/Rust", OK, f"gdb {ver[0]}.{ver[1]}"))
    else:
        checks.append(_check("debugger", "Debugger C/C++/Rust", WARN, prob,
                             install_hint("gdb") if not gdb else "", "Debugger C/C++/Rust (Python tetap bisa)"))
    return checks


def summary(checks: list[dict]) -> dict:
    counts = {s: sum(1 for c in checks if c["status"] == s) for s in (OK, WARN, FAIL)}
    verdict = "blocked" if counts[FAIL] else "limited" if counts[WARN] else "ready"
    return {**counts, "verdict": verdict}


def report(base: Path | None = None) -> dict:
    checks = run_checks(base)
    return {"checks": checks, "summary": summary(checks)}


def _print(rep: dict) -> None:
    color = sys.stdout.isatty()
    mark = {OK: ("\033[32m✓\033[0m" if color else "[OK]  "), WARN: ("\033[33m!\033[0m" if color else "[WARN]"),
            FAIL: ("\033[31m✗\033[0m" if color else "[FAIL]")}
    for c in rep["checks"]:
        print(f"{mark[c['status']]} {c['label']}: {c['detail']}")
        if c["status"] != OK and c["affects"]:
            print(f"    berpengaruh pada: {c['affects']}")
        if c["status"] != OK and c["fix"]:
            print(f"    perbaikan: {c['fix']}")
    s = rep["summary"]
    text = {"ready": "SIAP — semua fitur bisa dipakai di mesin ini",
            "limited": "BISA DIPAKAI — sebagian fitur terbatas (lihat tanda !)",
            "blocked": "ADA YANG DIBLOKIR — perbaiki tanda ✗ agar fitur itu bisa dipakai"}[s["verdict"]]
    print(f"Kompatibilitas: {text} ({s[OK]} ok, {s[WARN]} peringatan, {s[FAIL]} diblokir)")


def main(argv: list[str] | None = None) -> int:
    argv = sys.argv[1:] if argv is None else argv
    rep = report()
    if "--json" in argv:
        print(json.dumps(rep, ensure_ascii=False, indent=2))
    elif "--apparmor-profile" in argv:
        print(APPARMOR_PROFILE, end="")
    else:
        _print(rep)
    return 1 if rep["summary"]["verdict"] == "blocked" else 0


if __name__ == "__main__":
    raise SystemExit(main())
