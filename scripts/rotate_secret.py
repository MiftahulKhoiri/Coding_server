#!/usr/bin/env python3
"""Ganti kunci rahasia server (workspace/metadata/secret.key) — HENTIKAN server dulu.

Kunci ini menandatangani token login (JWT) dan mengenkripsi rahasia tersimpan (API key AI, token Git,
token kontrol llama-server, secret OAuth). Rotasi:
  1. cadangkan DB (0600, di folder metadata),
  2. buat kunci baru acak,
  3. enkripsi ulang semua rahasia tersimpan dari kunci lama ke kunci baru,
  4. simpan kunci lama sebagai cadangan 0600 (metadata/secret.key.old-<waktu>) lalu tulis kunci baru.
Setelah server dijalankan lagi, SEMUA sesi login lama tidak berlaku (pengguna login ulang).

  rotate_secret.py            jalankan rotasi
  rotate_secret.py --dry-run  hanya hitung rahasia yang akan dienkripsi ulang
"""
import argparse
import json
import os
import secrets
import socket
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from backend.config import build_settings  # noqa: E402
from backend.database.db import Database  # noqa: E402
from backend.services.secret_store import SecretStore  # noqa: E402


def _server_running(port: int) -> bool:
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=1):
            return True
    except OSError:
        return False


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()
    s = build_settings()
    key_file = s.metadata_dir / "secret.key"
    if not key_file.is_file() or key_file.read_text().strip() != s.secret_key:
        print("Kunci diatur lewat CS_SECRET_KEY (environment/env file), bukan secret.key: ganti nilainya di sana.")
        return 2
    if not args.dry_run and _server_running(s.port):
        print(f"Server masih berjalan di port {s.port}. Hentikan dulu (systemctl --user stop coding-server).")
        return 3
    return rotate(s, dry_run=args.dry_run)


def rotate(s, dry_run: bool = False) -> int:
    key_file = s.metadata_dir / "secret.key"
    old = SecretStore(s.secret_key)
    new_key = secrets.token_urlsafe(48)
    new = SecretStore(new_key)
    db = Database(s.metadata_dir / "coding_server.db")

    def again(token: str) -> str | None:
        if not token:
            return token
        plain = old.decrypt(token)
        return None if plain is None else new.encrypt(plain)

    updates: list[tuple[str, tuple]] = []
    skipped = 0
    for r in db.all("SELECT id, api_key FROM ai_connections WHERE api_key != ''"):
        v = again(r["api_key"])
        if v is None:
            skipped += 1
        else:
            updates.append(("UPDATE ai_connections SET api_key=? WHERE id=?", (v, r["id"])))
    for r in db.all("SELECT rowid AS rid, secret FROM git_credentials"):
        v = again(r["secret"])
        if v is None:
            skipped += 1
        else:
            updates.append(("UPDATE git_credentials SET secret=? WHERE rowid=?", (v, r["rid"])))
    for r in db.all("SELECT key, value FROM meta WHERE key LIKE 'llama_control:%'"):
        try:
            data = json.loads(r["value"])
        except ValueError:
            continue
        if data.get("token"):
            v = again(data["token"])
            if v is None:
                skipped += 1
                continue
            data["token"] = v
            updates.append(("UPDATE meta SET value=? WHERE key=?", (json.dumps(data), r["key"])))
    for r in db.all("SELECT key, value FROM meta WHERE key='oauth_google_client_secret' AND value != ''"):
        v = again(r["value"])
        if v is None:
            skipped += 1
        else:
            updates.append(("UPDATE meta SET value=? WHERE key=?", (v, r["key"])))

    print(f"Rahasia tersimpan yang dienkripsi ulang: {len(updates)}; tidak bisa dibuka kunci lama (dibiarkan): {skipped}")
    if dry_run:
        return 0
    backup = db.backup_copy("pre-rotate-secret")
    if backup is None:
        print("Cadangan DB gagal — rotasi dibatalkan.")
        return 4
    stamp = time.strftime("%Y%m%d-%H%M%S")
    old_copy = key_file.with_name(f"secret.key.old-{stamp}")
    fd = os.open(old_copy, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(s.secret_key)
    tmp = key_file.with_name(f".secret.key.{stamp}.tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(new_key)
        f.flush()
        os.fsync(f.fileno())
    try:
        with db.tx() as c:  # rahasia dienkripsi ulang & kunci diganti bersamaan (gagal = tidak ada yang berubah)
            for sql, params in updates:
                c.execute(sql, params)
    except BaseException:
        tmp.unlink(missing_ok=True)
        raise
    os.replace(tmp, key_file)
    print(f"Kunci baru ditulis. Cadangan DB: {backup.name}; kunci lama: {old_copy.name} (0600).")
    print("Jalankan server lagi; semua pengguna perlu login ulang.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
