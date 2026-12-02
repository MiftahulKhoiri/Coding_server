# Roadmap

Diperbarui 2 Des 2026 (1.14.0). Urutan mengikuti dampak dan ketergantungan. Lihat `PROJECT_AUDIT.md` untuk temuan.

## Milestone 1 — Stabilisasi ✅ (sesi ini)
- [x] Audit kode (`PROJECT_AUDIT.md`, `SECURITY_REVIEW.md`, `FEATURE_STATUS.md`)
- [x] P0: kebocoran symlink di pencarian isi, DNS rebinding & klasifikasi IP di HTTP client (+ uji regresi)
- [x] Dokumentasi sandbox diselaraskan dengan perilaku fail-closed

## Milestone 2 — Fondasi AI Agent ✅ (sesi ini)
- [x] Task persisten (`agent_tasks`, `agent_events`), checkpoint, pemulihan saat restart
- [x] Tool registry dengan skema, validasi, izin, timeout
- [x] Rencana terstruktur, cancel/pause/resume/retry, batas langkah & waktu, satu task aktif (RAM)
- [x] Approval Center: risiko LOW/MEDIUM/HIGH, konfirmasi HIGH, auto-apply terbatas
- [x] APK: layar Agent Tasks, label risiko + dialog konfirmasi di AI Chat, navigasi berkelompok

## Milestone 3 — Agen otonom (lanjutan)
- [ ] **Uji agen dengan model asli di Pi 5** (llama-server) dan catat tingkat keberhasilan per model
- [x] Streaming log agen lewat WebSocket (ganti polling) — 1.13.0
- [ ] Indeks simbol ringan (ctags/regex) + ringkasan file tersimpan untuk proyek besar
- [x] Review diri: agen membaca diff gabungan semua proposalnya sebelum finish — 1.15.0
- [x] Setujui sebagian (per hunk) — 1.15.0

## Milestone 4 — IDE profesional
- [x] Testing Center (UI di atas `test_detect` + `submit_command`, riwayat hasil) — 1.12.0
- [x] Global search: regex, case-sensitive, kata utuh — 1.6.0 (lintas proyek belum)
- [x] Run profiles per proyek (args, env, cwd, stdin, timeout) — 1.11.0
- [ ] Project Analyzer (dependensi, entry point, TODO/FIXME, temuan terkonfirmasi vs hipotesis)
- [x] LSP tambahan: gopls, typescript-language-server (1.6.0), rust-analyzer, dart, zls, lua-ls, ruby-lsp, PerlNavigator (1.10.0)
- [x] Perbaikan cepat (code action) & cari simbol proyek — 1.13.0
- [x] Debugger Python/C/C++/Rust (DAP) — 1.14.0

## Milestone 5 — Manajemen server
- [ ] Riwayat monitor ringan + ambang alarm
- [ ] Security Center (status sandbox, audit log, konfigurasi)
- [ ] Backup per proyek & enkripsi
- [x] Cadangan otomatis DB metadata sebelum migrasi skema — 1.14.0
- [ ] Deployment Manager (hanya systemd user service yang terdeteksi)

## Milestone 6 — Polish
- [x] pip-audit + gitleaks di CI (workflow Security scan, mingguan) — 1.14.0
- [x] Pratinjau HTML di origin terpisah (port sendiri) — 1.15.0
- [ ] Uji UI Compose (navigasi, layar agen)

## Langkah berikutnya yang tepat
Pasang APK baru di HP, terapkan model di menu Model AI, buat task agen kecil pada proyek Python
(mis. "perbaiki bug dan jalankan test"), lalu catat hasil & masalahnya — itu menentukan prioritas Milestone 3.
