"""Persetujuan proposal AI per bagian (hunk)."""
from backend.services.ai_edits import Edit
from backend.services.hunks import apply_hunks, hunks

OLD = "".join(f"baris {i}\n" for i in range(1, 31))


def test_hunks_split_and_apply_subset():
    new = OLD.replace("baris 2\n", "BARIS DUA\n").replace("baris 15\n", "").replace("baris 28\n", "baris 28\nsisip\n")
    hs = hunks(OLD, new)
    assert len(hs) == 3, [h["text"] for h in hs]
    assert hs[0]["additions"] == 1 and hs[0]["deletions"] == 1 and "+BARIS DUA" in hs[0]["text"]
    assert hs[1]["deletions"] == 1 and hs[2]["additions"] == 1
    assert apply_hunks(OLD, new, {0, 1, 2}) == new
    assert apply_hunks(OLD, new, set()) == OLD
    only_mid = apply_hunks(OLD, new, {1})
    assert "baris 2\n" in only_mid and "baris 15\n" not in only_mid and "sisip" not in only_mid
    # perubahan berdekatan (jarak ≤ 2 baris) digabung jadi satu hunk
    near = OLD.replace("baris 5\n", "x\n").replace("baris 7\n", "y\n")
    assert len(hunks(OLD, near)) == 1


def test_decide_partial_hunks_via_api(client, auth, project):
    from backend.main import app

    svc = app.state.services
    root = svc.projects.project_dir(project)
    client.put("/api/v1/files/write", json={"project_id": project, "path": "data.txt", "content": OLD}, headers=auth)
    user = {"id": 1, "perms": ["read", "write", "delete", "execute", "admin"], "username": "admin"}  # admin utama
    new = OLD.replace("baris 2\n", "BARIS DUA\n").replace("baris 20\n", "BARIS DUAPULUH\n")
    row = svc.ai.propose_edit(user, project, root, Edit("data.txt", "full", content=new), reason="uji")
    pid = row["id"]
    hs = client.get(f"/api/v1/ai/proposals/{pid}/hunks", params={"project_id": project}, headers=auth).json()["hunks"]
    assert len(hs) == 2
    r = client.post(f"/api/v1/ai/proposals/{pid}/decide", json={"project_id": project, "approve": True, "hunks": []},
                    headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "no_hunks"
    r = client.post(f"/api/v1/ai/proposals/{pid}/decide", json={"project_id": project, "approve": True, "hunks": [1]},
                    headers=auth)
    assert r.status_code == 200, r.text
    p = r.json()["proposal"]
    assert p["status"] == "approved" and "sebagian: 1/2" in p["reason"] and p["additions"] == 1
    text = client.get("/api/v1/files/read", params={"project_id": project, "path": "data.txt"}, headers=auth).json()["content"]
    assert "BARIS DUAPULUH" in text and "BARIS DUA\n" not in text and "baris 2\n" in text
    # batalkan tetap mengembalikan isi asli
    r = client.post(f"/api/v1/ai/proposals/{pid}/revert", json={"project_id": project}, headers=auth)
    assert r.status_code == 200, r.text
    text = client.get("/api/v1/files/read", params={"project_id": project, "path": "data.txt"}, headers=auth).json()["content"]
    assert text == OLD
