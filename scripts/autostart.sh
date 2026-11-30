#!/usr/bin/env bash
# Atur apakah CODING_SERVER otomatis jalan saat mesin boot.
#   ./scripts/autostart.sh on       mode PERMANEN: server jalan sendiri setiap boot (+ restart bila crash)
#   ./scripts/autostart.sh off      mode MANUAL  : server hanya jalan bila dijalankan ./scripts/start.sh
#   ./scripts/autostart.sh status   tampilkan mode saat ini
# Urutan cara autostart (mode on): systemd (butuh sudo) -> systemd --user (butuh linger) -> cron @reboot.
set -uo pipefail
source "$(dirname "$0")/common.sh"
[ "$(id -u)" -eq 0 ] && { c_err "Jalankan sebagai user biasa (bukan root)"; exit 1; }

mode_file="$BASE/deployment/configuration/.install_mode"

current() {
  if systemd_installed && systemctl is-enabled "$SERVICE" >/dev/null 2>&1; then echo "permanen (systemd)"
  elif user_systemd_installed && systemctl --user is-enabled "$SERVICE" >/dev/null 2>&1; then
    linger_enabled && echo "permanen (systemd --user)" || echo "permanen (systemd --user, linger belum aktif: baru jalan setelah login)"
  elif [ -n "$(cron_lines_mine)" ]; then echo "permanen (cron @reboot)"
  else echo "manual"; fi
}

case "${1:-status}" in
  on)
    if systemd_installed; then
      as_root systemctl enable "$SERVICE" >/dev/null && c_ok "Autostart systemd diaktifkan" || { c_err "Butuh sudo"; exit 1; }
    elif sudo -n true 2>/dev/null; then
      sudo -n "$BASE/scripts/install_systemd.sh"
    elif linger_enabled || [ "${CS_FORCE_USER_SYSTEMD:-0}" = "1" ]; then
      "$BASE/scripts/install_user_systemd.sh"
    else
      cron_remove_mine
      ( crontab -l 2>/dev/null; \
        echo "@reboot $BASE/scripts/start.sh >> $BASE/logs/autostart.log 2>&1 # $CRON_MARK" ) | crontab -
      c_warn "sudo tanpa password tidak tersedia: autostart memakai cron @reboot (supervisor, restart otomatis)."
      c_warn "Untuk systemd (disarankan): sudo $BASE/scripts/install_systemd.sh"
    fi
    echo permanent > "$mode_file"
    c_ok "Mode: $(current)"
    ;;
  off)
    if systemd_installed; then
      as_root systemctl disable "$SERVICE" >/dev/null 2>&1 && c_ok "Autostart systemd dimatikan" \
        || { c_err "Butuh sudo: sudo systemctl disable $SERVICE"; exit 1; }
    fi
    if user_systemd_installed; then
      systemctl --user disable "$SERVICE" >/dev/null 2>&1 && c_ok "Autostart systemd --user dimatikan"
    fi
    cron_remove_mine && [ -z "$(cron_lines_mine)" ] && c_ok "Tidak ada autostart cron"
    echo manual > "$mode_file"
    c_ok "Mode: manual. Jalankan: ./scripts/start.sh · hentikan: ./scripts/stop.sh"
    ;;
  status) echo "Autostart: $(current)" ;;
  *) echo "Pemakaian: $0 on|off|status" >&2; exit 2 ;;
esac
