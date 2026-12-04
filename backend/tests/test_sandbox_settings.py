"""Pengaturan sandbox & eksekusi dari aplikasi: hanya admin utama, tervalidasi, langsung berlaku, bertahan."""
import json


def _login(client, username, password):
    r = client.post("/api/v1/auth/login", json={"username": username, "password": password})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['access_token']}"}


def test_sandbox_settings_root_only(client, auth):
    for name, role in (("sbx-admin", "admin"), ("sbx-dev", "developer")):
        r = client.post("/api/v1/auth/users", json={"username": name, "password": "Sandi-uji-123", "role": role},
                        headers=auth)
        assert r.status_code in (200, 201), r.text
        h = _login(client, name, "Sandi-uji-123")
        assert client.get("/api/v1/system/sandbox", headers=h).status_code == 403
        assert client.put("/api/v1/system/sandbox", json={"run_timeout": 600}, headers=h).status_code == 403
        assert client.post("/api/v1/system/sandbox/reset", headers=h).status_code == 403


def test_sandbox_settings_update_apply_persist_reset(client, auth):
    from backend.config import build_settings
    from backend.main import app

    st = app.state.services.settings
    r = client.get("/api/v1/system/sandbox", headers=auth)
    assert r.status_code == 200, r.text
    data = r.json()
    assert set(data["settings"]) >= {"run_timeout", "memory_limit_mb", "sandbox_network", "install_network"}
    assert "sandbox_mode" in data["status"] and "sandbox" not in data["settings"]  # mematikan sandbox tidak bisa
    old_timeout = st.run_timeout
    try:
        r = client.put("/api/v1/system/sandbox", json={"run_timeout": 600, "sandbox_network": True}, headers=auth)
        assert r.status_code == 200, r.text
        s = r.json()["settings"]
        assert s["run_timeout"]["value"] == 600 and s["run_timeout"]["changed"]
        assert s["sandbox_network"]["value"] is True
        assert st.run_timeout == 600 and st.sandbox_network is True  # berlaku langsung, tanpa restart

        saved = json.loads((st.metadata_dir / "runtime_settings.json").read_text())
        assert saved["run_timeout"] == 600
        fresh = build_settings()  # restart server: nilai dari aplikasi tetap dipakai
        assert fresh.run_timeout == 600 and fresh.sandbox_network is True

        for bad in ({"run_timeout": 1}, {"run_timeout": 99999}, {"memory_limit_mb": 10}, {"sandbox_network": "ya"},
                    {"sandbox": "none"}):
            r = client.put("/api/v1/system/sandbox", json=bad, headers=auth)
            assert r.status_code == 422, (bad, r.text)
        assert st.sandbox != "none"
        assert st.run_timeout == 600  # nilai tidak berubah karena input buruk
    finally:
        r = client.post("/api/v1/system/sandbox/reset", headers=auth)
    assert r.status_code == 200
    assert st.run_timeout == old_timeout and st.sandbox_network is False
    assert not (st.metadata_dir / "runtime_settings.json").exists()
