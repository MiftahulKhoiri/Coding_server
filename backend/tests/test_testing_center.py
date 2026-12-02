"""Testing Center: deteksi, jalankan (dengan penyaring), hasil per kasus, riwayat; plus pengurai output."""
import pytest

from backend.engines.registry import get_registry
from backend.services import test_results
from backend.tests.conftest import wait_job


def put(client, auth, project, path, content):
    r = client.put("/api/v1/files/write", json={"project_id": project, "path": path, "content": content}, headers=auth)
    assert r.status_code == 200, r.text


UNITTEST_FILE = """import unittest


class TestHitung(unittest.TestCase):
    def test_tambah(self):
        self.assertEqual(1 + 1, 2)

    def test_salah(self):
        self.assertEqual(1 + 1, 3)

    @unittest.skip("belum")
    def test_lewat(self):
        pass
"""


def test_detect_run_results_history(client, auth, project):
    put(client, auth, project, "test_hitung.py", UNITTEST_FILE)
    d = client.get("/api/v1/tests/detect", params={"project_id": project}, headers=auth).json()["tests"]
    ids = {t["id"]: t for t in d}
    assert "unittest" in ids and ids["unittest"]["filter"] is True
    tid = "pytest" if "pytest" in ids else "unittest"
    r = client.post("/api/v1/tests/run", json={"project_id": project, "id": tid}, headers=auth)
    assert r.status_code == 202, r.text
    pid = r.json()["process_id"]
    wait_job(client, auth, pid)
    res = client.get(f"/api/v1/tests/results/{pid}", headers=auth).json()
    s = res["summary"]
    assert s["result"] == "failed" and s["passed"] == 1 and s["failed"] == 1 and s["skipped"] == 1, res
    failed = [c for c in res["cases"] if c["status"] == "failed"]
    assert "test_salah" in failed[0]["name"] and "3" in failed[0].get("message", ""), failed
    # penyaring nama tes: hanya yang lulus
    r = client.post("/api/v1/tests/run", json={"project_id": project, "id": tid, "filter": "test_tambah"}, headers=auth)
    pid2 = r.json()["process_id"]
    wait_job(client, auth, pid2)
    res2 = client.get(f"/api/v1/tests/results/{pid2}", headers=auth).json()
    assert res2["summary"]["result"] == "passed" and res2["summary"]["passed"] == 1, res2
    hist = client.get("/api/v1/tests/history", params={"project_id": project}, headers=auth).json()["runs"]
    assert [h["process_id"] for h in hist[:2]] == [pid2, pid]


def test_run_rejects_bad_input(client, auth, project):
    put(client, auth, project, "test_a.py", "def test_a():\n    assert True\n")
    r = client.post("/api/v1/tests/run", json={"project_id": project, "id": "tidakada"}, headers=auth)
    assert r.status_code == 404 and r.json()["error"]["code"] == "test_not_found"
    r = client.post("/api/v1/tests/run", json={"project_id": project, "id": "unittest", "filter": "--help"}, headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "bad_filter"
    # job non-uji tidak bisa dibaca sebagai hasil uji
    run = client.post("/api/v1/execution/run", json={"project_id": project, "path": "test_a.py"}, headers=auth).json()
    wait_job(client, auth, run["process_id"])
    r = client.get(f"/api/v1/tests/results/{run['process_id']}", headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "not_a_test_job"


@pytest.mark.skipif(get_registry().get("rust").get_status()["status"] != "AVAILABLE", reason="Rust tidak terpasang")
def test_cargo_test_cases(client, auth, project):
    put(client, auth, project, "Cargo.toml", '[package]\nname = "uji"\nversion = "0.1.0"\nedition = "2021"\n')
    put(client, auth, project, "src/lib.rs", "pub fn dua() -> i32 { 2 }\n#[cfg(test)]\nmod tests {\n"
        "    #[test] fn benar() { assert_eq!(super::dua(), 2); }\n"
        "    #[test] fn salah() { assert_eq!(super::dua(), 3, \"bukan tiga\"); }\n}\n")
    r = client.post("/api/v1/tests/run", json={"project_id": project, "id": "cargo"}, headers=auth)
    assert r.status_code == 202, r.text
    wait_job(client, auth, r.json()["process_id"], timeout=300)
    res = client.get(f"/api/v1/tests/results/{r.json()['process_id']}", headers=auth).json()
    names = {c["name"]: c for c in res["cases"]}
    if "tests::benar" not in names:
        job = client.get(f"/api/v1/execution/{r.json()['process_id']}", headers=auth).json()
        raise AssertionError((job["stdout"][-1500:], job["stderr"][-1500:], job.get("error")))
    assert names["tests::benar"]["status"] == "passed" and names["tests::salah"]["status"] == "failed", res
    assert "bukan tiga" in names["tests::salah"].get("message", "")


def test_parsers():
    py = ("PASSED tests/test_a.py::test_ok\nFAILED tests/test_a.py::test_bad - assert 1 == 2\n"
          "SKIPPED [1] tests/test_a.py:9: belum\nERROR tests/test_b.py::test_x - NameError\n")
    c = test_results.parse("pytest", py)
    assert [x["status"] for x in c] == ["passed", "failed", "skipped", "error"]
    assert c[1]["message"] == "assert 1 == 2" and c[0]["file"] == "tests/test_a.py"
    go = "=== RUN   TestA\n--- PASS: TestA (0.00s)\n--- FAIL: TestB (0.01s)\n    --- SKIP: TestB/sub (0.00s)\n"
    assert [(x["name"], x["status"]) for x in test_results.parse("go", go)] == [
        ("TestA", "passed"), ("TestB", "failed"), ("TestB/sub", "skipped")]
    prove = "t/a.t .. \nok 1 - satu\nnot ok 2 - dua\nok 3 # SKIP nanti\nt/a.t .. Failed 1/3 subtests\n"
    st = [x["status"] for x in test_results.parse("prove", prove)]
    assert st == ["passed", "failed", "skipped", "failed"]
    s = test_results.summarize([], 2, "COMPLETED")
    assert s["result"] == "failed" and s["total"] == 0
    assert test_results.summarize([], None, "RUNNING")["result"] == "running"
