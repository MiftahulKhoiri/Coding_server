"""Database metadata (SQLite) untuk user, proyek, eksekusi, audit, riwayat file, dsb."""
from __future__ import annotations

import json
import os
import sqlite3
import threading
import time
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator

SCHEMA_VERSION = 4

# Kolom tambahan (migrasi ringan, idempoten): tabel -> [(kolom, definisi)]
MIGRATIONS: dict[str, list[tuple[str, str]]] = {
    "agent_tasks": [
        # Mode task agent: 'kode' (menulis/mengubah kode seperti biasa) atau 'analisis' (baca saja: riset
        # proyek lalu hasilkan laporan terstruktur, tanpa mengubah file). DB lama default ke 'kode'.
        ("mode", "TEXT NOT NULL DEFAULT 'kode'"),
    ],
    "users": [
        ("display_name", "TEXT NOT NULL DEFAULT ''"),  # nama tampilan profil
        ("email", "TEXT NOT NULL DEFAULT ''"),
        ("bio", "TEXT NOT NULL DEFAULT ''"),
        # 1 = akun admin utama (root): tidak bisa dihapus/dinonaktifkan/diubah perannya, dan
        # sandinya hanya bisa diatur dari server (CS_ADMIN_PASSWORD) → akun pemulihan bila lupa sandi.
        ("is_root", "INTEGER NOT NULL DEFAULT 0"),
        ("updated_at", "REAL NOT NULL DEFAULT 0"),
        ("last_login_at", "REAL"),
        ("avatar_version", "REAL"),  # waktu foto profil diunggah (NULL = tanpa foto); dipakai klien untuk cache
        ("email_verified", "INTEGER NOT NULL DEFAULT 0"),
        ("cover", "TEXT NOT NULL DEFAULT ''"),  # latar profil di belakang foto: id gradasi (lihat COVERS) atau #RRGGBB  # 1 = email berasal dari akun GitHub/Google tertaut
        # Naik setiap sandi diganti/direset: token (access & refresh) versi lama ditolak → semua sesi lama keluar.
        ("token_version", "INTEGER NOT NULL DEFAULT 0"),
    ],
    "ai_proposals": [
        ("conversation_id", "INTEGER"), ("message_id", "INTEGER"),
        ("base_sha256", "TEXT"), ("new_sha256", "TEXT"), ("old_content", "TEXT"),
        ("existed", "INTEGER NOT NULL DEFAULT 1"), ("diff", "TEXT NOT NULL DEFAULT ''"),
        ("additions", "INTEGER NOT NULL DEFAULT 0"), ("deletions", "INTEGER NOT NULL DEFAULT 0"),
        ("error", "TEXT NOT NULL DEFAULT ''"),
        ("risk", "TEXT NOT NULL DEFAULT 'MEDIUM'"), ("risk_reasons", "TEXT NOT NULL DEFAULT ''"),
        ("task_id", "TEXT"),
    ],
    "model_bench_runs": [
        ("log", "TEXT NOT NULL DEFAULT '[]'"),  # log proses Uji Model (tahap, token, hasil sandbox)
        ("mode", "TEXT NOT NULL DEFAULT 'cepat'"),  # cepat (profil saat ini) | kalibrasi (3 varian)
        ("variants", "TEXT NOT NULL DEFAULT '[]'"),  # hasil per varian pengaturan
        ("cases", "TEXT NOT NULL DEFAULT '[]'"),  # id kasus uji yang dipilih ([] = semua)
        ("profile", "TEXT"),  # keputusan kalibrasi: disimpan otomatis / draf perlu penyesuaian
    ],
}

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'developer',
    extra_perms TEXT NOT NULL DEFAULT '[]',
    is_active INTEGER NOT NULL DEFAULT 1,
    created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS revoked_tokens (jti TEXT PRIMARY KEY, exp INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS projects (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    language TEXT NOT NULL DEFAULT '',
    owner_id INTEGER NOT NULL,
    created_at REAL NOT NULL,
    updated_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS favorites (
    user_id INTEGER NOT NULL, project_id TEXT NOT NULL, path TEXT NOT NULL, created_at REAL NOT NULL,
    PRIMARY KEY (user_id, project_id, path)
);
CREATE TABLE IF NOT EXISTS recent_files (
    user_id INTEGER NOT NULL, project_id TEXT NOT NULL, path TEXT NOT NULL, opened_at REAL NOT NULL,
    PRIMARY KEY (user_id, project_id, path)
);
CREATE TABLE IF NOT EXISTS executions (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL,
    user_id INTEGER NOT NULL,
    action TEXT NOT NULL,
    language TEXT NOT NULL,
    file TEXT NOT NULL DEFAULT '',
    command TEXT NOT NULL DEFAULT '[]',
    status TEXT NOT NULL,
    exit_code INTEGER,
    stdout TEXT NOT NULL DEFAULT '',
    stderr TEXT NOT NULL DEFAULT '',
    truncated INTEGER NOT NULL DEFAULT 0,
    error TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL,
    start_time REAL,
    end_time REAL,
    duration REAL
);
CREATE INDEX IF NOT EXISTS ix_exec_project ON executions(project_id, created_at);
CREATE TABLE IF NOT EXISTS audit_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts REAL NOT NULL, user_id INTEGER, username TEXT, action TEXT NOT NULL,
    target TEXT NOT NULL DEFAULT '', detail TEXT NOT NULL DEFAULT '', ip TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS file_history (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    project_id TEXT NOT NULL, path TEXT NOT NULL, action TEXT NOT NULL,
    snapshot TEXT, sha256 TEXT, size INTEGER,
    actor_id INTEGER, actor_type TEXT NOT NULL DEFAULT 'user', note TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_hist_path ON file_history(project_id, path, created_at);
CREATE TABLE IF NOT EXISTS http_requests (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL, collection TEXT NOT NULL DEFAULT 'default', name TEXT NOT NULL,
    method TEXT NOT NULL, url TEXT NOT NULL, headers TEXT NOT NULL DEFAULT '{}',
    params TEXT NOT NULL DEFAULT '{}', body TEXT, body_type TEXT NOT NULL DEFAULT 'none',
    created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS git_credentials (
    user_id INTEGER NOT NULL, host TEXT NOT NULL, username TEXT NOT NULL, secret TEXT NOT NULL,
    created_at REAL NOT NULL, PRIMARY KEY (user_id, host)
);
CREATE TABLE IF NOT EXISTS ai_connections (
    id TEXT PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, location TEXT NOT NULL,
    base_url TEXT NOT NULL, api_key TEXT NOT NULL DEFAULT '', created_at REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS ai_conversations (
    id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, title TEXT NOT NULL DEFAULT 'Percakapan baru',
    connection_id TEXT, model TEXT, created_at REAL NOT NULL, updated_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_aiconv_user ON ai_conversations(user_id, updated_at);
CREATE TABLE IF NOT EXISTS ai_messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT, conversation_id INTEGER NOT NULL, role TEXT NOT NULL,
    content TEXT NOT NULL, reasoning TEXT NOT NULL DEFAULT '', model TEXT NOT NULL DEFAULT '', created_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_aimsg_conv ON ai_messages(conversation_id, id);
CREATE TABLE IF NOT EXISTS agent_tasks (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL, project_id TEXT NOT NULL,
    title TEXT NOT NULL, description TEXT NOT NULL,
    mode TEXT NOT NULL DEFAULT 'kode',
    status TEXT NOT NULL DEFAULT 'PENDING', stage TEXT NOT NULL DEFAULT 'PENDING',
    progress REAL NOT NULL DEFAULT 0, current_op TEXT NOT NULL DEFAULT '',
    connection_id TEXT, model TEXT,
    plan TEXT NOT NULL DEFAULT '[]', report TEXT, error TEXT NOT NULL DEFAULT '',
    auto_apply INTEGER NOT NULL DEFAULT 0, max_steps INTEGER NOT NULL DEFAULT 30,
    steps_used INTEGER NOT NULL DEFAULT 0, checkpoint TEXT,
    created_at REAL NOT NULL, started_at REAL, updated_at REAL NOT NULL, finished_at REAL,
    last_activity REAL
);
CREATE INDEX IF NOT EXISTS ix_agent_user ON agent_tasks(user_id, updated_at);
CREATE INDEX IF NOT EXISTS ix_agent_project ON agent_tasks(project_id, updated_at);
CREATE TABLE IF NOT EXISTS agent_events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    task_id TEXT NOT NULL, ts REAL NOT NULL, kind TEXT NOT NULL, data TEXT NOT NULL DEFAULT '{}'
);
CREATE INDEX IF NOT EXISTS ix_agent_events ON agent_events(task_id, id);
CREATE TABLE IF NOT EXISTS model_bench_runs (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL, connection_id TEXT NOT NULL, model TEXT NOT NULL,
    connection_name TEXT NOT NULL DEFAULT '', location TEXT NOT NULL DEFAULT 'local',
    status TEXT NOT NULL DEFAULT 'PENDING', current TEXT NOT NULL DEFAULT '',
    results TEXT NOT NULL DEFAULT '[]', summary TEXT, error TEXT NOT NULL DEFAULT '',
    created_at REAL NOT NULL, started_at REAL, finished_at REAL
);
CREATE INDEX IF NOT EXISTS ix_bench_model ON model_bench_runs(connection_id, model, created_at);
CREATE TABLE IF NOT EXISTS user_identities (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL, provider TEXT NOT NULL, provider_user_id TEXT NOT NULL,
    login TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '', emails TEXT NOT NULL DEFAULT '[]',
    avatar_url TEXT NOT NULL DEFAULT '', git_token INTEGER NOT NULL DEFAULT 0, linked_at REAL NOT NULL,
    UNIQUE(provider, provider_user_id), UNIQUE(user_id, provider)
);
CREATE TABLE IF NOT EXISTS ai_proposals (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    project_id TEXT NOT NULL, user_id INTEGER NOT NULL, path TEXT NOT NULL, action TEXT NOT NULL,
    content TEXT, reason TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'pending',
    created_at REAL NOT NULL, decided_at REAL
);
"""


class Database:
    def __init__(self, path: Path):
        self.path = path
        path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._local = threading.local()
        existed = path.is_file() and path.stat().st_size > 0
        with self._lock:
            if existed and self._pending_migration():
                self._backup_before_migrate()
            self._conn().executescript(SCHEMA)
            self._migrate()
        with self.tx() as c:
            c.execute("INSERT OR REPLACE INTO meta(key, value) VALUES('schema_version', ?)", (str(SCHEMA_VERSION),))

    def _pending_migration(self) -> bool:
        """True bila DB lama akan diubah (versi skema lebih lama atau ada kolom yang akan ditambahkan)."""
        conn = self._conn()
        try:
            row = conn.execute("SELECT value FROM meta WHERE key='schema_version'").fetchone()
            if row is None or int(row[0]) < SCHEMA_VERSION:
                return True
        except (sqlite3.Error, ValueError):
            return True
        for table, cols in MIGRATIONS.items():
            have = {r[1] for r in conn.execute(f"PRAGMA table_info({table})")}
            if have and any(name not in have for name, _ in cols):
                return True
        return False

    def backup_copy(self, tag: str, keep: int = 3) -> Path | None:
        """Salinan utuh DB bertanda `tag` (0600) sebelum perubahan data massal; simpan `keep` terbaru."""
        return self._backup_before_migrate(keep, tag=tag)

    def _backup_before_migrate(self, keep: int = 3, tag: str | None = None) -> Path | None:
        """Salinan utuh DB (API backup SQLite, aman walau WAL) sebelum migrasi; simpan `keep` terbaru."""
        if tag is None:
            try:
                row = self._conn().execute("SELECT value FROM meta WHERE key='schema_version'").fetchone()
                old = row[0] if row else "0"
            except sqlite3.Error:
                old = "0"
            tag = f"pre-migrate-v{old}"
        dst_path = self.path.with_name(f"{self.path.stem}.{tag}-{time.strftime('%Y%m%d-%H%M%S')}.db")
        try:
            dst = sqlite3.connect(dst_path)
            with dst:
                self._conn().backup(dst)
            dst.close()
            os.chmod(dst_path, 0o600)
        except (sqlite3.Error, OSError) as e:  # cadangan gagal tidak boleh menghentikan server
            import logging
            logging.getLogger("coding_server.db").warning("Cadangan sebelum migrasi gagal: %s", e)
            return None
        prefix = "pre-migrate-v" if tag.startswith("pre-migrate-v") else tag + "-"
        olds = sorted(self.path.parent.glob(f"{self.path.stem}.{prefix}*.db"), key=lambda p: p.stat().st_mtime)
        for p in olds[:-keep]:
            p.unlink(missing_ok=True)
        return dst_path

    def _migrate(self) -> None:
        conn = self._conn()
        for table, cols in MIGRATIONS.items():
            have = {r[1] for r in conn.execute(f"PRAGMA table_info({table})")}
            for name, decl in cols:
                if name not in have:
                    conn.execute(f"ALTER TABLE {table} ADD COLUMN {name} {decl}")
        # Indeks untuk kolom hasil migrasi (tidak bisa di SCHEMA karena DB lama belum punya kolomnya).
        conn.execute("CREATE INDEX IF NOT EXISTS ix_aiprop_task ON ai_proposals(task_id)")

    def _conn(self) -> sqlite3.Connection:
        conn = getattr(self._local, "conn", None)
        if conn is None:
            conn = sqlite3.connect(self.path, timeout=15, isolation_level=None, check_same_thread=False)
            conn.row_factory = sqlite3.Row
            conn.execute("PRAGMA journal_mode=WAL")
            conn.execute("PRAGMA foreign_keys=ON")
            conn.execute("PRAGMA busy_timeout=15000")
            self._local.conn = conn
        return conn

    @contextmanager
    def tx(self) -> Iterator[sqlite3.Connection]:
        conn = self._conn()
        with self._lock:
            conn.execute("BEGIN IMMEDIATE")
            try:
                yield conn
                conn.execute("COMMIT")
            except BaseException:
                conn.execute("ROLLBACK")
                raise

    def execute(self, sql: str, params: tuple | dict = ()) -> sqlite3.Cursor:
        with self.tx() as c:
            return c.execute(sql, params)

    def one(self, sql: str, params: tuple | dict = ()) -> dict[str, Any] | None:
        row = self._conn().execute(sql, params).fetchone()
        return dict(row) if row else None

    def all(self, sql: str, params: tuple | dict = ()) -> list[dict[str, Any]]:
        return [dict(r) for r in self._conn().execute(sql, params).fetchall()]

    def audit(self, action: str, *, user: dict | None = None, target: str = "", detail: Any = "", ip: str = "") -> None:
        if not isinstance(detail, str):
            detail = json.dumps(detail, ensure_ascii=False, default=str)
        self.execute(
            "INSERT INTO audit_log(ts, user_id, username, action, target, detail, ip) VALUES(?,?,?,?,?,?,?)",
            (time.time(), user.get("id") if user else None, user.get("username") if user else None, action, target, detail[:4000], ip),
        )
        import logging

        logging.getLogger("coding_server.audit").info(
            "%s user=%s target=%s", action, user.get("username") if user else "-", target
        )
