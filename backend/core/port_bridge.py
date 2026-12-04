"""Jembatan port: membuka server web program pengguna yang berjalan di sandbox TANPA jaringan.

Program pengguna dijalankan bubblewrap dengan ``--unshare-all``: punya network namespace sendiri yang
hanya berisi loopback, jadi ``app.run(port=5000)`` tidak bisa dicapai dari luar (bahkan dari host).

Solusinya tanpa membuka jaringan sandbox: program dibungkus skrip kecil (``BRIDGE_CODE``) yang
  1. fork satu proses jembatan, lalu ``exec`` program asli (PID, stdin/stdout, exit code tetap milik program);
  2. proses jembatan memantau ``/proc/net/tcp{,6}`` di namespace sandbox. Untuk tiap port TCP yang LISTEN
     ia membuat Unix socket ``<dir>/p<port>`` di folder yang di-bind ke sandbox, dan meneruskan setiap
     koneksi ke ``127.0.0.1:<port>`` di dalam sandbox.
Unix socket terikat ke filesystem, bukan network namespace, jadi server Coding_server (di luar sandbox)
bisa terhubung ke sana dan menjadi reverse proxy (lihat ``backend/api/preview.py``).

Program tetap tidak punya akses internet/LAN; yang terbuka hanya jalur masuk lewat proxy yang
memerlukan token milik pemilik job.
"""
from __future__ import annotations

import os
import shutil
from functools import lru_cache
from pathlib import Path

MAX_PORTS = 16
# Batas panjang path Unix socket (sun_path) di Linux adalah 108 byte termasuk NUL.
_MAX_SOCK_PATH = 100

BRIDGE_CODE = r'''
import os, socket, sys, threading, time

def _main():
    d, argv = sys.argv[1], sys.argv[3:]
    me = os.getpid()
    try:
        pid = os.fork()
    except OSError:
        pid = -1  # gagal fork: jalankan program tanpa jembatan
    if pid != 0:
        try:
            os.execvp(argv[0], argv)
        except OSError as e:
            sys.stderr.write("tidak bisa menjalankan %s: %s\n" % (argv[0], e))
            os._exit(127)
    # ---- proses jembatan (anak) ----
    try:
        nul = os.open(os.devnull, os.O_RDWR)
        for fd in (0, 1, 2):  # jangan tahan pipe stdout/stderr/stdin milik program
            os.dup2(nul, fd)
        os.close(nul)
    except OSError:
        pass
    _bridge(d, me)

def _listening():
    ports = set()
    for f in ("/proc/net/tcp", "/proc/net/tcp6"):
        try:
            with open(f) as fh:
                lines = fh.read().splitlines()[1:]
        except OSError:
            continue
        for ln in lines:
            p = ln.split()
            if len(p) > 3 and p[3] == "0A":
                try:
                    ports.add(int(p[1].rsplit(":", 1)[1], 16))
                except ValueError:
                    pass
    return ports

def _pump(src, dst):
    try:
        while True:
            b = src.recv(65536)
            if not b:
                break
            dst.sendall(b)
    except OSError:
        pass
    for s, how in ((dst, socket.SHUT_WR), (src, socket.SHUT_RD)):
        try:
            s.shutdown(how)
        except OSError:
            pass

def _handle(conn, port):
    up = None
    for host in ("127.0.0.1", "::1"):
        try:
            up = socket.create_connection((host, port), timeout=5)
            up.settimeout(None)
            break
        except OSError:
            up = None
    if up is None:
        conn.close()
        return
    t = threading.Thread(target=_pump, args=(up, conn), daemon=True)
    t.start()
    _pump(conn, up)
    t.join()
    conn.close()
    up.close()

def _serve(lsock, port):
    while True:
        try:
            c, _ = lsock.accept()
        except OSError:
            return
        threading.Thread(target=_handle, args=(c, port), daemon=True).start()

def _bridge(d, parent):
    active = {}
    while True:
        if os.getppid() != parent:  # program selesai: jembatan ikut berhenti
            break
        now = _listening()
        for port in list(active):
            if port not in now:
                try:
                    active.pop(port).close()
                    os.unlink(os.path.join(d, "p%d" % port))
                except OSError:
                    pass
        for port in sorted(now):
            if port in active or len(active) >= %(max_ports)d:
                continue
            path = os.path.join(d, "p%d" % port)
            try:
                if os.path.exists(path):
                    os.unlink(path)
                s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
                s.bind(path)
                os.chmod(path, 0o600)
                s.listen(64)
            except OSError:
                continue
            active[port] = s
            threading.Thread(target=_serve, args=(s, port), daemon=True).start()
        time.sleep(0.5)
    for port, s in active.items():
        try:
            s.close()
            os.unlink(os.path.join(d, "p%d" % port))
        except OSError:
            pass
    os._exit(0)

_main()
'''.replace("%(max_ports)d", str(MAX_PORTS))


@lru_cache
def bridge_python() -> str | None:
    """Python sistem (di bawah /usr, jadi terlihat di dalam sandbox) untuk menjalankan jembatan."""
    for name in ("python3", "python"):
        exe = shutil.which(name, path="/usr/local/bin:/usr/bin:/bin")
        if exe:
            real = os.path.realpath(exe)
            if real.startswith("/usr/"):
                return real
    return None


def bridge_supported(bridge_dir: Path) -> bool:
    return bridge_python() is not None and len(str(bridge_dir / f"p{65535}")) <= _MAX_SOCK_PATH


def wrap_argv(argv: list[str], bridge_dir: Path) -> list[str]:
    """Bungkus argv program dengan jembatan port. Pemanggil memastikan ``bridge_supported``."""
    return [bridge_python() or "python3", "-I", "-S", "-c", BRIDGE_CODE, str(bridge_dir), "--", *argv]


def socket_path(bridge_dir: Path, port: int) -> Path:
    return bridge_dir / f"p{int(port)}"


def ports(bridge_dir: Path | None) -> list[int]:
    """Port yang sedang LISTEN di dalam sandbox (punya socket jembatan)."""
    if bridge_dir is None:
        return []
    out = []
    try:
        for e in os.scandir(bridge_dir):
            if e.name.startswith("p") and e.name[1:].isdigit():
                out.append(int(e.name[1:]))
    except OSError:
        return []
    return sorted(out)
