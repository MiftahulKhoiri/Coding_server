"""Konfigurasi CODING_SERVER.

Semua nilai bisa diatur lewat environment variable berawalan ``CS_`` atau lewat file
``deployment/configuration/coding_server.env`` (format KEY=VALUE). Environment menang.
"""
from __future__ import annotations

import os
import secrets
from dataclasses import dataclass, field
from functools import lru_cache
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
VERSION = "1.31.0"


def _load_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.is_file():
        return values
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, val = line.partition("=")
        values[key.strip()] = val.strip().strip('"').strip("'")
    return values


def _total_memory_mb() -> int:
    """Total RAM mesin (MB). Dibaca dari /proc/meminfo; fallback psutil; fallback 4096."""
    try:
        for line in Path("/proc/meminfo").read_text().splitlines():
            if line.startswith("MemTotal:"):
                return int(line.split()[1]) // 1024
    except OSError:
        pass
    try:
        import psutil

        return int(psutil.virtual_memory().total // 2**20)
    except Exception:
        return 4096


def auto_resources(total_mb: int | None = None, cpus: int | None = None) -> dict[str, int]:
    """Batas sumber daya bawaan yang menyesuaikan mesin (Pi 3 1 GB s/d PC/server besar).

    Dipakai untuk setiap kunci yang TIDAK diisi (atau diisi ``auto``) di konfigurasi.
    Pi 5 16 GB menghasilkan nilai yang sama dengan bawaan lama (2 job, 1024 MB, sisa 512 MB).
    """
    total = total_mb if total_mb is not None else _total_memory_mb()
    cpu = cpus if cpus is not None else (os.cpu_count() or 1)
    if total < 2048:
        jobs, terms, lsp = 1, 2, 2
    elif total < 8192:
        jobs, terms, lsp = min(2, cpu), 4, 4
    else:
        jobs, terms, lsp = min(4, max(2, cpu // 2)), 6, 6
    return {
        "max_concurrent_jobs": max(1, jobs),
        "max_queued_jobs": 10 if total < 2048 else 20,
        "memory_limit_mb": max(128, min(1024, total // 4)),
        "min_free_memory_mb": max(64, min(512, total // 8)),
        "max_terminal_sessions": terms,
        # Sesi hidup lama (terminal, language server, debugger): setengah RAM mesin. Bukan batas per program
        # (itu memory_limit_mb) melainkan pengaman agar satu sesi tidak menghabiskan RAM dan membuat server di-OOM.
        "session_memory_limit_mb": max(256, total // 2),
        "lsp_max_sessions": lsp,
    }


def build_memory_limit_mb(settings) -> int:
    """Batas RAM langkah build/kompilasi (go build, g++, rustc, javac, ...).

    Compiler butuh RAM lebih besar daripada program biasa. Di mesin kecil (mis. Pi 3 1 GB, batas program
    238 MB) "hello world" Go pun gagal dikompilasi, jadi build memakai setengah RAM mesin (maks. 1024 MB).
    Tidak pernah lebih kecil dari ``memory_limit_mb``. Mesin >= 4 GB: sama dengan bawaan lama (1024 MB).
    """
    total = int(getattr(settings, "total_memory_mb", 0) or _total_memory_mb())
    return max(int(settings.memory_limit_mb), min(1024, total // 2))


def is_low_memory(total_mb: int | None = None) -> bool:
    """Mesin RAM kecil (< 2 GB): compiler dibuat hemat RAM (kompilasi tidak paralel)."""
    return (total_mb if total_mb is not None else _total_memory_mb()) < 2048


def resource_profile_name(total_mb: int | None = None) -> str:
    total = total_mb if total_mb is not None else _total_memory_mb()
    return "kecil (<2 GB)" if total < 2048 else "sedang (2-8 GB)" if total < 8192 else "besar (>=8 GB)"


def _bool(v: str | None, default: bool) -> bool:
    if v is None or v == "":
        return default
    return v.strip().lower() in {"1", "true", "yes", "on"}


@dataclass
class Settings:
    base_dir: Path
    host: str = "0.0.0.0"
    port: int = 8800
    # Pratinjau HTML di origin terpisah (port sendiri) agar halaman pengguna tidak satu origin dengan API.
    # Bawaan port+1; 0 = matikan (pratinjau dilayani di origin API seperti dulu). Diisi saat server mulai:
    preview_port: int = 0
    preview_port_active: int = 0
    workspace_dir: Path = field(default=Path())
    projects_dir: Path = field(default=Path())
    metadata_dir: Path = field(default=Path())
    database_dir: Path = field(default=Path())
    history_dir: Path = field(default=Path())
    data_dir: Path = field(default=Path())
    cache_dir: Path = field(default=Path())
    logs_dir: Path = field(default=Path())
    backups_dir: Path = field(default=Path())

    secret_key: str = ""
    access_token_minutes: int = 720
    refresh_token_days: int = 30
    admin_username: str = "admin"
    # Sandi akun admin utama (root). Bila diisi, sandi root DISINKRONKAN ke nilai ini setiap server
    # start, jadi akun admin selalu bisa dipakai untuk pemulihan. Bila kosong: dipakai file
    # metadata/initial_admin_password.txt (dibuat saat pertama kali), lalu sandi root tidak disentuh.
    admin_password: str = ""

    # Eksekusi & sumber daya
    max_concurrent_jobs: int = 2
    max_queued_jobs: int = 20
    run_timeout: int = 60
    build_timeout: int = 300
    memory_limit_mb: int = 1024
    min_free_memory_mb: int = 512
    output_limit_bytes: int = 1_000_000
    max_file_size_bytes: int = 10_000_000
    sandbox: str = "auto"  # auto | bwrap | none
    sandbox_network: bool = False  # akses jaringan untuk program yang dijalankan
    # Akses jaringan KHUSUS langkah instal dependensi (pip/npm/go/composer) yang perintahnya disusun
    # server. Program pengguna tetap tanpa jaringan (sandbox_network) meski ini aktif.
    install_network: bool = True
    install_timeout: int = 900
    terminal_network: bool = False
    terminal_idle_timeout: int = 1800
    max_terminal_sessions: int = 6
    # Batas RAM (MB) pohon proses satu sesi terminal / language server / debugger (auto: setengah RAM mesin).
    session_memory_limit_mb: int = 2048
    lsp_max_sessions: int = 6

    # HTTP client
    http_allow_private: bool = False
    http_timeout: int = 30

    # Backup
    backup_retention: int = 7

    # AI provider (OpenAI-compatible, mis. llama-server)
    ai_base_url: str = ""
    ai_model: str = ""
    ai_api_key: str = ""
    # Jenis penyedia untuk koneksi dari konfigurasi: auto | openai | llama_router | anthropic | gemini
    ai_kind: str = "auto"

    # AI Coding Agent
    agent_max_concurrent: int = 1   # model lokal = bottleneck RAM; satu task aktif sekaligus
    agent_max_steps: int = 100
    agent_model_timeout: int = 1800  # detik per jawaban model (model besar di CPU Pi bisa lambat)
    agent_task_timeout: int = 21600  # detik per sesi berjalan (6 jam; task berjalan di latar belakang)

    # Profil model (file JSON per model, ikut repo) + sinkron otomatis ke GitHub
    model_profiles_dir: Path = field(default=Path())
    # File preset llama-server router (ukuran konteks per model), dibaca router via --models-preset.
    llama_presets_file: Path = field(default=Path())
    model_profiles_git: bool = True
    # Pustaka prompt per peran AI Agent (file .md per prompt, ikut repo; sinkron GitHub ikut model_profiles_git)
    agent_prompts_dir: Path = field(default=Path())

    total_memory_mb: int = 0  # terdeteksi saat start (info profil sumber daya)
    # Nilai pengaturan sandbox/eksekusi dari env (sebelum diubah admin dari aplikasi); lihat core/runtime_settings.
    runtime_defaults: dict = field(default_factory=dict)

    rate_limit_login_per_minute: int = 10
    rate_limit_api_per_minute: int = 600  # per token; tes menaikkannya karena polling cepat
    cors_origins: str = ""
    # Dokumentasi interaktif /docs, /redoc, /openapi.json: bawaan MATI (memetakan seluruh API tanpa login).
    api_docs: bool = False
    # Batas body permintaan yang diteruskan proxy "Buka web" ke program pengguna (MB).
    web_proxy_max_body_mb: int = 25
    # Transfer file HP <-> server: batas satu file unggahan & isi satu ZIP unduhan (MB, sebelum dikompres).
    max_upload_mb: int = 200
    max_zip_mb: int = 1024

    @property
    def sandbox_enabled(self) -> bool:
        if self.sandbox == "none":
            return False
        from backend.core.sandbox import bwrap_available

        if self.sandbox == "bwrap":
            return True
        return bwrap_available()

    def ensure_dirs(self) -> None:
        for p in (
            self.workspace_dir,
            self.projects_dir,
            self.metadata_dir,
            self.database_dir,
            self.history_dir,
            self.data_dir,
            self.cache_dir,
            self.logs_dir,
            self.backups_dir,
        ):
            p.mkdir(parents=True, exist_ok=True)


def _secret_from_file(path: Path) -> str:
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.is_file():
        return path.read_text().strip()
    key = secrets.token_urlsafe(48)
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(key)
    return key


def build_settings(env: dict[str, str] | None = None) -> Settings:
    base = Path(os.environ.get("CS_BASE_DIR", str(BASE_DIR))).resolve()
    merged = _load_env_file(base / "deployment" / "configuration" / "coding_server.env")
    merged.update({k: v for k, v in os.environ.items() if k.startswith("CS_")})
    if env:
        merged.update(env)

    def g(name: str, default: str | None = None) -> str | None:
        return merged.get("CS_" + name.upper(), default)

    ws = Path(g("workspace_dir") or base / "workspace").resolve()
    s = Settings(base_dir=base)
    s.host = g("host", s.host)
    s.port = int(g("port", str(s.port)))
    pp = (g("preview_port") or "").strip().lower()
    s.preview_port = 0 if pp in ("0", "off", "false", "no") else int(pp) if pp else s.port + 1
    s.workspace_dir = ws
    s.projects_dir = ws / "projects"
    s.metadata_dir = ws / "metadata"
    s.database_dir = ws / "database"
    s.history_dir = ws / "history"
    s.data_dir = ws / "data"
    s.cache_dir = ws / "cache"
    s.logs_dir = Path(g("logs_dir") or base / "logs").resolve()
    s.backups_dir = Path(g("backups_dir") or base / "backups").resolve()
    s.model_profiles_dir = Path(g("model_profiles_dir") or base / "model_profiles").resolve()
    s.agent_prompts_dir = Path(g("agent_prompts_dir") or base / "agent_prompts").resolve()
    s.llama_presets_file = Path(g("llama_presets_file") or Path.home() / "models" / "coding_server_presets.ini").expanduser()

    auto = auto_resources()
    for name, val in auto.items():
        setattr(s, name, val)
    s.total_memory_mb = _total_memory_mb()
    for name in (
        "access_token_minutes", "refresh_token_days", "max_concurrent_jobs", "max_queued_jobs",
        "run_timeout", "build_timeout", "memory_limit_mb", "min_free_memory_mb",
        "output_limit_bytes", "max_file_size_bytes", "terminal_idle_timeout",
        "max_terminal_sessions", "http_timeout", "backup_retention", "rate_limit_login_per_minute",
        "rate_limit_api_per_minute",
        "agent_max_concurrent", "agent_max_steps", "agent_model_timeout", "agent_task_timeout",
        "install_timeout", "session_memory_limit_mb", "lsp_max_sessions", "web_proxy_max_body_mb",
        "max_upload_mb", "max_zip_mb",
    ):
        val = g(name)
        if val and val.strip().lower() != "auto":
            setattr(s, name, int(val))
    for name in ("sandbox_network", "install_network", "terminal_network", "http_allow_private", "model_profiles_git",
                 "api_docs"):
        setattr(s, name, _bool(g(name), getattr(s, name)))
    for name in ("sandbox", "admin_username", "admin_password", "ai_base_url", "ai_model", "ai_api_key", "ai_kind", "cors_origins"):
        val = g(name)
        if val is not None:
            setattr(s, name, val)

    s.ensure_dirs()
    s.secret_key = g("secret_key") or _secret_from_file(s.metadata_dir / "secret.key")
    from backend.core.runtime_settings import apply_on_start

    apply_on_start(s)  # pengaturan sandbox & eksekusi yang diubah admin utama dari aplikasi
    from backend.core.sandbox import protect_paths

    protect_paths(s)  # folder server/rahasia tidak pernah ter-mount ke sandbox
    return s


@lru_cache
def get_settings() -> Settings:
    return build_settings()
