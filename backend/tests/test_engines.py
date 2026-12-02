import pytest

from backend.engines.registry import get_registry
from backend.tests.conftest import wait_job

PROGRAMS = {
    "python": ("main.py", 'import sys\nprint("hasil", sum(range(10)))\nprint("err", file=sys.stderr)\n', "hasil 45"),
    "javascript": ("main.js", 'console.log("hasil", [1,2,3].reduce((a,b)=>a+b));\n', "hasil 6"),
    "php": ("main.php", '<?php echo "hasil " . array_sum([1,2,3]) . "\\n";', "hasil 6"),
    "go": ("main.go", 'package main\nimport "fmt"\nfunc main(){ fmt.Println("hasil", 7*6) }\n', "hasil 42"),
    "c": ("main.c", '#include <stdio.h>\nint main(void){ printf("hasil %d\\n", 6*7); return 0; }\n', "hasil 42"),
    "cpp": ("main.cpp", '#include <iostream>\nint main(){ std::cout << "hasil " << 6*7 << std::endl; }\n', "hasil 42"),
    "java": ("Main.java", 'public class Main { public static void main(String[] a){ System.out.println("hasil " + (6*7)); } }\n', "hasil 42"),
    "csharp": ("Program.cs", 'Console.WriteLine("hasil " + (6*7));\n', "hasil 42"),
    "sql": ("q.sql", "CREATE TABLE t(x INTEGER);\nINSERT INTO t VALUES (42);\nSELECT x AS hasil FROM t;\n", "42"),
    "shell": ("main.sh", 'echo "hasil $((6*7))"\n', "hasil 42"),
    "typescript": ("main.ts", 'enum Op { Kali = 6 }\nconst n: number = Op.Kali * 7;\nconsole.log("hasil", n);\n', "hasil 42"),
    "rust": ("main.rs", 'fn main() { let v: Vec<i32> = vec![6, 7]; println!("hasil {}", v[0] * v[1]); }\n', "hasil 42"),
    "lua": ("main.lua", 'local t = {6, 7}\nprint("hasil " .. t[1] * t[2])\n', "hasil 42"),
    "perl": ("main.pl", 'use strict; use warnings;\nmy @a = (6, 7);\nprint "hasil ", $a[0] * $a[1], "\\n";\n', "hasil 42"),
    "ruby": ("main.rb", 'puts "hasil #{[6, 7].reduce(:*)}"\n', "hasil 42"),
    "dart": ("main.dart", "void main() { final a = [6, 7]; print('hasil ${a[0] * a[1]}'); }\n", "hasil 42"),
    "zig": ("main.zig", 'const std = @import("std");\npub fn main() void { std.debug.print("hasil {d}\\n", .{6 * 7}); }\n', "hasil 42"),
}
ERRORS = {
    "python": ("bad.py", "print(\n"),
    "c": ("bad.c", "int main( { return 0 }\n"),
    "cpp": ("bad.cpp", "int main( { return 0 }\n"),
    "java": ("Bad.java", "public class Bad { void x( }\n"),
    "go": ("bad.go", "package main\nfunc main( {}\n"),
    "javascript": ("bad.js", "function (\n"),
    "typescript": ("bad.ts", 'const x: number = "teks";\n'),
    "rust": ("bad.rs", "fn main() { let x: i32 = ; }\n"),
    "lua": ("bad.lua", "local x = = 1\n"),
    "perl": ("bad.pl", "my $x = ;\n"),
    "ruby": ("bad.rb", "def f(\n"),
    "dart": ("bad.dart", "void main() { int x = 'a'; }\n"),
    "zig": ("bad.zig", "pub fn main() void { const x: u8 = ; }\n"),
}


def test_engine_statuses_are_real(client, auth):
    r = client.get("/api/v1/system/engines", params={"refresh": True}, headers=auth).json()["engines"]
    ids = {e["engine_id"]: e for e in r}
    for lang in ["python", "javascript", "php", "go", "c", "cpp", "java", "csharp", "sql", "web", "shell",
                 "typescript", "rust", "lua", "perl", "ruby", "dart", "zig"]:
        assert lang in ids
        assert ids[lang]["status"] in ("AVAILABLE", "NOT_INSTALLED", "ERROR")
    assert ids["python"]["status"] == "AVAILABLE"


def available(lang):
    return get_registry().get(lang).get_status()["status"] == "AVAILABLE"


@pytest.mark.parametrize("lang", list(PROGRAMS))
def test_run_language(client, auth, project, lang):
    if not available(lang):
        pytest.skip(f"{lang} NOT_INSTALLED di mesin ini")
    fname, code, expect = PROGRAMS[lang]
    client.post("/api/v1/files/create", json={"project_id": project, "path": f"{lang}/{fname}", "content": code}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": f"{lang}/{fname}"}, headers=auth)
    assert r.status_code == 202, r.text
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "COMPLETED", job
    assert job["exit_code"] == 0
    stream = job["stderr"] if lang == "zig" else job["stdout"]  # std.debug.print Zig menulis ke stderr
    assert expect in stream, job
    assert "An issue was encountered" not in job["stdout"]


@pytest.mark.parametrize("lang", list(ERRORS))
def test_compile_error(client, auth, project, lang):
    if not available(lang):
        pytest.skip(f"{lang} NOT_INSTALLED")
    fname, code = ERRORS[lang]
    client.post("/api/v1/files/create", json={"project_id": project, "path": f"err_{lang}/{fname}", "content": code}, headers=auth)
    r = client.post("/api/v1/execution/build", json={"project_id": project, "path": f"err_{lang}/{fname}"}, headers=auth)
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "FAILED"
    assert job["exit_code"] != 0
    assert job["stderr"] or job["stdout"]


def test_stdin_and_args(client, auth, project):
    client.post("/api/v1/files/create", json={"project_id": project, "path": "io.py",
                                              "content": "import sys\nprint(sys.argv[1:], input())\n"}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "io.py", "args": ["a", "b c"],
                                                   "stdin": "halo\n"}, headers=auth)
    job = wait_job(client, auth, r.json()["process_id"])
    assert "['a', 'b c'] halo" in job["stdout"]


def test_timeout(client, auth, project):
    client.post("/api/v1/files/create", json={"project_id": project, "path": "slow.py",
                                              "content": "import time\nwhile True: time.sleep(1)\n"}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "slow.py", "timeout": 2}, headers=auth)
    job = wait_job(client, auth, r.json()["process_id"], timeout=30)
    assert job["status"] == "TIMEOUT"


def test_cancel(client, auth, project):
    import time

    client.post("/api/v1/files/create", json={"project_id": project, "path": "loop.py",
                                              "content": "import time\nprint('mulai', flush=True)\nwhile True: time.sleep(0.1)\n"}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "loop.py"}, headers=auth)
    pid = r.json()["process_id"]
    for _ in range(50):
        if client.get(f"/api/v1/execution/{pid}", headers=auth).json()["status"] == "RUNNING":
            break
        time.sleep(0.1)
    time.sleep(0.5)
    client.post(f"/api/v1/execution/{pid}/stop", headers=auth)
    job = wait_job(client, auth, pid, timeout=20)
    assert job["status"] == "CANCELLED"


def test_memory_limit(client, auth, project):
    client.post("/api/v1/files/create", json={"project_id": project, "path": "mem.py",
                                              "content": "x = bytearray(3 * 1024 * 1024 * 1024)\nprint('tidak boleh sampai sini')\n"}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "mem.py"}, headers=auth)
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "FAILED"
    assert "tidak boleh" not in job["stdout"]


def test_output_streaming_ws(client, auth, token, project):
    client.post("/api/v1/files/create", json={"project_id": project, "path": "stream.py",
                                              "content": "for i in range(3): print('baris', i, flush=True)\n"}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "stream.py"}, headers=auth)
    pid = r.json()["process_id"]
    out, statuses = "", []
    with client.websocket_connect(f"/ws/execution/{pid}?token={token}") as ws:
        while True:
            ev = ws.receive_json()
            if ev["type"] == "stdout":
                out += ev["data"]
            if ev["type"] == "status":
                statuses.append(ev["status"])
            if ev["type"] == "end":
                break
    assert "baris 2" in out
    assert statuses[-1] == "COMPLETED"


def test_web_preview(client, auth):
    r = client.post("/api/v1/projects", json={"name": "web", "language": "web"}, headers=auth)
    pid = r.json()["id"]
    r = client.post("/api/v1/execution/run", json={"project_id": pid, "path": "index.html"}, headers=auth)
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "COMPLETED" and job["preview_path"] == "index.html"
    tok = client.post("/api/v1/preview/token", params={"project_id": pid}, headers=auth).json()
    url = tok["url"]
    if tok.get("port"):
        # origin terpisah: origin API hanya mengalihkan, halaman dilayani server pratinjau di port sendiri
        import httpx

        r = client.get(url, follow_redirects=False)
        assert r.status_code == 307 and r.headers["location"].endswith(f":{tok['port']}{url}"), r.headers
        assert "/api/" not in r.headers["location"]
        base = f"http://127.0.0.1:{tok['port']}"
        page = httpx.get(base + url, timeout=10)
        assert page.status_code == 200 and "Halo dari CODING_SERVER" in page.text
        assert "default-src 'self'" in page.headers["content-security-policy"]
        css = httpx.get(base + url.replace("index.html", "style.css"), timeout=10)
        assert css.status_code == 200 and "text/css" in css.headers["content-type"]
        for bad in ("../../etc/passwd", "..%2F..%2F..%2Fetc%2Fpasswd"):
            r = httpx.get(base + url.replace("index.html", bad), timeout=10, follow_redirects=True)
            assert r.status_code in (400, 401, 403, 404) and "root:" not in r.text, (bad, r.status_code)
        # origin pratinjau tidak punya API sama sekali
        assert httpx.get(base + "/api/v1/system/health", timeout=10).status_code == 404
        assert httpx.get(base + "/docs", timeout=10).status_code == 404
        return
    page = client.get(url)
    assert page.status_code == 200 and "Halo dari CODING_SERVER" in page.text
    css = client.get(url.replace("index.html", "style.css"))
    assert css.status_code == 200 and "text/css" in css.headers["content-type"]
    assert client.get(url.replace("index.html", "../../etc/passwd")).status_code in (401, 403, 404)


def test_preview_same_origin_fallback(client, auth):
    """CS_PREVIEW_PORT=0 / port gagal dibuka: pratinjau tetap jalan di origin API."""
    from backend.main import app

    st = app.state.services.settings
    r = client.post("/api/v1/projects", json={"name": "web2", "language": "web"}, headers=auth)
    pid = r.json()["id"]
    old = st.preview_port_active
    st.preview_port_active = 0
    try:
        tok = client.post("/api/v1/preview/token", params={"project_id": pid}, headers=auth).json()
        assert tok["port"] is None
        page = client.get(tok["url"], follow_redirects=False)
        assert page.status_code == 200 and "Halo dari CODING_SERVER" in page.text
    finally:
        st.preview_port_active = old


def test_python_build_detects_duplicate_definitions(client, auth, project):
    """Route Flask ganda (kasus nyata dari AI Agent) lolos py_compile tapi gagal saat dijalankan."""
    src = ("def login():\n    return 1\n\n\ndef register():\n    return 2\n\n\ndef login():\n    return 3\n")
    client.put("/api/v1/files/write", json={"project_id": project, "path": "dup.py", "content": src}, headers=auth)
    r = client.post("/api/v1/execution/build", json={"project_id": project, "path": "dup.py"}, headers=auth)
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "FAILED", job
    assert "dup.py:9:" in job["stderr"] and "'login' didefinisikan ulang (pertama di baris 1)" in job["stderr"]
    ok = "class A:\n    @property\n    def x(self):\n        return 1\n\n    @x.setter\n    def x(self, v):\n        pass\n"
    client.put("/api/v1/files/write", json={"project_id": project, "path": "ok.py", "content": ok}, headers=auth)
    r = client.post("/api/v1/execution/build", json={"project_id": project, "path": "ok.py"}, headers=auth)
    assert wait_job(client, auth, r.json()["process_id"])["status"] == "COMPLETED"


def test_new_language_templates_and_detection():
    from backend.services.file_service import detect_language
    from backend.services.project_service import TEMPLATES

    reg = get_registry()
    for lang in ("typescript", "rust", "lua", "perl", "ruby", "dart", "zig"):
        fname, _ = TEMPLATES[lang]
        assert reg.for_file(fname).language_id == lang
        assert detect_language(fname) == lang


def test_runtime_catalog_covers_all_engines():
    from backend.services import runtime_service as rs

    for eng in get_registry().all():
        assert eng.language_id in rs.CATALOG, eng.language_id
        user = rs.CATALOG[eng.language_id].get("user")
        if user:
            assert user in rs.USER_DIRS and user in rs.USER_LINKS and user in rs._USER_INSTALLERS


def test_rust_cargo_project(client, auth, project):
    if not available("rust"):
        pytest.skip("rust NOT_INSTALLED")
    files = {
        "crate/Cargo.toml": '[package]\nname = "halo"\nversion = "0.1.0"\nedition = "2021"\n\n[dependencies]\n',
        "crate/src/util.rs": "pub fn kali(a: i32, b: i32) -> i32 { a * b }\n",
        "crate/src/main.rs": 'mod util;\nfn main() { let a: Vec<String> = std::env::args().skip(1).collect();\n'
                             '    println!("hasil {} {:?}", util::kali(6, 7), a); }\n',
    }
    for path, content in files.items():
        client.post("/api/v1/files/create", json={"project_id": project, "path": path, "content": content}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "crate/src/main.rs", "args": ["x"]},
                    headers=auth)
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "COMPLETED", job
    assert 'hasil 42 ["x"]' in job["stdout"], job


def test_find_executable_resolves_rustup_shims(tmp_path, monkeypatch):
    """Shim rustup (rustc/cargo -> rustup) diganti biner toolchain aslinya; tanpa ini rustup mengira dipanggil
    sebagai 'rustup' dan gagal ("unexpected argument")."""
    import os
    import stat

    from backend.engines import base_engine

    tc = tmp_path / "toolchains" / "stable" / "bin"
    tc.mkdir(parents=True)
    real = tc / "rustc"
    real.write_text("#!/bin/sh\necho rustc asli\n")
    real.chmod(real.stat().st_mode | stat.S_IEXEC)
    shim_dir = tmp_path / "cargo" / "bin"
    shim_dir.mkdir(parents=True)
    rustup = shim_dir / "rustup"
    rustup.write_text(f'#!/bin/sh\n[ "$1" = which ] && [ "$2" = rustc ] && echo {real} && exit 0\nexit 1\n')
    rustup.chmod(rustup.stat().st_mode | stat.S_IEXEC)
    (shim_dir / "rustc").symlink_to(rustup)
    (shim_dir / "rustfmt").symlink_to(rustup)
    monkeypatch.setenv("PATH", f"{shim_dir}:{os.environ.get('PATH', '')}")
    base_engine._rustup_which.cache_clear()
    assert base_engine.find_executable("rustc") == str(real)
    # komponen yang tidak terpasang di toolchain -> dianggap tidak ada (bukan shim yang rusak)
    fmt = base_engine.find_executable("rustfmt")
    assert fmt is None or not fmt.endswith("rustup")
    assert base_engine.find_executable("rustup") == str(rustup)
