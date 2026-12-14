#!/usr/bin/env bash
# Instalasi CODING_SERVER di mesin Linux apa saja (Raspberry Pi 3/4/5, PC, VPS; ARM64/x86_64).
# Batas sumber daya menyesuaikan RAM & CPU otomatis. Tanpa opsi: tanya interaktif.
#
# Opsi (semua opsional; untuk instalasi tanpa tanya):
#   --permanent            server jalan sendiri setiap boot (systemd / systemd --user / cron)
#   --manual               server hanya jalan bila dijalankan ./scripts/start.sh
#   --ai local|online|skip AI offline (llama-server lokal/LAN) atau online, atau atur nanti dari aplikasi
#   --ai-url URL           URL server AI (lokal: http://127.0.0.1:8080, online: sesuai penyedia)
#   --ai-provider NAMA     online: openai|openrouter|groq|deepseek|anthropic|gemini|custom
#   --ai-key KEY           API key (online)
#   --ai-model MODEL       nama model bawaan (opsional)
#   --runtimes LIST        bahasa yang dipasang sekarang, mis. "javascript,go" atau "none"
#                          (bisa juga nanti dari aplikasi: Monitor > Bahasa pemrograman)
#   --no-editor-tools      lewati pemasangan alat editor (LSP & formatter)
#   --install-deps         pasang paket sistem yang kurang (git, bubblewrap, curl, python3-venv) via sudo
#   --no-start             jangan jalankan server setelah instalasi
#   -y, --yes              pakai pilihan bawaan untuk semua pertanyaan (permanen, AI nanti, tanpa runtime)
set -uo pipefail
source "$(dirname "$0")/common.sh"
cd "$BASE" || exit 1

MODE="" AI="" AI_URL="" AI_PROVIDER="" AI_KEY="" AI_MODEL="" RUNTIMES="" EDITOR_TOOLS=1 INSTALL_DEPS="" START=1 YES=0
while [ $# -gt 0 ]; do
  case "$1" in
    --permanent) MODE=permanent ;;
    --manual) MODE=manual ;;
    --ai) AI="${2:-}"; shift ;;
    --ai-url) AI_URL="${2:-}"; shift ;;
    --ai-provider) AI_PROVIDER="${2:-}"; shift ;;
    --ai-key) AI_KEY="${2:-}"; shift ;;
    --ai-model) AI_MODEL="${2:-}"; shift ;;
    --runtimes) RUNTIMES="${2:-}"; shift ;;
    --no-editor-tools) EDITOR_TOOLS=0 ;;
    --install-deps) INSTALL_DEPS=1 ;;
    --no-start) START=0 ;;
    -y|--yes) YES=1 ;;
    -h|--help) sed -n '2,/^[^#]/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) c_err "Opsi tidak dikenal: $1 (lihat --help)"; exit 2 ;;
  esac
  shift
done
INTERACTIVE=0
[ "$YES" = 0 ] && [ -t 0 ] && INTERACTIVE=1

ask() {  # ask "pertanyaan" "bawaan" -> echo jawaban
  local q="$1" def="$2" a=""
  if [ "$INTERACTIVE" = 1 ]; then read -r -p "$q " a </dev/tty || a=""; fi
  echo "${a:-$def}"
}
yesno() {  # yesno "pertanyaan" y|n
  local a; a=$(ask "$1 [$([ "$2" = y ] && echo Y/n || echo y/N)]" "$2")
  case "$a" in [yY]*) return 0 ;; *) return 1 ;; esac
}
ask_secret() {
  local q="$1" a=""
  if [ "$INTERACTIVE" = 1 ]; then read -r -s -p "$q " a </dev/tty || a=""; echo >&2; fi
  echo "$a"
}

echo "=== Instalasi CODING_SERVER ==="
[ "$(id -u)" -eq 0 ] && { c_err "Jangan jalankan install.sh sebagai root (pakai user biasa)."; exit 1; }

# 1. OS, arsitektur & perangkat keras
[ "$(uname -s)" = "Linux" ] && c_ok "OS: $(. /etc/os-release 2>/dev/null && echo "${PRETTY_NAME:-Linux}")" || { c_err "Butuh Linux"; exit 1; }
ARCH=$(uname -m)
case "$ARCH" in
  aarch64|arm64|x86_64|amd64) c_ok "Arsitektur: $ARCH" ;;
  armv7l|armv6l) c_warn "Arsitektur 32-bit ($ARCH): sebagian runtime (.NET, PHP statis) tidak tersedia" ;;
  *) c_warn "Arsitektur $ARCH belum diuji" ;;
esac
[ -r /proc/device-tree/model ] && c_info "Board: $(tr -d '\0' < /proc/device-tree/model)"
MEM_MB=$(awk '/^MemTotal:/{print int($2/1024)}' /proc/meminfo)
c_info "RAM ${MEM_MB} MB · CPU $(nproc) core · disk bebas $(df -h "$BASE" | awk 'NR==2{print $4}')"

# 2. Python
command -v python3 >/dev/null || { c_err "python3 tidak ada: sudo apt install python3 python3-venv"; exit 1; }
PYV=$(python3 -c 'import sys;print("%d.%d"%sys.version_info[:2])')
python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3,10) else 1)' && c_ok "Python $PYV" || { c_err "Butuh Python >= 3.10"; exit 1; }
PROFILE=$(PYTHONPATH="$BASE" python3 -c 'from backend.config import auto_resources as a, resource_profile_name as n
r=a(); print(f"{n()}: {r[\"max_concurrent_jobs\"]} job, batas {r[\"memory_limit_mb\"]} MB/program, sisa RAM min {r[\"min_free_memory_mb\"]} MB, {r[\"max_terminal_sessions\"]} terminal")' 2>/dev/null)
[ -n "$PROFILE" ] && c_ok "Profil sumber daya otomatis $PROFILE"

# 3. Dependensi sistem (apt, dnf, pacman, zypper, apk)
PM="" PM_INSTALL=""
if command -v apt-get >/dev/null; then PM=apt; PM_INSTALL="apt-get install -y -q"
elif command -v dnf >/dev/null; then PM=dnf; PM_INSTALL="dnf install -y -q"
elif command -v pacman >/dev/null; then PM=pacman; PM_INSTALL="pacman -S --needed --noconfirm"
elif command -v zypper >/dev/null; then PM=zypper; PM_INSTALL="zypper --non-interactive install"
elif command -v apk >/dev/null; then PM=apk; PM_INSTALL="apk add"
fi
pkg_name() {  # nama paket untuk alat $1 di manajer paket $PM
  case "$1" in
    bwrap) echo bubblewrap ;;
    venv) case "$PM" in apt) echo python3-venv ;; pacman) echo python ;; *) echo python3 ;; esac ;;
    *) echo "$1" ;;
  esac
}
pkg_install() {  # pkg_install paket... (via sudo tanpa sandi)
  [ -n "$PM" ] || return 1
  if [ "$PM" = apt ]; then sudo -n apt-get update -q >/dev/null || return 1; fi
  sudo -n env DEBIAN_FRONTEND=noninteractive $PM_INSTALL "$@" >/dev/null
}
MISSING=()
for c in git bwrap curl; do command -v $c >/dev/null && c_ok "$c tersedia" || { c_warn "$c belum ada"; MISSING+=("$c"); }; done
python3 -c 'import ensurepip' 2>/dev/null || { [ -x "$PY" ] || MISSING+=(venv); }
if [ ${#MISSING[@]} -gt 0 ]; then
  PKGS=$(for m in "${MISSING[@]}"; do pkg_name "$m"; done | sort -u | tr '\n' ' ')
  if [ -z "$PM" ]; then
    c_warn "Manajer paket tidak dikenali. Pasang manual: $PKGS"
  else
    if [ -z "$INSTALL_DEPS" ] && sudo -n true 2>/dev/null && yesno "Pasang paket yang kurang ($PKGS) dengan sudo $PM?" y; then INSTALL_DEPS=1; fi
    if [ "$INSTALL_DEPS" = 1 ] && sudo -n true 2>/dev/null; then
      # shellcheck disable=SC2086
      pkg_install $PKGS && c_ok "Terpasang: $PKGS" || c_warn "Gagal memasang: $PKGS"
    else
      c_warn "Pasang manual: sudo $PM_INSTALL $PKGS"
    fi
  fi
  command -v bwrap >/dev/null || c_warn "Tanpa bubblewrap server MENOLAK menjalankan kode (run, terminal, Git, LSP, AI Agent)"
fi

# 3b. Sandbox: bubblewrap harus bisa membuat user namespace
if command -v bwrap >/dev/null; then
  if bwrap --ro-bind / / --unshare-all --die-with-parent true 2>/dev/null; then
    c_ok "Sandbox bubblewrap berfungsi"
  elif [ "$(cat /proc/sys/kernel/apparmor_restrict_unprivileged_userns 2>/dev/null)" = 1 ]; then
    # Ubuntu 23.10+/24.04: AppArmor menolak user namespace untuk program biasa. Solusi resmi: profil AppArmor
    # yang mengizinkan userns KHUSUS untuk bwrap (program lain tetap dibatasi).
    BWRAP_BIN=$(readlink -f "$(command -v bwrap)")
    c_warn "AppArmor membatasi user namespace (bawaan Ubuntu 23.10+/24.04): bubblewrap ditolak"
    if [ -z "$INSTALL_DEPS" ] && sudo -n true 2>/dev/null && yesno "Izinkan khusus bubblewrap lewat profil AppArmor (sudo)?" y; then INSTALL_DEPS=1; fi
    if [ "$INSTALL_DEPS" = 1 ] && sudo -n true 2>/dev/null; then
      PYTHONPATH="$BASE" python3 -m backend.core.compat --apparmor-profile | sed "s|/usr/bin/bwrap|$BWRAP_BIN|" \
        | sudo -n tee /etc/apparmor.d/bwrap >/dev/null \
        && sudo -n apparmor_parser -r /etc/apparmor.d/bwrap \
        && bwrap --ro-bind / / --unshare-all --die-with-parent true 2>/dev/null \
        && c_ok "Profil AppArmor /etc/apparmor.d/bwrap dipasang; sandbox berfungsi" \
        || c_warn "Gagal memasang profil AppArmor; lihat laporan kompatibilitas di akhir"
    else
      c_warn "Jalankan lagi dengan --install-deps (butuh sudo) atau ikuti perbaikan di laporan kompatibilitas"
    fi
  else
    c_warn "bubblewrap gagal membuat namespace; lihat laporan kompatibilitas di akhir"
  fi
fi

# 4. Direktori & konfigurasi
mkdir -p workspace/{projects,database,metadata,history,data,cache} logs backups
chmod 700 workspace/metadata backups
if [ ! -f "$ENV_FILE" ]; then
  cp deployment/configuration/coding_server.env.example "$ENV_FILE"; chmod 600 "$ENV_FILE"
  c_ok "Konfigurasi dibuat: $ENV_FILE"
else
  c_ok "Konfigurasi sudah ada (dipertahankan)"
fi

# 5. Virtualenv & paket backend
if [ ! -x "$PY" ]; then python3 -m venv "$VENV" || { c_err "Gagal membuat venv (sudo apt install python3-venv)"; exit 1; }; fi
"$PY" -m pip install -q --upgrade pip
"$PY" -m pip install -q -r requirements.txt -c constraints.txt && c_ok "Paket Python terpasang" || { c_err "pip install gagal"; exit 1; }
ENVSET() { "$PY" "$BASE/scripts/envset.py" "$ENV_FILE" "$@"; }

# 6. Mode instalasi
if [ -z "$MODE" ]; then
  echo
  echo "Mode instalasi:"
  echo "  1) Permanen : server jalan sendiri setiap mesin boot (dan restart otomatis bila crash)"
  echo "  2) Manual   : server hanya jalan bila kamu jalankan ./scripts/start.sh"
  case "$(ask "Pilih [1/2] (bawaan 1):" 1)" in 2|m*|M*) MODE=manual ;; *) MODE=permanent ;; esac
fi
c_ok "Mode: $MODE"

# 7. AI
if [ -z "$AI" ]; then
  echo
  echo "Server AI (untuk chat & AI Agent):"
  echo "  1) Offline : llama-server lokal (di mesin ini atau mesin lain di jaringan/Tailscale)"
  echo "  2) Online  : OpenAI / OpenRouter / Groq / DeepSeek / Anthropic / Gemini / custom"
  echo "  3) Nanti   : atur dari aplikasi (Model AI)"
  case "$(ask "Pilih [1/2/3] (bawaan 3):" 3)" in 1) AI=local ;; 2) AI=online ;; *) AI=skip ;; esac
fi
AI_KIND=auto
case "$AI" in
  local)
    [ -z "$AI_URL" ] && AI_URL=$(ask "URL llama-server (bawaan http://127.0.0.1:8080):" "http://127.0.0.1:8080")
    AI_URL="${AI_URL%/}"; AI_URL="${AI_URL%/v1}"
    if body=$(curl -fsS -m 5 "$AI_URL/v1/models" 2>/dev/null); then
      if echo "$body" | "$PY" -c 'import json,sys; d=json.load(sys.stdin).get("data",[]); sys.exit(0 if any(isinstance(m.get("status"),dict) for m in d) else 1)' 2>/dev/null; then
        AI_KIND=llama_router; c_ok "llama-server (mode router) terhubung: $AI_URL"
      else
        AI_KIND=openai; c_ok "Server AI OpenAI-compatible terhubung: $AI_URL"
      fi
    else
      AI_KIND=openai; c_warn "$AI_URL belum menjawab (disimpan; aktifkan llama-server nanti)"
    fi
    [ -z "$AI_MODEL" ] && AI_MODEL=$(ask "Nama model bawaan (kosong = pilih nanti di aplikasi):" "")
    ;;
  online)
    if [ -z "$AI_PROVIDER" ] && [ -z "$AI_URL" ]; then
      echo "  a) OpenAI  b) OpenRouter  c) Groq  d) DeepSeek  e) Anthropic  f) Gemini  g) Custom"
      case "$(ask "Penyedia [a-g] (bawaan b):" b)" in
        a) AI_PROVIDER=openai ;; c) AI_PROVIDER=groq ;; d) AI_PROVIDER=deepseek ;; e) AI_PROVIDER=anthropic ;;
        f) AI_PROVIDER=gemini ;; g) AI_PROVIDER=custom ;; *) AI_PROVIDER=openrouter ;;
      esac
    fi
    case "$AI_PROVIDER" in
      openai) AI_URL=${AI_URL:-https://api.openai.com}; AI_KIND=openai ;;
      openrouter) AI_URL=${AI_URL:-https://openrouter.ai/api}; AI_KIND=openai ;;
      groq) AI_URL=${AI_URL:-https://api.groq.com/openai}; AI_KIND=openai ;;
      deepseek) AI_URL=${AI_URL:-https://api.deepseek.com}; AI_KIND=openai ;;
      anthropic) AI_URL=${AI_URL:-https://api.anthropic.com}; AI_KIND=anthropic ;;
      gemini) AI_URL=${AI_URL:-https://generativelanguage.googleapis.com}; AI_KIND=gemini ;;
      *) [ -z "$AI_URL" ] && AI_URL=$(ask "URL dasar API (tanpa /v1):" ""); AI_KIND=openai ;;
    esac
    [ -z "$AI_KEY" ] && AI_KEY=$(ask_secret "API key (tidak ditampilkan):")
    [ -z "$AI_MODEL" ] && AI_MODEL=$(ask "Nama model (kosong = pilih nanti di aplikasi):" "")
    [ -z "$AI_KEY" ] && c_warn "API key kosong: isi nanti di aplikasi (Model AI > koneksi 'Dari konfigurasi server')"
    ;;
  skip|"") AI=skip ;;
  *) c_err "--ai harus local|online|skip"; exit 2 ;;
esac
if [ "$AI" != skip ]; then
  if [ -z "$AI_URL" ]; then c_warn "URL AI kosong: AI dilewati"
  else
    ENVSET "CS_AI_BASE_URL=$AI_URL" "CS_AI_KIND=$AI_KIND" "CS_AI_MODEL=$AI_MODEL" "CS_AI_API_KEY=$AI_KEY" \
      && c_ok "AI $AI dikonfigurasi: $AI_URL ($AI_KIND)${AI_MODEL:+, model $AI_MODEL}"
  fi
else
  c_info "AI: atur nanti dari aplikasi (Model AI)"
fi

# 8. Bahasa pemrograman
echo
"$PY" -m backend.services.runtime_service list
if [ -z "$RUNTIMES" ]; then
  RUNTIMES=$(ask "Bahasa yang mau dipasang sekarang (mis. javascript,go; kosong = nanti dari aplikasi):" "none")
fi
case "$RUNTIMES" in
  none|"") c_info "Bahasa lain bisa dipasang nanti dari aplikasi (Monitor > Bahasa pemrograman)" ;;
  *) "$PY" -m backend.services.runtime_service install ${RUNTIMES//,/ } || c_warn "Sebagian bahasa gagal dipasang (lihat di atas)" ;;
esac

# 9. Alat editor (LSP & formatter) — opsional
if [ "$EDITOR_TOOLS" = 1 ] && [ "${CS_SKIP_RUNTIMES:-0}" != "1" ]; then
  if yesno "Pasang alat editor (autocomplete/LSP & formatter, ±150 MB)?" y; then
    "$BASE/scripts/install_runtimes.sh" || c_warn "Sebagian alat editor gagal dipasang (opsional)"
  fi
fi

# 10. Uji engine (nyata)
echo "Status engine:"
"$PY" scripts/health_check.py --engines --url "" 2>/dev/null || true

# 10b. Laporan kompatibilitas mesin (sama dengan menu Monitor di aplikasi)
echo "Kompatibilitas mesin:"
PYTHONPATH="$BASE" "$PY" -m backend.core.compat || true

# 11. Autostart sesuai mode
if [ "$MODE" = permanent ]; then
  "$BASE/scripts/autostart.sh" on
else
  "$BASE/scripts/autostart.sh" off >/dev/null
  c_ok "Mode manual: server tidak jalan otomatis saat boot"
fi

# 12. Jalankan
if [ "$MODE" = manual ] && [ "$START" = 1 ] && ! yesno "Jalankan server sekarang?" y; then START=0; fi
if [ "$START" = 1 ]; then
  if [ "$MODE" = permanent ] && ! user_systemd_installed && ! systemd_installed; then "$BASE/scripts/restart.sh"
  else "$BASE/scripts/start.sh"; fi
fi
if [ -f workspace/metadata/initial_admin_password.txt ]; then
  echo; c_info "Login admin utama (file ini sumber sandi admin utama, jangan dihapus; ganti: scripts/admin_password.sh --set):"; cat workspace/metadata/initial_admin_password.txt
fi
echo
c_info "Jalankan: ./scripts/start.sh · hentikan: ./scripts/stop.sh · status: ./scripts/status.sh"
c_info "Ganti mode: ./scripts/autostart.sh on (permanen) | off (manual)"
c_info "Bahasa: python -m backend.services.runtime_service list|install|remove (atau dari aplikasi)"
c_info "Untuk menghapus instalasi nanti: ./scripts/uninstall.sh --help"
