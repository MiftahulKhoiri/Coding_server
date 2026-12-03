# Troubleshooting

| Gejala | Penyebab / solusi |
|---|---|
| APK: "Server tidak bisa dihubungi (offline?)" | Cek `./scripts/status.sh` di Pi; IP benar (`hostname -I`); HP & Pi di jaringan sama; port 8800 tidak diblokir firewall |
| Lupa sandi admin utama | `./scripts/admin_password.sh` (tampilkan) atau `./scripts/admin_password.sh --set` (ganti). Bila `CS_ADMIN_PASSWORD` diisi di `coding_server.env`, ubah di sana lalu `./scripts/restart.sh` |
| Lupa sandi akun lain | Login sebagai admin utama → Pengaturan → Pengguna → ⋮ → Reset sandi |
| `pip install` gagal di program/agen ("name resolution", "externally-managed-environment") | Program sandbox memang tanpa internet. Pakai tombol ⬇ Instal dependensi di Explorer / tool agen `install_deps` (pip → `.venv` proyek). Pastikan `CS_INSTALL_NETWORK=true` |
| Engine `NOT_INSTALLED` | Pasang paket (`sudo apt install …` atau `scripts/install_runtimes.sh`), lalu Monitor → "Periksa ulang" |
| Job ditolak `low_memory` / `queue_full` | RAM bebas di bawah `CS_MIN_FREE_MEMORY_MB` atau antrean penuh; tunggu / turunkan beban / ubah konfigurasi |
| Program berhenti `TIMEOUT` | Naikkan `timeout` di request (≤ 10× `CS_RUN_TIMEOUT`) atau ubah `CS_RUN_TIMEOUT` |
| C# gagal exit 153 | `RLIMIT_FSIZE` vs W^X .NET — sudah diatasi (`DOTNET_EnableWriteXorExecute=0`); pastikan versi terbaru |
| C# "NuGet-Migrations" | Folder `~/.dotnet/corefx` harus ada & writable (dibuat otomatis oleh engine) |
| `sandbox:false` di health / kode tidak mau jalan (`sandbox_unavailable`) | Jalankan `python3 -m backend.core.compat` untuk penyebab & perbaikan. Umumnya: bubblewrap belum terpasang; Ubuntu 23.10+/24.04 AppArmor (`./scripts/install.sh --install-deps` memasang profil `/etc/apparmor.d/bwrap`); `kernel.unprivileged_userns_clone=0`; atau berjalan di container tanpa user namespace |
| Debugger C/C++/Rust "terlalu lama" | Butuh gdb ≥ 16 (mode DAP). Debugger Python tetap bisa |
| Service tidak jalan saat boot | Mode user: `loginctl show-user $USER -p Linger` harus `yes`; mode sistem: `sudo systemctl status coding-server` |
| `systemctl --user` error "Failed to connect to bus" | `export XDG_RUNTIME_DIR=/run/user/$(id -u)` (skrip melakukannya otomatis) |
| APK update gagal "tanda tangan beda" | Hapus aplikasi sekali, pasang APK dari Releases (terjadi saat pindah dari kunci debug ke kunci rilis) |
| Editor kosong di APK | Aset `assets/web/editor.html` tidak ada → build ulang `web_editor` (`npm run build`) |
| Log | `logs/server.log`, `logs/service.log`, `logs/audit.log`; `journalctl --user -u coding-server` |
