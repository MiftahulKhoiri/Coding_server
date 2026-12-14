#!/usr/bin/env bash
# Pasang alat editor tanpa sudo: language server (LSP) & formatter untuk autocomplete/format di aplikasi.
# Runtime bahasa (Node.js, Go, Java, .NET, PHP, ...) TIDAK lagi dipasang di sini; pilih sendiri lewat
# aplikasi (Monitor > Bahasa pemrograman) atau: python -m backend.services.runtime_service install <bahasa>
set -uo pipefail
source "$(dirname "$0")/common.sh"
cd "$BASE" || exit 1
mkdir -p "$HOME/.local/bin" "$HOME/.local/opt"
# Language server & formatter untuk editor (tanpa sudo): paket pip di venv server, paket npm di .lsp/.
# Semuanya ikut terhapus oleh uninstall.sh (venv & .lsp dihapus).
pip_tool() {  # pip_tool NAMA_PAKET FILE_PENANDA KETERANGAN
  if [ ! -x "$PY" ]; then c_warn "venv belum ada: $1 dilewati (jalankan install.sh)"; return; fi
  if [ -e "$2" ]; then c_ok "$1 sudah ada ($3)"; return; fi
  c_info "Memasang $1 ($3)..."
  "$PY" -m pip install -q "$1" && c_ok "$1 terpasang" || c_warn "$1 gagal dipasang (opsional)"
}
PYV_DIR="$VENV/lib/python$("$PY" -c 'import sys;print("%d.%d"%sys.version_info[:2])' 2>/dev/null)"
pip_tool clangd "$VENV/bin/clangd" "LSP C/C++"
pip_tool clang-format "$PYV_DIR/site-packages/clang_format/data/bin/clang-format" "format C/C++/Java/C#"
pip_tool ruff "$VENV/bin/ruff" "format Python"
npm_tool() {  # npm_tool PAKET@VERSI FILE_PENANDA(relatif .lsp) KETERANGAN
  if [ -e "$BASE/.lsp/$2" ]; then c_ok "${1%@*} sudah ada ($3)"; return; fi
  if ! command -v npm >/dev/null; then c_warn "npm tidak ada: ${1%@*} dilewati (sudo apt install npm)"; return; fi
  c_info "Memasang ${1%@*} ($3)..."
  mkdir -p "$BASE/.lsp" && npm install --prefix "$BASE/.lsp" --no-audit --no-fund --silent "$1" \
    && c_ok "${1%@*} terpasang" || c_warn "${1%@*} gagal dipasang (opsional)"
}
npm_tool pyright@1 node_modules/pyright/langserver.index.js "LSP Python"
npm_tool prettier@3 node_modules/prettier/bin/prettier.cjs "format JS/TS/CSS/HTML/JSON/YAML/Markdown"
npm_tool typescript@5 node_modules/typescript/lib/tsserver.js "TypeScript"
npm_tool typescript-language-server@4 node_modules/typescript-language-server/lib/cli.mjs "LSP JavaScript/TypeScript"
npm_tool intelephense@1 node_modules/intelephense/lib/intelephense.js "LSP PHP"
npm_tool vscode-langservers-extracted@4 node_modules/vscode-langservers-extracted/bin/vscode-html-language-server "LSP HTML/CSS/JSON"
npm_tool bash-language-server@5 node_modules/bash-language-server/out/cli.js "LSP Bash"
if [ -x "$BASE/.lsp/bin/gopls" ]; then c_ok "gopls sudah ada (LSP Go)"
elif command -v go >/dev/null; then
  # Folder kerja di disk, bukan /tmp: di Raspberry Pi OS /tmp adalah tmpfs (setengah RAM; Pi 3 cuma ±478 MB)
  # sehingga unduhan toolchain + file sementara compiler membuat "no space left on device".
  GP="$BASE/.cache/gopls-build"; rm -rf "$GP"; mkdir -p "$GP/tmp" "$BASE/.lsp/bin"
  GOENV_EXTRA=(GOFLAGS=-modcacherw)
  MEM_MB=$(awk '/MemTotal/ {print int($2/1024)}' /proc/meminfo 2>/dev/null || echo 4096)
  if [ "${MEM_MB:-4096}" -lt 2048 ]; then
    # RAM kecil: kompilasi satu paket sekali jalan + GC lebih rajin (lebih lambat, tapi tidak kehabisan RAM).
    GOENV_EXTRA=("GOFLAGS=-modcacherw -p=1" GOGC=50 GOMAXPROCS=2)
    c_info "Memasang gopls (LSP Go; RAM ${MEM_MB} MB → mode hemat RAM, bisa 15-30 menit di Pi 3)..."
  else
    c_info "Memasang gopls (LSP Go, kompilasi ±5 menit di Pi)..."
  fi
  env GOBIN="$BASE/.lsp/bin" GOPATH="$GP" GOTMPDIR="$GP/tmp" GOCACHE="$GP/cache" GOTELEMETRY=off "${GOENV_EXTRA[@]}" \
    go install golang.org/x/tools/gopls@latest \
    && c_ok "gopls terpasang" || c_warn "gopls gagal dipasang (opsional; ulangi: ./scripts/install_runtimes.sh)"
  chmod -R u+w "$GP" 2>/dev/null; rm -rf "$GP"
else c_warn "go tidak ada: gopls dilewati (sudo apt install golang)"; fi
# LSP & formatter untuk Rust, Zig, Lua, Ruby, Perl (Dart bawaan SDK) — hanya bahasa yang runtimenya sudah ada.
if [ -x "$PY" ]; then
  c_info "Alat editor bahasa tambahan (rust-analyzer, zls, lua-language-server, ruby-lsp, PerlNavigator, formatter)..."
  "$PY" -m backend.services.editor_tools install-available && c_ok "Alat editor bahasa tambahan lengkap" \
    || c_warn "Sebagian alat editor bahasa tambahan gagal (opsional; lihat: $PY -m backend.services.editor_tools status)"
fi
