"""Jembatan port + reverse proxy untuk server web program pengguna di sandbox tanpa jaringan."""
import shutil
import socket
import socketserver
import subprocess
import sys
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler
from pathlib import Path

import httpx
import pytest

from backend.core import port_bridge


class _Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"

    def log_message(self, *a):
        pass

    def address_string(self):  # Unix socket tidak punya alamat IP
        return "uds"

    def _send(self, code, body=b"", headers=()):
        self.send_response(code)
        for k, v in headers:
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/go":
            return self._send(302, headers=[("Location", "http://127.0.0.1:5000/masuk")])
        cookie = self.headers.get("Cookie", "")
        self._send(200, f"halo {self.path} cookie=[{cookie}]".encode(),
                   [("Content-Type", "text/plain"), ("Set-Cookie", "a=1"), ("Set-Cookie", "b=2")])

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        self._send(200, b"echo:" + self.rfile.read(n))


class _UnixHTTP(socketserver.ThreadingMixIn, socketserver.UnixStreamServer):
    daemon_threads = True


@pytest.fixture()
def fake_web_job(client):
    """Job RUNNING palsu dengan 'program' yang mendengarkan port 5000 lewat socket jembatan."""
    from backend.main import app
    from backend.services.execution_service import Job

    svc = app.state.services
    me = client.app.state.services.db.one("SELECT id FROM users WHERE username='admin'")
    bdir = Path(tempfile.mkdtemp(prefix="csb_"))
    srv = _UnixHTTP(str(bdir / "p5000"), _Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    job = Job(id="webjobtest000001", project_id="x", user_id=me["id"], action="run", language="python",
              file="main.py", status="RUNNING", bridge_dir=bdir)
    svc.execution.jobs[job.id] = job
    yield job
    srv.shutdown()
    srv.server_close()
    svc.execution.jobs.pop(job.id, None)
    shutil.rmtree(bdir, ignore_errors=True)


def test_web_proxy_end_to_end(client, auth, fake_web_job):
    job = fake_web_job
    r = client.get(f"/api/v1/execution/{job.id}/web", headers=auth)
    assert r.status_code == 200 and r.json()["ports"] == [5000] and r.json()["available"], r.text
    assert client.get(f"/api/v1/execution/{job.id}", headers=auth).json()["web_ports"] == [5000]
    assert client.post(f"/api/v1/execution/{job.id}/web", params={"port": 6000}, headers=auth).status_code == 404
    t = client.post(f"/api/v1/execution/{job.id}/web", params={"port": 5000}, headers=auth).json()
    base = f"http://127.0.0.1:{t['port']}"

    # tanpa cookie: tidak bisa mengakses aplikasi
    assert httpx.get(base + "/", timeout=10).status_code == 404

    with httpx.Client(base_url=base, timeout=10) as c:
        enter = c.get(t["url"], follow_redirects=False)
        assert enter.status_code == 303 and enter.headers["location"] == "/"
        assert "httponly" in enter.headers["set-cookie"].lower()
        c.cookies.set("milik_app", "ok")
        page = c.get("/static/app.css?v=1")
        assert page.status_code == 200
        assert page.text.startswith("halo /static/app.css?v=1"), page.text
        assert "milik_app=ok" in page.text and "__cs_web" not in page.text  # cookie proxy tidak bocor ke app
        assert page.headers.get_list("set-cookie") == ["a=1", "b=2"]
        go = c.get("/go", follow_redirects=False)
        assert go.status_code == 302 and go.headers["location"] == "/masuk"
        assert c.post("/kirim", content=b"data form").text == "echo:data form"

        job.status = "COMPLETED"
        try:
            assert c.get("/").status_code == 410
        finally:
            job.status = "RUNNING"

    # token palsu ditolak
    assert httpx.get(base + "/__cs_web/abc", timeout=10).status_code in (401, 403)


def test_web_proxy_body_limit_and_session_bound_token(client, project, fake_web_job, monkeypatch):
    """Body di atas batas ditolak 413; tautan Buka web & pratinjau ikut mati setelah sesi pembuatnya logout."""
    job = fake_web_job
    sess = client.post("/api/v1/auth/login", json={"username": "admin", "password": "admin-pass-123"}).json()
    h = {"Authorization": f"Bearer {sess['access_token']}"}
    t = client.post(f"/api/v1/execution/{job.id}/web", params={"port": 5000}, headers=h).json()
    pv = client.post("/api/v1/preview/token", params={"project_id": project}, headers=h)
    base = f"http://127.0.0.1:{t['port']}"
    with httpx.Client(base_url=base, timeout=10) as c:
        assert c.get(t["url"], follow_redirects=False).status_code == 303
        monkeypatch.setattr(client.app.state.services.settings, "web_proxy_max_body_mb", 0)
        assert c.post("/kirim", content=b"lebih dari nol byte").status_code == 413
        monkeypatch.undo()
        assert c.post("/kirim", content=b"ok").text == "echo:ok"
        assert client.post("/api/v1/auth/logout", headers=h).status_code == 200
        assert c.get("/").status_code == 401  # cookie lama tidak berlaku lagi
    with httpx.Client(base_url=base, timeout=10) as c2:
        assert c2.get(t["url"], follow_redirects=False).status_code == 401
    assert pv.status_code == 200, pv.text
    url = pv.json()["url"]
    assert httpx.get(f"http://127.0.0.1:{pv.json()['port']}{url}", timeout=10).status_code == 401


def _netns_ok() -> bool:
    if not shutil.which("unshare"):
        return False
    try:
        return subprocess.run(["unshare", "-rn", "true"], capture_output=True, timeout=10).returncode == 0
    except Exception:
        return False


LO_UP = r'''
import fcntl, os, socket, struct, sys
s = socket.socket()
fcntl.ioctl(s.fileno(), 0x8914, struct.pack("16sH14s", b"lo", 0x1 | 0x8 | 0x40, b"\0" * 14))
os.execvp(sys.argv[1], sys.argv[1:])
'''

SERVER = r'''
import http.server, sys
print("siap", flush=True)
http.server.HTTPServer(("0.0.0.0", 5000), http.server.SimpleHTTPRequestHandler).serve_forever()
'''


@pytest.mark.skipif(not _netns_ok() or port_bridge.bridge_python() is None, reason="butuh network namespace")
def test_bridge_reaches_server_in_isolated_netns(tmp_path):
    """Server di namespace jaringan terpisah: tak terjangkau langsung, tapi terjangkau lewat socket jembatan."""
    bdir = tmp_path / "br"
    bdir.mkdir()
    (tmp_path / "index.html").write_text("isi-sandbox")
    argv = ["unshare", "-rn", sys.executable, "-c", LO_UP,
            *port_bridge.wrap_argv([sys.executable, "-c", SERVER], bdir)]
    p = subprocess.Popen(argv, cwd=tmp_path, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    try:
        for _ in range(60):
            if port_bridge.ports(bdir) == [5000]:
                break
            time.sleep(0.1)
        assert port_bridge.ports(bdir) == [5000]
        with httpx.Client(transport=httpx.HTTPTransport(uds=str(bdir / "p5000")), timeout=10) as c:
            assert c.get("http://x/index.html").text == "isi-sandbox"
        with socket.socket() as s:  # host tidak bisa langsung ke port program
            s.settimeout(1)
            assert s.connect_ex(("127.0.0.1", 5000)) != 0
    finally:
        p.terminate()
        p.wait(10)
    out = p.stdout.read().decode()
    assert "siap" in out  # stdout program tetap mengalir ke Build Output
    for _ in range(40):  # jembatan berhenti dan membersihkan socket setelah program selesai
        if not list(bdir.iterdir()):
            break
        time.sleep(0.1)
    assert list(bdir.iterdir()) == []
