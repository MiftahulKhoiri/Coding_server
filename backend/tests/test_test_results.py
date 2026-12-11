"""Pengurai output uji per framework (Testing Center)."""
from backend.services.test_results import parse, summarize


def by_name(cases):
    return {c["name"]: c for c in cases}


def test_pytest():
    out = ("PASSED tests/test_a.py::test_ok\nFAILED tests/test_a.py::test_bad - assert 1 == 2\n"
           "SKIPPED [1] tests/test_b.py:4: butuh jaringan\nXFAIL tests/test_c.py::test_x\n"
           "ERROR tests/test_d.py::test_e - ImportError")
    c = by_name(parse("pytest", out))
    assert c["tests/test_a.py::test_ok"]["status"] == "passed"
    assert c["tests/test_a.py::test_bad"] == {"name": "tests/test_a.py::test_bad", "status": "failed",
                                              "message": "assert 1 == 2", "file": "tests/test_a.py"}
    assert c["tests/test_b.py"]["status"] == "skipped" and c["tests/test_b.py"]["message"] == "butuh jaringan"
    assert c["tests/test_c.py::test_x"]["status"] == "skipped" and c["tests/test_d.py::test_e"]["status"] == "error"


def test_unittest_with_failure_message():
    out = ("test_a (mod.T) ... ok\ntest_b (mod.T) ... FAIL\ntest_c (mod.T) ... skipped 'x'\n"
           "test_d (mod.T) ... expected failure\n" + "=" * 70 + "\nFAIL: test_b (mod.T)\n" + "-" * 70 +
           "\nTraceback\nAssertionError: 1 != 2\n\n" + "-" * 70 + "\nRan 4 tests")
    c = by_name(parse("unittest", out))
    assert [c[f"mod.T.test_{n}"]["status"] for n in "abcd"] == ["passed", "failed", "skipped", "skipped"]
    assert "AssertionError: 1 != 2" in c["mod.T.test_b"]["message"]


def test_go_cargo_prove():
    go = by_name(parse("go", "--- PASS: TestA (0.00s)\n--- FAIL: TestB (0.12s)\n    --- SKIP: TestB/sub (0.00s)"))
    assert go["TestB"] == {"name": "TestB", "status": "failed", "duration": 0.12} and go["TestB/sub"]["status"] == "skipped"

    cargo = by_name(parse("cargo", "test t::a ... ok\ntest t::b ... FAILED\ntest t::c ... ignored\n\nfailures:\n\n"
                                   "---- t::b stdout ----\nthread panicked at 'boom'\n\nfailures:\n    t::b"))
    assert cargo["t::b"]["message"] == "thread panicked at 'boom'" and cargo["t::c"]["status"] == "skipped"

    prove = parse("prove", "t/a.t .. \nok 1 - satu\nnot ok 2 - dua\nok 3 # SKIP tidak ada\n"
                           "t/a.t .. Failed 1/3 subtests\nt/b.t ..... ok")
    assert [(c["name"], c["status"]) for c in prove] == [
        ("t/a.t #1 satu", "passed"), ("t/a.t #2 dua", "failed"), ("t/a.t #3", "skipped"),
        ("t/a.t", "failed"), ("t/b.t", "passed")]


def test_unknown_framework_and_summary():
    assert parse("npm", "apa saja") == []
    s = summarize([{"status": "passed"}, {"status": "failed"}], 1, "COMPLETED")
    assert s["total"] == 2 and s["failed"] == 1 and s["result"] == "failed"
    assert summarize([], 0, "COMPLETED")["result"] == "passed" and summarize([], None, "TIMEOUT")["result"] == "timeout"
