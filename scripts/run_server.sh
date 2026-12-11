#!/usr/bin/env bash
# Menjalankan uvicorn. --foreground dipakai systemd; tanpa itu dipakai sebagai supervisor
# sederhana (restart otomatis bila crash) untuk mode tanpa systemd.
source "$(dirname "$0")/common.sh"
cd "$BASE" || exit 1
if [ "$(id -u)" -eq 0 ]; then echo "Jangan jalankan CODING_SERVER sebagai root" >&2; exit 1; fi
# service.log (stdout/stderr server) tidak dirotasi systemd. Setiap kali server mulai: bila > 5 MB, simpan 1 MB
# terakhir ke service.log.1 lalu kosongkan (copy-truncate: aman walau systemd memegang file dengan mode append).
rotate_service_log() {
  local f="$BASE/logs/service.log"
  [ -f "$f" ] || return 0
  local size; size=$(stat -c %s "$f" 2>/dev/null || echo 0)
  if [ "$size" -gt 5242880 ]; then
    tail -c 1048576 "$f" > "$f.1" 2>/dev/null || true
    : > "$f"
  fi
}
rotate_service_log
run() {
  exec "$PY" -m uvicorn backend.main:app --host "$CS_HOST" --port "$CS_PORT" \
    --no-access-log --ws websockets --timeout-graceful-shutdown 10
}
if [ "${1:-}" = "--foreground" ]; then run; fi
# Mode supervisor
trap 'kill $child 2>/dev/null; exit 0' TERM INT
while true; do
  rotate_service_log
  "$PY" -m uvicorn backend.main:app --host "$CS_HOST" --port "$CS_PORT" --no-access-log --ws websockets \
    --timeout-graceful-shutdown 10 >> "$BASE/logs/service.log" 2>&1 &
  child=$!
  wait $child
  code=$?
  echo "$(date '+%F %T') server berhenti (exit $code), restart dalam 5 detik" >> "$BASE/logs/service.log"
  sleep 5
done
