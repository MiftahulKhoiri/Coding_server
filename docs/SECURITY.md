# Keamanan

## Yang diterapkan
| Kontrol | Implementasi |
|---|---|
| Password | scrypt (n=2^14, r=8, p=1, salt 16 byte); waktu respons login konstan untuk user tak dikenal |
| Token | JWT HS256, access 12 jam, refresh 30 hari **sekali pakai** (rotasi), logout mencabut `jti`; secret 64 byte acak (0600) |
| Rate limit | login/refresh 10/menit/IP; API 600/menit/token |
| Izin | read, write, delete, execute, build, terminal, admin; peran admin/developer/runner/viewer/ai |
| Isolasi proyek | user hanya mengakses proyek miliknya (admin semua) |
| Path | normalisasi, tolak `..`/absolut/NUL, cek setiap komponen symlink, tolak tulis lewat symlink, hapus symlink tidak mengikuti target, operasi di root proyek ditolak |
| Tulis file | atomik (tmp + fsync + `os.replace`, `O_NOFOLLOW`), deteksi konflik SHA-256, snapshot riwayat |
| Eksekusi | argumen list (tanpa shell), engine dipilih dari ekstensi, timeout/CPU/RAM/file-size/output limit, antrean, pembatalan |
| **Sandbox** | **bubblewrap**: `--unshare-all` (user, pid, ipc, uts, net, cgroup), `--die-with-parent`, `--new-session`, `/usr` `/etc` read-only, `$HOME` & `/tmp` tmpfs, hanya proyek + cache yang writable, `--clearenv`. Diuji: kunci `~/.ssh` tidak terlihat, `/etc/shadow` tak terbaca, jaringan putus, tulis di luar proyek gagal |
| Git | hooks dimatikan (`core.hooksPath=/dev/null`), `protocol.ext` dilarang, hanya URL `https://` tanpa kredensial, validasi ref/remote, dijalankan di sandbox; token disimpan **Fernet** (kunci turunan secret server) dan diberikan via `GIT_ASKPASS` (tidak pernah di argumen/URL/log) |
| HTTP client | hanya http/https; tolak loopback, link-local (169.254.x / metadata cloud), reserved, multicast (termasuk bentuk IPv4-mapped/NAT64/6to4); jaringan privat & CGNAT ditolak kecuali `CS_HTTP_ALLOW_PRIVATE=true`; **IP diperiksa saat koneksi dibuat** (anti DNS rebinding) dan di setiap redirect; body respons ≤ 2 MB |
| Database | mode baca memakai koneksi read-only + authorizer; `ATTACH`/`load_extension` ditolak; operasi destruktif butuh `confirm=true` |
| Audit | login, gagal login, eksekusi, build, hapus, terminal, git, backup, perubahan user → `audit_log` + `logs/audit.log` |
| Log | token/password disensor; access log uvicorn mati (query `?token=`) |
| Service | tidak pernah root (skrip menolak root), systemd `NoNewPrivileges`, `PrivateTmp`, `ProtectSystem=full` |
| Android | token dienkripsi AES-256-GCM dengan kunci Android Keystore (1.21.0, menggantikan EncryptedSharedPreferences), data aplikasi tidak ikut cadangan cloud/transfer; APK update diverifikasi SHA-256 & tanda tangan; CI tidak pernah merilis APK bertanda tangan debug |
| AI | hak AI = irisan hak user ∩ peran `ai` (tanpa terminal/admin/delete); perubahan berupa proposal yang butuh persetujuan, tercatat & bisa di-undo; risiko LOW/MEDIUM/HIGH, HIGH tidak pernah auto-apply & butuh konfirmasi eksplisit |
| Agen AI | tanpa shell; tool berskema & ber-izin; eksekusi lewat sandbox yang sama; perintah uji disusun server; lihat `AI_AGENT.md` |
| Unggah & unduh file | nama dari klien hanya dipakai nama dasarnya (tanpa karakter kontrol); tidak bisa menulis ke `.git` maupun lewat symlink; symlink keluar proyek ditolak, di ZIP semua symlink dilewati; dibatasi `CS_MAX_UPLOAD_MB`/`CS_MAX_ZIP_MB` & sisa disk; tercatat di audit |
| Pencarian | pencarian isi tidak pernah membaca lewat symlink |
| Pratinjau & Buka web | origin terpisah (port pratinjau); token 1 jam terikat versi sandi & sesi pembuat (ikut mati saat logout/ganti sandi/akun nonaktif); body proxy dibatasi `CS_WEB_PROXY_MAX_BODY_MB` |
| Dokumentasi API | `/docs`, `/redoc`, `/openapi.json` mati secara bawaan (`CS_API_DOCS=true`) |
| Unduhan runtime | diverifikasi SHA-256 dari daftar checksum resmi penyedia sebelum diekstrak (PHP statis & skrip .NET: tanpa checksum resmi, lewat HTTPS) |

## Batasan yang perlu diketahui
- HTTP tanpa TLS secara default (jaringan rumah). Untuk akses dari internet: pasang reverse proxy HTTPS (Caddy/nginx) atau VPN (Tailscale/WireGuard); jangan buka port 8800 ke internet.
- Sandbox bwrap bergantung pada user namespace kernel. Bila tidak tersedia, mode `auto`/`bwrap` **menolak** eksekusi, terminal, git, dan LSP (`503 sandbox_unavailable`); menjalankan tanpa isolasi hanya mungkin bila dipilih eksplisit `CS_SANDBOX=none`. Status terlihat di `/system/health` → `sandbox`.
- Terminal: jaringan bawaan kode MATI; file contoh `coding_server.env.example` menyalakannya (`CS_TERMINAL_NETWORK=true`) karena terminal biasa dipakai untuk pip/npm/git. Admin utama bisa mengubahnya dari aplikasi.
- Sandi admin utama (akun pemulihan) disimpan di `workspace/metadata/initial_admin_password.txt` (izin 0600) dan disinkronkan setiap start; siapa pun yang bisa membaca folder server bisa masuk sebagai admin utama.

## Rotasi kunci rahasia server
`workspace/metadata/secret.key` menandatangani token login dan mengenkripsi rahasia tersimpan. Bila kunci ini
mungkin bocor, hentikan server lalu jalankan `.venv/bin/python scripts/rotate_secret.py` (DB dicadangkan, rahasia
dienkripsi ulang, kunci lama disimpan 0600), jalankan server lagi; semua pengguna login ulang.
Sejak 1.23.0 folder server/metadata/DB tidak pernah di-mount ke sandbox (lihat CHANGELOG 1.23.0).
