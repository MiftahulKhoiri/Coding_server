"""Testing Center: deteksi perintah uji proyek, jalankan (dengan penyaring nama tes), dan hasil per kasus.

Perintah uji selalu disusun server dari hasil deteksi (pytest/unittest, go test, cargo test, zig build test,
prove, npm test, make test); klien hanya memilih ``id`` dan boleh memberi penyaring nama tes (satu argumen argv).
"""
from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, Field

from backend.core.exceptions import AppError, Forbidden
from backend.dependencies import Services, project_dir, require, services
from backend.services import test_detect, test_results

router = APIRouter(prefix="/tests", tags=["tests"])

LABEL_TO_ID = {"go test": "go", "cargo test": "cargo", "zig build test": "zig", "prove (Perl)": "prove",
               "npm test": "npm", "make test": "make"}


class TestRunRequest(BaseModel):
    project_id: str
    id: str = Field(min_length=1, max_length=20)
    filter: str | None = Field(default=None, max_length=200)


def framework_of(label: str) -> str:
    return LABEL_TO_ID.get(label, label)


@router.get("/detect", summary="Perintah uji yang terdeteksi di proyek")
def detect(project_id: str, user: dict = Depends(require("read")), svc: Services = Depends(services)):
    root = project_dir(svc, project_id, user)
    tests = test_detect.detect(root, svc.settings.cache_dir / "lang")
    return {"tests": [{**t.public(), "filter": test_detect.FILTER_ARGS.get(t.id) is not None} for t in tests]}


@router.post("/run", status_code=202, summary="Jalankan uji (latar belakang; hasil lewat /tests/results)")
async def run(body: TestRunRequest, user: dict = Depends(require("execute")), svc: Services = Depends(services)):
    root = project_dir(svc, body.project_id, user)
    tests = test_detect.detect(root, svc.settings.cache_dir / "lang")
    t = next((x for x in tests if x.id == body.id), None)
    if t is None:
        raise AppError(f"Uji '{body.id}' tidak terdeteksi. Pilihan: {', '.join(x.id for x in tests) or '-'}",
                       code="test_not_found", status_code=404)
    flt = (body.filter or "").strip() or None
    if flt and (flt.startswith("-") or any(c in flt for c in "\x00\n\r")):
        raise AppError("Penyaring nama tes tidak boleh diawali '-' atau berisi baris baru", code="bad_filter")
    try:
        argv = test_detect.with_filter(t, flt)
    except ValueError as e:
        raise AppError(str(e), code="bad_filter") from e
    job = await svc.execution.submit_command(user=user, project_id=body.project_id, project_dir=root, argv=argv,
                                             action="test", label=t.id, env=t.env)
    svc.db.audit("test_run", user=user, target=body.project_id, detail={"id": t.id, "process_id": job.id})
    return job.public(include_output=False)


@router.get("/results/{process_id}", summary="Hasil uji per kasus dari satu job uji")
def results(process_id: str, user: dict = Depends(require("read")), svc: Services = Depends(services)):
    job = svc.execution.get(process_id)
    j = job.public() if hasattr(job, "public") else job
    if j.get("user_id") != user["id"] and "admin" not in user["perms"]:
        raise Forbidden("Bukan proses milikmu")
    if j.get("action") != "test":
        raise AppError("Job ini bukan job uji", code="not_a_test_job")
    fw = framework_of(j.get("language") or "")
    cases = test_results.parse(fw, j.get("stdout") or "", j.get("stderr") or "")
    return {"process_id": process_id, "framework": fw, "status": j.get("status"), "exit_code": j.get("exit_code"),
            "duration": j.get("duration"), "started_at": j.get("start_time"),
            "summary": test_results.summarize(cases, j.get("exit_code"), j.get("status") or ""), "cases": cases}


@router.get("/history", summary="Riwayat job uji proyek (terbaru dulu)")
def history(project_id: str, limit: int = Query(20, ge=1, le=100), user: dict = Depends(require("read")),
            svc: Services = Depends(services)):
    project_dir(svc, project_id, user)
    rows = [r for r in svc.execution.list(user, project_id=project_id, limit=200) if r.get("action") == "test"]
    return {"runs": [{"process_id": r.get("process_id"), "framework": framework_of(r.get("language") or ""),
                      "status": r.get("status"), "exit_code": r.get("exit_code"), "duration": r.get("duration"),
                      "started_at": r.get("start_time")} for r in rows[:limit]]}
