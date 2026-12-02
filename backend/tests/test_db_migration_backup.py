"""Cadangan otomatis DB metadata sebelum migrasi skema."""
import sqlite3

from backend.database.db import SCHEMA_VERSION, Database


def test_backup_created_only_when_migrating(tmp_path):
    p = tmp_path / "meta" / "coding_server.db"
    db = Database(p)
    db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES('penanda', 'data-lama')")
    # buka ulang tanpa perubahan skema: tidak ada cadangan
    Database(p)
    assert not list(p.parent.glob("*.pre-migrate-*.db"))
    # simulasikan DB versi lama -> cadangan dibuat, berisi data lama
    with sqlite3.connect(p) as c:
        c.execute("UPDATE meta SET value='1' WHERE key='schema_version'")
    Database(p)
    backups = list(p.parent.glob("coding_server.pre-migrate-v1-*.db"))
    assert len(backups) == 1
    with sqlite3.connect(backups[0]) as c:
        assert c.execute("SELECT value FROM meta WHERE key='penanda'").fetchone()[0] == "data-lama"
    with sqlite3.connect(p) as c:
        assert c.execute("SELECT value FROM meta WHERE key='schema_version'").fetchone()[0] == str(SCHEMA_VERSION)
    assert (backups[0].stat().st_mode & 0o777) == 0o600
