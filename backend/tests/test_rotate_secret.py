"""Rotasi kunci rahasia: rahasia tersimpan tetap terbaca dengan kunci baru, token lama tidak berlaku."""
import importlib.util
import json
from pathlib import Path

from backend.config import build_settings
from backend.core.sandbox import protect_paths
from backend.database.db import Database
from backend.services.secret_store import SecretStore

ROOT = Path(__file__).resolve().parents[2]


def _load():
    spec = importlib.util.spec_from_file_location("rotate_secret", ROOT / "scripts" / "rotate_secret.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_rotate_reencrypts_secrets(tmp_path, client):
    s = build_settings({"CS_WORKSPACE_DIR": str(tmp_path / "ws"), "CS_LOGS_DIR": str(tmp_path / "logs"),
                        "CS_BACKUPS_DIR": str(tmp_path / "bk")})
    try:
        old_key = s.secret_key
        db = Database(s.metadata_dir / "coding_server.db")
        old = SecretStore(old_key)
        db.execute("INSERT INTO ai_connections(id, name, kind, base_url, api_key, location, created_at) "
                   "VALUES('c1','x','openai','http://x', ?, 'online', 0)", (old.encrypt("kunci-api"),))
        db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES('llama_control:c1', ?)",
                   (json.dumps({"url": "http://x", "token": old.encrypt("tok")}),))
        assert _load().rotate(s) == 0
        new_key = (s.metadata_dir / "secret.key").read_text().strip()
        assert new_key and new_key != old_key
        assert ((s.metadata_dir / "secret.key").stat().st_mode & 0o777) == 0o600
        new = SecretStore(new_key)
        assert new.decrypt(db.one("SELECT api_key FROM ai_connections WHERE id='c1'")["api_key"]) == "kunci-api"
        meta = json.loads(db.one("SELECT value FROM meta WHERE key='llama_control:c1'")["value"])
        assert new.decrypt(meta["token"]) == "tok"
        olds = list(s.metadata_dir.glob("secret.key.old-*"))
        assert len(olds) == 1 and (olds[0].stat().st_mode & 0o777) == 0o600
        assert list(s.metadata_dir.glob("*.pre-rotate-secret-*.db"))
    finally:
        protect_paths(client.app.state.services.settings)
