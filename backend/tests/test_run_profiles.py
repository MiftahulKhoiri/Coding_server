"""Run profile per proyek: simpan/muat, validasi env, dan dipakai saat menjalankan (args, env, cwd, stdin)."""
from backend.tests.conftest import wait_job

PROG = ("import os, sys\n"
        "print('ARGS', sys.argv[1:])\n"
        "print('ENV', os.environ.get('SALAM'))\n"
        "print('CWD', os.path.basename(os.getcwd()))\n"
        "print('IN', sys.stdin.read().strip())\n")


def put_file(client, auth, project, path, content):
    r = client.put("/api/v1/files/write", json={"project_id": project, "path": path, "content": content}, headers=auth)
    assert r.status_code == 200, r.text


def test_run_profiles_roundtrip_and_validation(client, auth, project):
    url = f"/api/v1/projects/{project}/run-profiles"
    assert client.get(url, headers=auth).json() == {"active": None, "profiles": []}
    body = {"active": "dev", "profiles": [{"name": "dev", "file": "app/main.py", "args": ["--port", "8000"],
                                           "env": {"SALAM": "halo"}, "cwd": "app", "timeout": 30}]}
    r = client.put(url, json=body, headers=auth)
    assert r.status_code == 200, r.text
    got = client.get(url, headers=auth).json()
    assert got["active"] == "dev" and got["profiles"][0]["args"] == ["--port", "8000"]
    # tersimpan di dalam proyek (ikut Git & backup)
    f = client.get("/api/v1/files/read", params={"project_id": project, "path": ".codingserver/run.json"}, headers=auth)
    assert f.status_code == 200 and '"SALAM": "halo"' in f.json()["content"]
    # env berbahaya ditolak
    for bad in ({"PATH": "/x"}, {"LD_PRELOAD": "/x.so"}, {"1A": "x"}):
        r = client.put(url, json={"profiles": [{"name": "x", "env": bad}]}, headers=auth)
        assert r.status_code == 422, (bad, r.text)
    # nama ganda & profil aktif yang tidak ada ditolak
    assert client.put(url, json={"profiles": [{"name": "a"}, {"name": "A"}]}, headers=auth).status_code == 422
    r = client.put(url, json={"active": "zzz", "profiles": [{"name": "a"}]}, headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "bad_run_profiles"


def test_run_with_profile_args_env_cwd_stdin(client, auth, project):
    put_file(client, auth, project, "app/main.py", PROG)
    url = f"/api/v1/projects/{project}/run-profiles"
    client.put(url, json={"active": "dev", "profiles": [
        {"name": "dev", "file": "app/main.py", "args": ["a b", "c"], "env": {"SALAM": "halo"}, "cwd": "app",
         "stdin": "masukan\n"},
        {"name": "aktif", "args": ["x"]},
    ]}, headers=auth)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "profile": "dev"}, headers=auth)
    assert r.status_code == 202, r.text
    job = wait_job(client, auth, r.json()["process_id"])
    assert job["status"] == "COMPLETED", job
    out = job["stdout"]
    assert "ARGS ['a b', 'c']" in out and "ENV halo" in out and "CWD app" in out and "IN masukan" in out, out
    # nilai request menang atas profil; profil dengan file kosong memakai path request
    r = client.post("/api/v1/execution/run", json={"project_id": project, "profile": "aktif", "path": "app/main.py",
                                                   "env": {"SALAM": "dari-request"}}, headers=auth)
    out = wait_job(client, auth, r.json()["process_id"])["stdout"]
    assert "ARGS ['x']" in out and "ENV dari-request" in out, out
    # profil tanpa file & tanpa path -> galat jelas
    r = client.post("/api/v1/execution/run", json={"project_id": project, "profile": "aktif"}, headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "no_target"


def test_run_direct_env_cwd_validation(client, auth, project):
    put_file(client, auth, project, "main.py", PROG)
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "main.py", "env": {"PATH": "/tmp"}},
                    headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "bad_env"
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "main.py", "cwd": "../.."},
                    headers=auth)
    assert r.status_code in (400, 403), r.text
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "main.py", "cwd": "main.py"},
                    headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "bad_cwd"
    r = client.post("/api/v1/execution/run", json={"project_id": project, "profile": "tidak-ada", "path": "main.py"},
                    headers=auth)
    assert r.status_code == 404
