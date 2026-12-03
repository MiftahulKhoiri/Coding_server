"""Ganti/reset sandi mencabut sesi lama (access & refresh token)."""


def _login(client, user, pw):
    r = client.post("/api/v1/auth/login", json={"username": user, "password": pw})
    assert r.status_code == 200, r.text
    return r.json()


def test_password_change_revokes_old_sessions(client, auth):
    r = client.post("/api/v1/auth/users", json={"username": "sesi-a", "password": "Sandi-lama-1", "role": "developer"},
                    headers=auth)
    assert r.status_code in (200, 201), r.text
    dev1 = _login(client, "sesi-a", "Sandi-lama-1")  # perangkat yang mengganti sandi
    dev2 = _login(client, "sesi-a", "Sandi-lama-1")  # perangkat lain
    h1 = {"Authorization": f"Bearer {dev1['access_token']}"}
    h2 = {"Authorization": f"Bearer {dev2['access_token']}"}

    r = client.post("/api/v1/auth/password", json={"old_password": "Sandi-lama-1", "new_password": "Sandi-baru-2"},
                    headers=h1)
    assert r.status_code == 200, r.text
    new = r.json()
    assert new["ok"] and new["access_token"] and new["refresh_token"]

    # Semua token lama ditolak (termasuk milik perangkat yang mengganti sandi).
    for h in (h1, h2):
        r = client.get("/api/v1/auth/me", headers=h)
        assert r.status_code == 401 and r.json()["error"]["code"] == "token_revoked", r.text
    for t in (dev1, dev2):
        assert client.post("/api/v1/auth/refresh", json={"refresh_token": t["refresh_token"]}).status_code == 401

    # Token baru dari jawaban ganti sandi tetap berlaku, begitu juga refresh-nya.
    hn = {"Authorization": f"Bearer {new['access_token']}"}
    assert client.get("/api/v1/auth/me", headers=hn).status_code == 200
    r = client.post("/api/v1/auth/refresh", json={"refresh_token": new["refresh_token"]})
    assert r.status_code == 200, r.text
    _login(client, "sesi-a", "Sandi-baru-2")


def test_admin_reset_revokes_sessions(client, auth):
    r = client.post("/api/v1/auth/users", json={"username": "sesi-b", "password": "Sandi-lama-1", "role": "developer"},
                    headers=auth)
    uid = r.json()["id"]
    old = _login(client, "sesi-b", "Sandi-lama-1")
    h = {"Authorization": f"Bearer {old['access_token']}"}
    assert client.get("/api/v1/auth/me", headers=h).status_code == 200
    # Perubahan selain sandi tidak memutus sesi.
    assert client.patch(f"/api/v1/auth/users/{uid}", json={"display_name": "Budi"}, headers=auth).status_code == 200
    assert client.get("/api/v1/auth/me", headers=h).status_code == 200
    # Reset sandi oleh admin memutus sesi.
    assert client.patch(f"/api/v1/auth/users/{uid}", json={"password": "Sandi-baru-2"}, headers=auth).status_code == 200
    assert client.get("/api/v1/auth/me", headers=h).status_code == 401
    assert client.post("/api/v1/auth/refresh", json={"refresh_token": old["refresh_token"]}).status_code == 401
