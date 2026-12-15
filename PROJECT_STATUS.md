# PROJECT_STATUS — CODING_SERVER 1.29.0

Terakhir diperbarui: 15 Des 2026 (1.29.0 — AI Agent lebih cepat: cache prompt llama-server bertahan antar langkah, update_plan delta, progres membaca konteks di Live; 1.28.2 — gaya Gelembung pikiran: awan lebar berisi kalimat pikiran yang bergulir otomatis, APK saja; 1.28.1 — 8 fungsi rank D dirapikan dengan tes karakterisasi; 1.28.0 — layar Membaca konteks menampilkan konteks ASLI yang dikirim ke model + endpoint `…/context`; versi APK = versi server). Status berdasarkan uji nyata di Raspberry Pi 5 (aarch64), CI GitHub, dan
pemakaian APK oleh pemilik proyek di HP.

**Status proyek: SELESAI.** 1.6.0 menyempurnakan fungsi utama aplikasi: **Code Editor sebagai IDE** (lihat
docs/CHANGELOG.md). Pengembangan berikutnya hanya perbaikan bug. Pekerjaan rumah tercatat di bawah.

## Lingkungan server aktual
Raspberry Pi 5 Model B · Debian 13 (trixie) aarch64 · kernel 6.18 · 16 GB RAM · NVMe ·
Python 3.13 · service `coding-server` (systemd **user**, linger aktif → auto-start saat boot) · port **8800** ·
sandbox **bubblewrap aktif** · `llama-server` (systemd sistem, mode router, `--models-preset`, port 8080).

## Definition of Done
| Kriteria | Status | Bukti |
|---|---|---|
| Backend berjalan di Pi 5 & otomatis saat boot | ✅ | `scripts/status.sh`; service user enabled + linger |
| APK dibangun & dipasang di HP | ✅ | CI → Release `android-latest`; dipakai & diuji pemilik di HP |
| Login, profil, admin utama terkunci | ✅ | test_auth, test_profiles; uji manual di APK |
| Izin per kelompok & menu tersembunyi | ✅ | test_profiles::test_permission_groups, test_extra_perms_guard; build APK CI |
| Project & file manager | ✅ | test_files + uji kontrak |
| Editor (CodeMirror) — tombol ekstra, simpan otomatis, tab dipulihkan, snippet, penanda Git, masalah | ✅ | web_editor/test (15 kasus di Chromium headless, juga di CI) + UnitTests Android |
| LSP 11 bahasa (C/C++, Python, JS/TS, Go, PHP, HTML, CSS, JSON, Bash): diagnostik, completion, definisi, referensi, rename, signature | ✅ | test_lsp (server asli di Pi) |
| Format kode (clang-format, ruff, prettier, gofmt) | ✅ | test_format |
| Cari & ganti seluruh proyek, buka file cepat, isi HEAD Git | ✅ | test_files::test_grep_and_replace_all, test_list_files_for_quick_open, test_services::test_git_head_file |
| Terminal interaktif, output real-time | ✅ | test_terminal_*, test_output_streaming_ws |
| 18 engine bahasa (1.9.0: + TypeScript, Rust, Lua, Perl, Ruby, Dart, Zig), build C/C++ multi-file, proyek Cargo | ✅ | test_run_language, test_compile_error, test_rust_cargo_project (semua runtime asli di Pi 5) |
| Instal dependensi di sandbox | ✅ | test_deps_install; uji di Pi (pip ke `.venv`) |
| Git, SQLite, HTTP client (anti-SSRF), monitor | ✅ | test_git_flow, test_database_manager, test_http_ssrf_blocked, test_system_monitor |
| Backup & restore | ✅ | test_backup_and_restore, test_backup_includes_avatars_and_root_password |
| Keamanan workspace & sandbox | ✅ | traversal, symlink, isolasi user, uji sandbox bwrap |
| AI Chat + proposal perubahan file | ✅ | test_ai, test_ai_edits, test_ai_risk; dipakai di APK |
| Model AI: konteks, lepas/paksa lepas, Uji Model, profil | ✅ | test_llama_context, test_agent::test_force_unload_all_pauses_running_agent_task, test_agent_models |
| AI Agent (loop, jeda/lanjut, checkpoint, cek otomatis, gerbang finish) | ✅* | test_agent (model palsu, 22 skenario); task nyata di Pi berjalan & berhenti dengan benar |
| Dokumentasi | ✅ | README.md (final) + docs/ (18 file) + CHANGELOG 1.5.0 |

`*` = mekanisme agent teruji; keberhasilan menyelesaikan tugas besar bergantung pada kemampuan model lokal.

## Hasil uji aktual (14 Des 2026, 1.23.0) — uji end-to-end produksi
- Uji lewat API produksi seperti APK menemukan 8 bug (1 kritis: folder server terlihat dari terminal); semua
  diperbaiki dengan uji regresi. Rincian: docs/CHANGELOG.md (1.23.0).

## Hasil uji aktual (14 Des 2026, 1.22.1)
- **Pi 5**: 327 tes backend lulus; `ruff` bersih; shellcheck bersih (level warning); pip-audit 0 kerentanan; bandit tanpa temuan nyata.
- **Terminal APK**: tombol tambahan gaya Termux (31/31 uji Chromium headless + unit test tata letak); CI hijau, APK build #155.

## Hasil uji aktual (12 Des 2026, 1.22.0)
- **Pi 5**: 327 tes backend lulus; `ruff` bersih.
- **Editor & terminal**: 27/27 uji Chromium headless (19 editor + 8 terminal xterm 6).
- **Android** (AGP 9.5.3, Gradle 9.6, Kotlin 2.4.21): 49 unit test lulus, lint 0 error, APK rilis (R8) ter-build lokal.

## Hasil uji aktual (11 Des 2026, 1.21.0) — audit menyeluruh
- **Pi 5**: 323 tes backend lulus, 0 gagal; cakupan tes 86%; `ruff` bersih; shellcheck bersih.
- **Editor**: 19/19 uji Chromium headless lulus (CodeMirror diperbarui).
- **Android**: 49 unit test lulus, lint 0 error, APK rilis (R8) ter-build lokal di Pi (ARM64); dependensi diperbarui; token di Android Keystore.
- **Keamanan**: pip-audit & npm audit 0 kerentanan; gitleaks 180+ commit bersih; bandit & semgrep tanpa temuan nyata.
- Perbaikan berasal dari log produksi: 413 batas TPM Groq, koneksi putus, penolakan tool_use_failed di Uji Model,
  push profil yang gagal. Rincian: docs/CHANGELOG.md (1.21.0).

## Hasil uji aktual (2 Des 2026, 1.14.0)
- **Pi 5**: 265 tes backend lulus, 0 dilewati — termasuk LSP asli 17 bahasa (rust-analyzer, dart, zls,
  lua-language-server, ruby-lsp, PerlNavigator baru), 10 formatter, debugger asli (debugpy & gdb DAP di sandbox),
  Testing Center (pytest/unittest/cargo), run profile, stream agen WebSocket, cadangan DB sebelum migrasi.
- **Editor**: 19 uji Chromium headless lulus (termasuk gutter breakpoint & sorotan baris debug).
- **Android**: unit test (run profile, Testing Center, stream agen, reducer debugger) lulus; build resmi dari CI.
- **Keamanan**: `pip-audit` tanpa kerentanan; `gitleaks` atas 140+ commit tanpa kebocoran (positif palsu bundel
  & data uji dikecualikan di `.gitleaks.toml`).
- Ruby di Pi dikompilasi ulang dengan `libyaml-dev` (modul yaml ada → ruby-lsp terpasang).

## Hasil uji sebelumnya (1 Des 2026, 1.9.0)
- **Pi 5**: 234 tes backend lulus, 0 dilewati — 18 engine dijalankan sungguhan di sandbox bwrap (run + error build).
  Runtime baru dipasang tanpa sudo lewat `runtime_service`: TypeScript 7.0.2 + tsx, Rust 1.100.1, Lua 5.4.9,
  Ruby 4.0.10 (±15 menit kompilasi), Dart 3.14.2, Zig 0.17.1; Perl 5.40.1 bawaan sistem.
- **Editor**: 18 uji Chromium headless lulus (termasuk pewarnaan & snippet bahasa baru).
- Catatan: Ruby tanpa modul `yaml` karena `libyaml-dev` belum ada di Pi (butuh sudo apt). Kotlin dijadwalkan berikutnya.

## Hasil uji sebelumnya (28 Nov 2026)
- **1.6.0 di Pi 5**: 189 tes backend lulus (termasuk 13 uji LSP dengan server asli dan uji format), 15 uji editor di
  Chromium headless, unit test Android; CI Backend tests ✅ & Android APK ✅ untuk setiap paket.
- **Backend di Pi 5 (1.5.0)**: 171 tes (pytest) lulus, termasuk uji sandbox bwrap asli dan LSP nyata.
- **CI GitHub**: Backend tests ✅, Android APK ✅ (rilis `android-latest`).
- **APK**: diuji pemilik seharian di HP — profil, foto, tema, editor, terminal, AI Agent, izin.
- **Install → pakai → uninstall bersih (28 Nov 2026, Pi 5)** dari clone baru GitHub v1.5.0 di folder terpisah
  (`CS_PORT=8811`, `CS_SERVICE_NAME=coding-server-test`), server utama tetap berjalan:
  - `./scripts/install.sh` selesai 54 dtk, exit 0: cek OS/Python/git/bwrap, venv + paket, runtime (.NET, PHP,
    clangd, pyright), 11 engine AVAILABLE, sandbox AVAILABLE, systemd --user enabled + linger, health OK,
    sandi admin utama ditampilkan.
  - Uji fungsi: health 1.5.0 sandbox=True, login admin, buat proyek, jalankan Python di sandbox
    (COMPLETED, exit 0, output benar), buat akun Developer (izin sesuai), backup terverifikasi.
  - Skrip kontrol: `status`, `stop`, `start`, `restart`, `admin_password.sh` berfungsi; proses dibunuh paksa
    (`kill -9`) → systemd menghidupkan lagi otomatis.
  - `./scripts/uninstall.sh --purge --dry-run` menampilkan langkah tanpa mengubah apa pun;
    `./scripts/uninstall.sh --remove-repo -y`: backup akhir terverifikasi di `~`, service + unit + symlink autostart
    dihapus, proses berhenti, venv/log/cache/data/.env dihapus, folder repo hilang. Sesudahnya: port 8811 bebas,
    tidak ada proses/unit tersisa, crontab & unit lain (gameserver, coding-server utama) tidak berubah.

## Pekerjaan rumah (masa depan)
0. **Coba fitur IDE 1.6.0 di HP** (tombol ekstra, format, rename, cari di proyek, penanda Git): sudah diuji otomatis
   (backend, Chromium headless, kompilasi & unit test Android), belum disentuh langsung di layar HP.
1. **Coba fitur 1.10–1.15 di HP** (1.15: Pilih bagian… di kartu perubahan AI, pratinjau HTML di port 8801): LSP & format bahasa baru, Run profile, Testing Center, Perbaikan cepat,
   Cari simbol, Debugger (breakpoint di kolom ●), AI Agent lewat WebSocket.
2. **Uji panjang AI Agent dengan model asli**: 1 model untuk semua peran, konteks 16K, ulangi task contoh
   "dasbor login/register/lupa sandi" sampai selesai. Butuh waktu lama di Pi (model lokal ±1–5 token/detik).
3. Sisa roadmap: indeks simbol, Project Analyzer, uji UI Compose, bahasa Kotlin.
4. Opsional: service sistem dengan user khusus (`sudo ./scripts/install_systemd.sh`), reverse proxy HTTPS / VPN
   untuk akses dari luar rumah.

## Kunci tanda tangan APK (jangan dibuat baru)
APK resmi **sudah** ditandatangani kunci rilis tetap (CI: `SIGNING: release`), alias `codingserver`, berlaku sampai
2081, SHA-256 `1F:09:AC:44:E1:2C:E9:BB:F1:BD:0E:8D:69:F8:19:B1:D7:3F:0D:22:2C:E7:72:4E:85:B7:DB:C5:A4:83:5C:92`.
- Kunci terenkripsi di repo: `android/signing/release.jks.enc`; dibuka CI dengan secret `ANDROID_KEYSTORE_PASSWORD`.
- Salinan asli di Pi: `~/.coding_server_signing/release.jks` + `ANDROID_KEYSTORE_PASSWORD` (izin 0600).
- Pengembangan berikutnya cukup push ke `main`; APK baru otomatis bisa memperbarui yang terpasang.
- Kunci baru = Android menolak update ("tanda tangan beda") dan aplikasi harus dihapus dulu (data lokal hilang).
- Simpan salinan cadangan sandi kunci di luar Pi (pengelola sandi). Bila sandi & file hilang, kunci tidak bisa dipulihkan.

## Catatan jujur
- Build APK lokal di Pi membutuhkan aapt2 ARM64 (`-Pandroid.aapt2FromMavenOverride=...`, lihat README); build resmi
  selalu dari CI.
- Model lokal kecil bisa gagal pada tugas besar; agent kini berhenti dengan aman (jeda/gagal dengan laporan) dan bisa
  dilanjutkan dengan **Ulangi** / **Lanjutkan**.
