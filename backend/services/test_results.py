"""Mengurai output uji (pytest -rA, unittest -v, go test -v, cargo test, prove -v) jadi daftar kasus per tes.

Hanya membaca teks output job; tidak menjalankan apa pun. Framework yang tidak dikenali (npm test, make test,
zig build test) tetap mendapat ringkasan dari kode keluar job.
"""
from __future__ import annotations

import re

MAX_CASES = 2000

_PYTEST = re.compile(r"^(PASSED|FAILED|ERROR|SKIPPED|XFAIL|XPASS)\s+(\S+?)(?:\s+-\s+(.*))?$")
_PYTEST_SKIP = re.compile(r"^SKIPPED\s+\[\d+\]\s+(\S+?):\d+:\s*(.*)$")
_UNITTEST = re.compile(r"^(\w+)\s+\(([\w.]+)\)(?:\n.*?)?\s+\.\.\.\s+(ok|FAIL|ERROR|skipped.*|expected failure|unexpected success)$", re.M)
_UNITTEST_FAIL = re.compile(r"^(FAIL|ERROR):\s+(\w+)\s+\(([\w.]+)\)\n-+\n(.*?)(?=\n={20,}|\n-{20,}\nRan |\Z)", re.M | re.S)
_GO = re.compile(r"^\s*--- (PASS|FAIL|SKIP): (\S+) \(([\d.]+)s\)")
_CARGO = re.compile(r"^test (\S+) \.\.\. (ok|FAILED|ignored)")
_PROVE = re.compile(r"^(t/\S+\.t) \.+\s*(ok|skipped.*|Failed.*|Dubious.*)")
_TAP = re.compile(r"^(not ok|ok)\s+(\d+)(?:\s+-?\s*(.*?))?(?:\s+#\s*(SKIP|TODO).*)?$")

STATUS = {"PASSED": "passed", "XPASS": "passed", "ok": "passed", "PASS": "passed", "FAILED": "failed", "FAIL": "failed",
          "ERROR": "error", "SKIPPED": "skipped", "XFAIL": "skipped", "SKIP": "skipped", "ignored": "skipped",
          "expected failure": "skipped", "unexpected success": "failed"}


def _case(name: str, status: str, message: str | None = None, file: str | None = None,
          duration: float | None = None) -> dict:
    c = {"name": name, "status": status}
    if message:
        c["message"] = message.strip()[:2000]
    if file:
        c["file"] = file
    if duration is not None:
        c["duration"] = duration
    return c


def _parse_pytest(text: str) -> list[dict]:
    cases = []
    for line in text.splitlines():
        m = _PYTEST_SKIP.match(line)
        if m:
            cases.append(_case(m.group(1), "skipped", m.group(2), file=m.group(1)))
            continue
        m = _PYTEST.match(line)
        if m:
            node = m.group(2)
            cases.append(_case(node, STATUS[m.group(1)], m.group(3), file=node.split("::")[0]))
    return cases


def _parse_unittest(text: str) -> list[dict]:
    fails = {(m.group(2), m.group(3)): m.group(4) for m in _UNITTEST_FAIL.finditer(text)}
    cases = []
    for m in _UNITTEST.finditer(text):
        st = m.group(3)
        status = "skipped" if st.startswith("skipped") else STATUS.get(st, "failed")
        name = f"{m.group(2)}.{m.group(1)}" if not m.group(2).endswith(m.group(1)) else m.group(2)
        cases.append(_case(name, status, fails.get((m.group(1), m.group(2)))))
    return cases


def _parse_go(text: str) -> list[dict]:
    return [_case(m.group(2), STATUS[m.group(1)], duration=float(m.group(3)))
            for m in map(_GO.match, text.splitlines()) if m]


def _parse_cargo(text: str) -> list[dict]:
    cases = [_case(m.group(1), STATUS[m.group(2)]) for m in map(_CARGO.match, text.splitlines()) if m]
    # pesan panic per tes: blok "---- nama stdout ----"
    for c in cases:
        if c["status"] == "failed":
            m = re.search(rf"^---- {re.escape(c['name'])} stdout ----\n(.*?)(?=\n---- |\n\nfailures:|\Z)", text, re.M | re.S)
            if m:
                c["message"] = m.group(1).strip()[:2000]
    return cases


def _prove_file_case(m: re.Match) -> dict:
    st = m.group(2)
    status = "passed" if st == "ok" else "skipped" if st.startswith("skipped") else "failed"
    return _case(m.group(1), status, None if st == "ok" else st, file=m.group(1))


def _tap_case(line: str, m: re.Match, current: str) -> dict:
    skip = re.search(r"#\s*(SKIP|TODO)", line, re.I)
    status = "skipped" if skip else ("passed" if m.group(1) == "ok" else "failed")
    desc = re.sub(r"\s*#\s*(SKIP|TODO).*$", "", m.group(3) or "", flags=re.I)
    return _case(f"{current} #{m.group(2)} {desc}".strip(), status, file=current)


def _parse_prove(text: str) -> list[dict]:
    cases, current = [], None
    for line in text.splitlines():
        m = _PROVE.match(line)
        if m:
            cases.append(_prove_file_case(m))
            continue
        if line.startswith("t/") and line.rstrip().endswith(".."):
            current = line.split()[0]
        m = _TAP.match(line.strip())
        if m and current:
            cases.append(_tap_case(line, m, current))
    return cases


_PARSERS = {"pytest": _parse_pytest, "unittest": _parse_unittest, "go": _parse_go, "cargo": _parse_cargo,
            "prove": _parse_prove}


def parse(framework: str, stdout: str, stderr: str = "") -> list[dict]:
    """Daftar kasus per tes dari output framework; framework lain → []."""
    fn = _PARSERS.get(framework)
    if fn is None:
        return []
    text = (stdout or "") + ("\n" + stderr if stderr else "")
    return fn(text)[:MAX_CASES]


def summarize(cases: list[dict], exit_code: int | None, status: str) -> dict:
    s = {"passed": 0, "failed": 0, "error": 0, "skipped": 0}
    for c in cases:
        s[c["status"]] = s.get(c["status"], 0) + 1
    s["total"] = len(cases)
    if status in ("QUEUED", "STARTING", "RUNNING"):
        s["result"] = "running"
    elif status == "TIMEOUT":
        s["result"] = "timeout"
    elif status == "CANCELLED":
        s["result"] = "cancelled"
    elif s["failed"] or s["error"] or (exit_code not in (0, None)):
        s["result"] = "failed"
    else:
        s["result"] = "passed"
    return s
