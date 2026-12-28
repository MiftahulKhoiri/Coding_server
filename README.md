# CODING_SERVER

**Server pengembangan multi-bahasa untuk Raspberry Pi (3/4/5) dan Linux lain, dengan aplikasi Android sebagai remote IDE.**

Raspberry Pi menjadi server dan mesin eksekusi: file, compiler, runtime, terminal, Git, database, dan AI.
HP Android hanya antarmuka (editor, explorer, terminal, output, monitor, AI). Kamu bisa menulis, menjalankan,
menguji, dan memperbaiki kode dari HP. Kodenya tersimpan dan dijalankan di Pi, di dalam sandbox yang aman.

| | |
|---|---|
| Versi server | **1.29.0** (FastAPI, Python 3) · versi aplikasi = versi server (+ nomor build CI) |
| Aplikasi | Android 8.0+ (Kotlin + Jetpack Compose), dibangun otomatis oleh GitHub Actions |
| Platform uji | Raspberry Pi 5 16 GB · Raspberry Pi 3 B+ 1 GB · Debian 13 (trixie) aarch64 |
| Port bawaan | `8800` · API `/api/v1` · dokumentasi interaktif `/docs` (nyalakan `CS_API_DOCS=true`) · pratinjau HTML `8801` |
| Lisensi | lihat [LICENSE](LICENSE) |

---

## Daftar isi
1. [Gambaran arsitektur](#gambaran-arsitektur)
2. [Fitur](#fitur)
3. [Persyaratan](#persyaratan)
4. [Instalasi](#instalasi)
5. [Akun, profil & admin utama](#akun-profil--admin-utama)
6. [Menghubungkan aplikasi Android](#menghubungkan-aplikasi-android)
7. [Cara pakai sehari-hari](#cara-pakai-sehari-hari)
8. [AI: chat, model lokal & AI Agent](#ai-chat-model-lokal--ai-agent)
9. [Sandbox & instal dependensi](#sandbox--instal-dependensi)
10. [Konfigurasi](#konfigurasi)
11. [Mengelola server](#mengelola-server)
12. [Struktur proyek](#struktur-proyek)
13. [Pengembangan & pengujian](#pengembangan--pengujian)
14. [Keamanan](#keamanan)
15. [Troubleshooting](#troubleshooting)
16. [Dokumentasi lengkap](#dokumentasi-lengkap)

---

## Gambaran arsitektur
```
 HP Android (APK)                                   Raspberry Pi 5
┌─────────────────────────────┐   REST /api/v1   ┌──────────────────────────────────────────────┐
│ Compose UI                  │ ───────────────▶ │ FastAPI                                      │
│  • Editor  (CodeMirror 6)   │   WebSocket /ws  │  ├─ API      auth · projects · files · exec   │
│  • Terminal (xterm.js)      │ ◀─────────────── │  │           terminal · db · git · http · ai  │
│  • Explorer, Output, Git,   │                  │  │           agent · lsp · monitor · backup   │
│    DB, HTTP, Monitor, AI    │                  │  ├─ Service  logika bisnis per fitur          │
│ Token terenkripsi (Keystore)│                  │  ├─ Engine   18 bahasa (BaseEngine)            │
└─────────────────────────────┘                  │  ├─ Sandbox  bubblewrap + rlimit + watchdog    │
                                                 │  ├─ Antrean  job + batas RAM/CPU/waktu        │
                         llama-server (opsional) │  └─ Storage  SQLite (WAL) + workspace/        │
                         model AI lokal  ◀────── │                                              │
                                                 └──────────────────────────────────────────────┘
```
Setiap program yang kamu jalankan masuk antrean, lalu dijalankan di sandbox **bubblewrap**: sistem read-only, `$HOME`
kosong, tanpa jaringan, dan hanya folder proyek yang bisa ditulis. Output dikirim real-time lewat WebSocket ke HP.

---

## Fitur

### Pengembangan
- **18 engine bahasa**: Python 3, JavaScript (Node.js), TypeScript (tsc + tsx), PHP, Go, Rust (rustc/cargo), C (GCC),
  C++ (G++), Java (JDK), C# (.NET 8), Dart, Ruby, Perl, Lua 5.4, Zig, SQL (SQLite), HTML/CSS (pratinjau), dan Bash. Status tiap engine diperiksa sungguhan (`AVAILABLE` / `NOT_INSTALLED` / `ERROR`).
- **Build C/C++ multi-file**: CMake, Makefile, atau otomatis (semua sumber di folder). Folder latihan yang berisi banyak
  `main()` tetap bisa dijalankan per file.
- **Execution manager**: antrean job, batas job bersamaan, penolakan saat RAM hampir habis, timeout, batas RAM
  (watchdog RSS + `RLIMIT_AS`), batas CPU, ukuran file, dan output, pembatalan, stdin interaktif, streaming output,
  dan riwayat. Status job: `QUEUED → STARTING → RUNNING → COMPLETED / FAILED / TIMEOUT / CANCELLED`.
- **Instal dependensi** dengan satu tombol: pip ke `.venv` proyek, `npm install`, `go mod download`, `composer install`.
  Langkah instal mendapat internet, tetapi program biasa tetap tanpa internet ([detail](#sandbox--instal-dependensi)).
- **Code Editor (IDE)** berbasis CodeMirror 6, dirancang untuk layar HP:
  - syntax highlighting 18+ bahasa, banyak tab (dipulihkan saat aplikasi dibuka lagi), cari & ganti, lompat ke baris,
    lipat kode, multi-kursor, kurung otomatis, riwayat versi & restore, tema & warna sendiri;
  - **baris tombol ekstra** di atas keyboard (⇥ ⇤ { } ( ) [ ] ; : " ' < > = …, panah, Home/End, komentar, saran,
    duplikat/hapus baris), tombol **⌨ buka/tutup keyboard** dan pilihan "ketuk kode = keyboard muncul" (mati = enak
    membaca kode tanpa keyboard menutupi layar), serta **simpan otomatis**;
  - **Buka file cepat**, **Cari & ganti di seluruh proyek** (teks/regex, kata utuh, huruf besar-kecil);
  - **Format kode**: clang-format (C/C++/Java/C#), ruff (Python), prettier (JS/TS/CSS/HTML/JSON/YAML/Markdown), gofmt,
    rustfmt, dart format, zig fmt, StyLua (Lua), rufo (Ruby), perltidy (Perl);
  - **penanda baris Git** (ditambah/diubah/dihapus dibanding commit terakhir), **outline** & **breadcrumb**,
    **snippet** per bahasa, **panel Masalah** (⛔/⚠).
- **Language server (LSP)** di server, di dalam sandbox, untuk **C/C++ (clangd), Python (pyright),
  JavaScript/TypeScript, Go (gopls), PHP (intelephense), HTML, CSS, JSON, Bash, Rust (rust-analyzer), Dart, Zig (zls),
  Lua (lua-language-server), Ruby (ruby-lsp), Perl (PerlNavigator)**: autocomplete pintar, error saat mengetik, info
  simbol, ke definisi, **cari semua referensi**, **ganti nama simbol** lintas file, **perbaikan cepat (quick fix) &
  refactor**, **cari simbol di proyek**, dan **petunjuk parameter** saat mengetik. Alat untuk 6 bahasa terakhir
  terpasang otomatis bersama bahasanya (atau `python -m backend.services.editor_tools install-available`).
- **Debugger** untuk **Python** (debugpy) dan **C/C++/Rust** (gdb DAP): breakpoint di kolom ● sebelah nomor baris,
  lanjut/step over/into/out/jeda, variabel bertingkat, stack, output, dan evaluasi ekspresi — di sandbox yang sama.
- **Run profile per proyek** (`.codingserver/run.json`): argumen, env, folder kerja, stdin, timeout untuk ▶ Jalankan,
  Build, dan Debug.
- **Testing Center**: deteksi pytest/unittest, go test, cargo test, zig build test, prove, npm test, make test;
  hasil per kasus, penyaring nama tes, "ulangi yang gagal", dan riwayat.
- **Terminal interaktif** (PTY + WebSocket, xterm.js): banyak sesi, tombol ESC/TAB/Ctrl, idle timeout, bisa dibuka
  langsung di folder mana pun dari Project Explorer. Punya internet untuk instal paket: `deps`, `pip` (otomatis memakai
  `.venv` proyek), `npm`, `go get`.
- **File manager aman**: CRUD, rename/copy/move, cari nama & isi, favorit, file terakhir, tulis atomik,
  deteksi konflik SHA-256, riwayat versi + undo, serta perlindungan path traversal & symlink.

### Alat
- **Git manager**: init, status, commit, diff, branch, checkout, remote, pull, push, clone, dan token Git yang
  disimpan terenkripsi di server.
- **Database manager SQLite**: buat DB, skema, query mode baca/tulis, ekspor CSV, dan konfirmasi untuk operasi destruktif.
- **HTTP client / API tester**: header, query, dan body json/form/raw, plus koleksi tersimpan. Ada perlindungan anti-SSRF.
- **System monitor**: CPU per core, RAM, disk, suhu, jaringan, job aktif, versi compiler, dan proses teratas.
- **Backup & restore** terverifikasi (otomatis harian, retensi bisa diatur).

### AI
- **AI Chat** dengan model lokal (llama-server) atau online (API kompatibel OpenAI): streaming, "Berpikir…", dan riwayat.
  Jawaban dibuat di server: tetap selesai & tersimpan walau aplikasi ditutup atau HP mati, dan tampil lagi saat dibuka.
  Kamu bisa menyertakan file yang sedang dibuka. Perubahan kode muncul sebagai kartu diff **Terapkan / Tolak / Batalkan**.
- **AI Agent Tasks**: beri tugas seperti "buat halaman login dan pastikan jalan". Agen memeriksa proyek, membuat rencana,
  mengusulkan perubahan (risiko LOW/MEDIUM/HIGH), menginstal dependensi, menjalankan build/test di sandbox, memperbaiki
  bila gagal, lalu membuat laporan. Agen punya peran Perencana, Pelaksana, dan Peninjau, dan modelnya bisa berbeda per peran.
- **AI Pengaturan**: kelola koneksi, muat/bongkar model, **profil model** dan **Uji Model** (kalibrasi otomatis parameter
  yang paling cocok untuk tiap model).
- **Konteks model**: ukuran konteks bawaan & per model diatur dari APK (disimpan sebagai preset llama-server, dimuat
  ulang tanpa restart).
- **Lepas semua model dari RAM**: versi aman melewati model yang sedang dipakai; **Paksa lepas** untuk Pi yang macet —
  task AI Agent dijeda dari checkpoint (lanjutkan kapan saja), Uji Model dihentikan, semua model dibongkar.
- **AI Agent tahan banting**: batas langkah per task diatur dari APK, jeda langsung berhenti dan aman dilanjutkan,
  konteks model otomatis dipadatkan bila penuh, cek otomatis file kode (sintaks & fungsi ganda) setelah ditulis, dan
  task tidak bisa "selesai" bila kodenya masih rusak.

### Akun & tampilan
- **Beranda gaya launcher Android** (1.24.0): grid ikon per kelompok (Workspace, Development, AI, Project Tools,
  Sistem) dengan cari menu, kartu status server, dock pintasan (Editor, Terminal, AI Chat, AI Agent), dan **panel
  cepat** (tarik header ke bawah / tombol ▼): status server & model AI, beban CPU/RAM, proses berjalan + Hentikan.
  Warna ikon bisa **Warna-warni** atau **Ikut tema** (Pengaturan › Tampilan).
- **Akun tertaut GitHub / Google**: email profil hanya dari akun tertaut (email aktif, ✓ terverifikasi); GitHub
  sekaligus memberi izin push repo dan commit tercatat atas namamu ([detail](#akun-tertaut-github--google)).
- **Profil pengguna**: foto profil, nama tampilan, email, bio, dan ganti sandi sendiri. Profil aktif tampil di Beranda
  dan Dashboard.
- **Kelola pengguna** (admin): tambah akun, ubah peran, reset sandi, nonaktifkan, dan hapus akun (proyeknya dipindah ke admin utama).
- **Izin per kelompok**: menu dan tombol yang tidak boleh dipakai sebuah peran **disembunyikan** di aplikasi (bukan
  sekadar ditolak server), jadi tiap pengguna hanya melihat yang bisa ia gunakan.
- **Admin utama terkunci**: akun pemulihan yang tidak bisa dihapus atau diubah dari aplikasi ([detail](#akun-profil--admin-utama)).
- **Tema aplikasi**: mode Ikuti sistem / Gelap / Terang, 11 warna aksen (termasuk Dinamis dari wallpaper, Android 12+),
  **7 warna latar tampilan** (Netral, Ikut aksen, Biru malam, Hijau hutan, Ungu anggur, Sepia, Abu batu), dan hitam pekat AMOLED.
- **Pembaruan otomatis**: aplikasi mengecek APK baru di GitHub Releases, lalu mengunduh dan memasangnya
  (tanda tangan diverifikasi).
- **Mode offline jujur**: bila server tidak terjangkau, muncul banner OFFLINE. Aplikasi tidak menampilkan data palsu.

---

## Persyaratan
**Server: Linux apa saja (Raspberry Pi 3/4/5, PC, VPS; ARM64 atau x86_64)**
- Debian/Ubuntu/Raspberry Pi OS, Python ≥ 3.10. Batas sumber daya **menyesuaikan RAM & CPU otomatis**:

  | RAM | Job bersamaan | Batas RAM per program | Terminal | Contoh |
  |---|---|---|---|---|
  | < 2 GB | 1 | 25% RAM (Pi 3: ±238 MB) | 2 | Pi 3 B+ (diuji) |
  | 2–8 GB | 2 | 1024 MB | 4 | Pi 4/5 4–8 GB |
  | ≥ 8 GB | 2–4 | 1024 MB | 6 | Pi 5 16 GB, PC |

  Nilai bisa ditimpa di `coding_server.env` (`CS_MAX_CONCURRENT_JOBS`, `CS_MEMORY_LIMIT_MB`, ...).
  Kompilasi (go build, g++, rustc, ...) mendapat batas RAM sendiri: setengah RAM mesin, maks. 1024 MB (Pi 3: ±477 MB),
  dan di mesin < 2 GB Go dikompilasi tanpa paralel (1.25.0).
- Paket wajib: `git bubblewrap curl python3-venv` (installer menawarkan memasangnya bila ada sudo).
- Bahasa pemrograman **dipilih sendiri**: dari aplikasi (Monitor › Bahasa pemrograman) atau saat instalasi.
  Node.js, TypeScript, Go, Rust, Java (JDK 21), .NET 8, PHP, Dart, dan Zig dipasang tanpa sudo ke `~/.local/opt`
  dan bisa dihapus lagi; Lua 5.4 dan Ruby dikompilasi dari sumber resmi (butuh `gcc make`, juga tanpa sudo);
  C/C++ dan Perl lewat apt (`gcc g++ make cmake`, `perl` — biasanya sudah ada).
- Debugger opsional: Python memakai `debugpy` (ikut terpasang di venv server); C/C++/Rust butuh `gdb` ≥ 14
  (`sudo apt install gdb`). Ruby dengan modul yaml (untuk ruby-lsp) butuh `libyaml-dev` sebelum Ruby dipasang.
- AI opsional: **offline** (`llama-server` di mesin ini atau mesin lain di LAN/Tailscale) atau **online**
  (OpenAI, OpenRouter, Groq, DeepSeek, Anthropic, Gemini, custom). Model lokal butuh RAM besar; di mesin kecil
  arahkan ke llama-server di mesin lain atau pakai penyedia online.

**HP**
- Android 8.0 (API 26) atau lebih baru, di jaringan yang sama dengan server (atau lewat VPN seperti Tailscale/WireGuard).

---

## Instalasi
```bash
sudo apt install -y git bubblewrap curl python3-venv     # minimal
git clone https://github.com/MiftahulKhoiri/Coding_server.git ~/Coding_server
cd ~/Coding_server
./scripts/install.sh            # interaktif: tanya mode, AI, dan bahasa
```
Installer akan:
1. Memeriksa OS, arsitektur, RAM/CPU (menampilkan profil sumber daya otomatis), Python, dan paket.
2. Membuat virtualenv `.venv`, memasang dependensi Python, dan `deployment/configuration/coding_server.env`.
3. Menanyakan **mode instalasi**:
   - **Permanen**: server jalan sendiri setiap boot dan restart otomatis bila crash
     (systemd bila ada sudo → systemd `--user` bila *linger* aktif → cron `@reboot`);
   - **Manual**: server hanya jalan bila kamu menjalankan `./scripts/start.sh`.
4. Menanyakan **AI**: offline (URL llama-server; mode router dideteksi otomatis), online (penyedia + API key),
   atau nanti dari aplikasi.
5. Menanyakan **bahasa** yang mau dipasang sekarang (boleh dikosongkan, pasang nanti dari aplikasi), lalu alat
   editor opsional (LSP & formatter).
6. Menguji setiap engine, menjalankan server, dan menampilkan **sandi admin utama**.

Tanpa pertanyaan (otomatis), contoh:
```bash
./scripts/install.sh --permanent --ai online --ai-provider openrouter --ai-key sk-... --runtimes javascript,go -y
./scripts/install.sh --manual --ai local --ai-url http://192.168.1.10:8080 --runtimes none -y
./scripts/install.sh --help     # semua opsi
```

Sesudah instalasi:
```bash
./scripts/start.sh | stop.sh | status.sh  # jalankan / hentikan / status (mode manual maupun permanen)
./scripts/autostart.sh on | off | status  # ganti mode permanen <-> manual kapan saja
.venv/bin/python -m backend.services.runtime_service list            # bahasa terpasang / belum
.venv/bin/python -m backend.services.runtime_service install go php  # pasang dari terminal
curl http://127.0.0.1:8800/api/v1/system/health
```

---

## Akun, profil & admin utama
**Admin utama (root)** adalah akun `admin` yang dibuat saat instalasi. Akun ini adalah **akun pemulihan**:
- tidak bisa dihapus, dinonaktifkan, atau diubah perannya, oleh siapa pun;
- **sandinya tidak bisa diubah dari aplikasi**. Sumbernya selalu di server, dan disinkronkan setiap server start:
  1. `CS_ADMIN_PASSWORD` di `deployment/configuration/coding_server.env`, atau bila kosong
  2. `workspace/metadata/initial_admin_password.txt` (dibuat acak saat instalasi, **jangan dihapus**);
- hanya admin utama yang boleh membuat, mengubah, atau menghapus akun lain berperan Admin.

Kelola sandi admin utama dari Pi:
```bash
./scripts/admin_password.sh            # tampilkan username & sandi
./scripts/admin_password.sh --set      # ganti (diketik, tidak tampil)
./scripts/admin_password.sh --random   # buat sandi acak baru
```

**Alur yang disarankan**
1. Login di APK dengan akun `admin`.
2. **Pengaturan → Pengguna → ➕**: buat profil harianmu (mis. peran Developer), lalu login dengan akun itu.
3. **Pengaturan → Akun & profil → Ubah profil**: pasang foto profil, nama tampilan, email, dan bio.
4. Bila sandi akun mana pun lupa, login sebagai `admin` lalu buka **Pengguna → ⋮ → Reset sandi**.

### Akun tertaut (GitHub & Google)
Email profil harus **email aktif**: dipilih dari email terverifikasi akun GitHub/Google yang ditautkan.

**Sekali saja (admin utama)** — Pengaturan → Akun tertaut → **Atur Client ID GitHub/Google**:
1. **GitHub**: github.com → Settings → Developer settings → OAuth Apps → *New OAuth App* (Homepage & callback URL
   boleh `http://localhost`) → centang **Enable Device Flow** → salin *Client ID*.
2. **Google**: console.cloud.google.com → APIs & Services → Credentials → *Create OAuth client ID* → jenis
   **TVs and Limited Input devices** → salin *Client ID* & *Client secret* (layar persetujuan OAuth harus dibuat dulu).

Bisa juga lewat `.env`: `CS_GITHUB_CLIENT_ID`, `CS_GOOGLE_CLIENT_ID`, `CS_GOOGLE_CLIENT_SECRET`.

**Setiap pengguna** — Pengaturan → Akun tertaut → **Tautkan** → **Salin kode & buka GitHub/Google** → tempel kode →
setujui → kembali ke aplikasi. Tidak perlu domain publik/HTTPS (OAuth *device flow*); sandi GitHub/Google tidak
pernah melewati server. Centang **Izinkan push** (GitHub) agar Git Manager bisa push tanpa token manual.

**Peran & izin**

| Peran | Hak | Yang tidak tampil di aplikasi |
|---|---|---|
| **Admin utama (root)** | semua, termasuk backup/restore, proses server & audit, kelola admin | – |
| Admin | semua proyek, kelola pengguna non-admin, pengaturan AI (model, konteks, lepas model, Uji Model, profil) | Backup, daftar proses server |
| Developer | proyek sendiri: baca, tulis, hapus, jalankan, build, terminal, AI Chat & AI Agent | Kelola pengguna, pengaturan AI Pengaturan (hanya Ringkasan), backup |
| Runner | baca, jalankan, build | + Terminal, Git, tombol tulis/hapus/simpan/file baru |
| Viewer | hanya melihat | + AI Chat, AI Agent, HTTP Client, tombol Jalankan/Build/Instal |
| AI | peran internal agen (baca, tulis, jalankan, build; tanpa terminal/hapus/admin) | – |

Izin di server: `read write delete execute build terminal` + `admin` (lihat semua proyek), `users` (kelola pengguna),
`ai_manage` (pengaturan AI), `system` (khusus root). Hak tambahan `admin`/`users` hanya bisa diberikan admin utama.
Setiap pengguna hanya melihat proyek miliknya sendiri, kecuali admin. Disarankan memakai akun **Developer** untuk
kerja harian dan `admin` hanya untuk pemulihan.

---

## Menghubungkan aplikasi Android
1. Unduh **CodingServer.apk** dari
   [GitHub Releases → android-latest](https://github.com/MiftahulKhoiri/Coding_server/releases/tag/android-latest)
   lalu pasang (izinkan "instal dari sumber ini").
2. Buka aplikasi → **Tambah server** → isi `IP-PI:8800` (lihat IP dengan `hostname -I`) → **Tes koneksi** → **Hubungkan**.
3. Login. Dashboard menampilkan profil aktif, status server, sumber daya, aktivitas, dan proyek terbaru.
4. Pembaruan berikutnya datang otomatis: banner biru muncul saat ada APK baru (dibuat CI setiap push ke `main`).

> APK resmi ditandatangani oleh CI. Bila muncul pesan "tanda tangan beda", hapus aplikasi lama sekali lalu pasang dari Releases.

---

## Cara pakai sehari-hari
| Tujuan | Langkah di aplikasi |
|---|---|
| Buat proyek | Proyek → ➕ → pilih template bahasa (atau clone dari Git) |
| Tulis & jalankan | Explorer → buka file → ▶ Jalankan / 🔨 Build; output real-time di layar Output (stdin, Stop, error bisa diklik) |
| Buka file cepat | Code Editor → ikon 🔍📄 → ketik sebagian nama file |
| Rapikan kode | Code Editor → ⋮ → **Format kode** |
| Ganti nama fungsi/variabel | taruh kursor di nama → ⋮ → **Ganti nama simbol…** (semua file ikut diganti) |
| Cari pemakaian | kursor di nama → ⋮ → **Cari semua referensi** |
| Cari & ganti di proyek | Code Editor → ⋮ → **Cari & ganti di proyek…** |
| Lihat error | ketuk ⛔/⚠ di toolbar editor → pilih baris |
| Fungsi/kelas di file | ⋮ → **Outline**, atau ketuk baris "ƒ …" di bawah toolbar |
| Template kode | ketik awalan (mis. `main`, `for`, `ifmain`, `html5`) lalu pilih dari saran, atau ⋮ → **Sisipkan snippet…** |
| Pasang library | Explorer → ⬇ **Instal dependensi** (baca `requirements.txt`, `package.json`, `go.mod`, `composer.json`, atau ketik nama paket) |
| Terminal | menu Terminal → sesi baru (shell di sandbox proyek), atau Explorer → ⋮ folder → **Buka di terminal** |
| Pasang library dari terminal | `deps` (semua dependensi folder ini) · `pip install x` (otomatis ke `.venv` proyek) · `npm install x` · `go get x` |
| Git | proyek hasil clone GitHub: ikon **⟳ Git** di toolbar Explorer → **Simpan & Push** (commit + push sekali ketuk), Pull, Diff, Riwayat. Menu Git lengkap untuk branch/remote. Token: tautkan GitHub (izinkan push) atau tombol "Token Git" |
| Database | menu Database → pilih/buat DB → query |
| Uji API | menu HTTP Client |
| Ubah tampilan | Pengaturan → **Warna** (tema aplikasi) · **Font** (huruf & ukuran teks tampilan aplikasi) |
| Atur editor | Code Editor → ⋮ → **Pengaturan editor** (jenis & ukuran huruf, LSP, ketuk = keyboard, tombol ekstra, simpan otomatis, word wrap, tab, **warna**: editor gelap & preset) · Terminal → ⚙ (huruf, tema, kursor) |
| Atur terminal | Terminal → ⚙ (jenis & ukuran huruf, tema, kursor, tombol) |
| Foto & latar profil | Pengaturan → Profil → **Ubah profil** (foto, latar di belakang foto); ketuk foto = tampilan penuh |
| Backup | Server Monitor → Backup server (admin utama) |
| Pi macet karena model AI | AI Pengaturan → AI Agent → ⛔ **Paksa lepas** → lanjutkan task agent nanti dengan **Lanjutkan** |

Ekstensi yang dikenali: `.py .js .mjs .php .go .c .cpp .cc .java .cs .sql .html .css .sh`. Detail ada di
[docs/EXECUTION_ENGINE.md](docs/EXECUTION_ENGINE.md).

---

## AI: chat, model lokal & AI Agent
**Menyiapkan model lokal** (llama.cpp mode router di Pi — banyak model `.gguf` dalam satu folder):
```bash
~/llama.cpp/build/bin/llama-server --models-preset ~/models/coding_server_presets.ini \
  --models-dir ~/models --no-models-autoload --jinja --host 0.0.0.0 --port 8080
```
Jangan memberi `-c`/`--ctx-size` di perintah ini: konteks diatur dari APK (**AI Pengaturan → AI Agent → Konteks model**) lewat
file preset. Bila service lama masih memakai `-c`, aplikasi menampilkan perintah `sudo` sekali-jalan untuk
memperbaikinya.

Di APK: **AI Pengaturan → Lokal → tambah koneksi** `http://127.0.0.1:8080` → pilih model → **Terapkan**. Model online
(API kompatibel OpenAI) juga bisa ditambahkan beserta API key-nya (disimpan terenkripsi di server).

**Saran model**: di Pi 5 16 GB, satu model untuk semua peran agent (mis. Qwen3.5-9B atau Qwen2.5-Coder-7B) dengan
konteks 16K lebih stabil daripada beberapa model yang bergantian dimuat.

**AI Agent** (menu AI Agent):
1. Pilih proyek, lalu tulis tugasnya. Contoh: *"buat dashboard dengan halaman login lengkap memakai Flask"*.
2. Agen bekerja dalam tahap PLANNING → INSPECTING → EXECUTING → BUILDING/TESTING → REVIEWING.
3. Perubahan file menjadi **proposal**. Mode izin: *manual* (kamu menyetujui setiap proposal), *otomatis*
   (LOW/MEDIUM langsung diterapkan), atau *penuh* (semua diterapkan, tetap tercatat dan bisa dibatalkan).
4. Library dipasang agen lewat tool `install_deps`, tidak lewat skrip installer.
5. Laporan akhir memisahkan **hasil terverifikasi server** (exit code build/test) dari **ringkasan AI**.

Task tersimpan di database dengan checkpoint. **Jeda** langsung berhenti (juga saat model sedang berpikir) dan
**Lanjutkan** mengulang langkah terakhir dari checkpoint tanpa merusak file. Bila langkah habis, **Ulangi** memberi
tambahan langkah. Bila server restart, task dijeda dan bisa dilanjutkan. Proses agen juga bisa dipantau dari
notifikasi Android. Model lokal kecil di Pi cukup lambat (±1–5 token/detik), jadi task besar bisa memakan
puluhan menit. Detail ada di [docs/AI_AGENT.md](docs/AI_AGENT.md).

**Konteks asli (layar Live → "Membaca konteks")**: saat model membaca prompt, layar Live menampilkan pesan yang
BENAR-BENAR dikirim ke model (utuh, satu lembar per pesan: System + prompt peran, Tugas, Hasil tool · run_file,
Jawaban model, …) beserta model, peran, temperature, max_tokens dan perkiraan token. Pesan yang dipangkas atau
dibuang pemangkasan riwayat ditandai. Tombol **Lihat konteks** membuka konteks panggilan terakhir layar penuh
(bisa digulir & disalin) walau tahapnya sudah lewat. Berlaku untuk AI Agent, Uji Model, dan AI Chat. API:
`GET /api/v1/agent/tasks/{id}/context`, `GET /api/v1/ai/bench/{id}/context`, `GET /api/v1/ai/conversations/{id}/context`
(disimpan di memori server: konteks panggilan terakhir per task/uji/percakapan sejak server dimulai).

---


### Ganti model online otomatis saat kuota habis
AI Pengaturan → AI Agent → **🔁 Ganti model online saat kuota habis**: nyalakan, lalu susun urutan model cadangan
(hanya koneksi **online**, mis. Groq → Gemini → OpenRouter). Bila model online yang dipakai kehabisan kuota/token
gratis (HTTP 429/402, pesan *quota*/*credits*), model itu diistirahatkan dan pekerjaan yang sama langsung
dilanjutkan model berikutnya — tanpa menunggu lama:

- **AI Chat**: jawaban yang belum mulai diulang di model cadangan; yang terputus di tengah dilanjutkan dari titik terakhir.
- **AI Agent**: langkah yang gagal diulang dengan model cadangan memakai riwayat task yang sama (event `model_switch`).
- Kuota harian/kredit diistirahatkan 1 jam, batas per menit sesuai waktu tunggu dari penyedia; langkah berikutnya
  langsung melewati model yang masih habis. **Coba lagi semua** menghapus status itu.
- Model lokal (llama-server) tidak pernah diganti. API: `GET`/`PUT /api/v1/ai/fallback`, `POST /api/v1/ai/fallback/reset`.

## Sandbox & instal dependensi
Program pengguna, terminal, Git, dan LSP berjalan di **bubblewrap**:
- `/usr` dan `/etc` read-only, `$HOME` dan `/tmp` berupa tmpfs kosong (kunci SSH dan token di Pi tidak terlihat);
- hanya folder proyek dan cache server yang bisa ditulis;
- namespace terpisah (user, pid, ipc, uts, net), proses mati bersama induknya;
- **tanpa jaringan** untuk program biasa (`CS_SANDBOX_NETWORK=false`).

Karena program biasa tanpa jaringan, perintah `pip install` di dalam program **pasti gagal**. Untuk memasang paket,
gunakan fitur **Instal dependensi** (`POST /api/v1/execution/install`, tombol ⬇, atau tool agen `install_deps`):

| Proyek | Perintah yang disusun server |
|---|---|
| `requirements.txt` / `pyproject.toml` | `python3 -m venv .venv` → `.venv/bin/python -m pip install -r requirements.txt` |
| `package.json` | `npm install --no-audit --no-fund` |
| `go.mod` | `go mod download` |
| `composer.json` | `composer install` |

- Hanya langkah instal yang mendapat internet (`CS_INSTALL_NETWORK=true`). Langkah ini tetap di sandbox dan tetap
  hanya bisa menulis ke folder proyek.
- Perintahnya **disusun server**, dan nama paket divalidasi (tidak bisa disisipi opsi seperti `--index-url` atau path).
- Setelah `.venv` ada, ▶ Jalankan dan uji Python **otomatis memakai `.venv` proyek**.

### Mengatur sandbox dari aplikasi (khusus admin utama)
Pengaturan → **6 · Sandbox & eksekusi** hanya muncul untuk akun admin utama (root; hak `system`), dan server juga
menolak akun lain (`403`). Yang bisa diubah: batas waktu program/build/instal, batas RAM per program, serta internet
untuk program, instal dependensi, dan terminal. Perubahan **berlaku langsung tanpa restart**, disimpan di
`workspace/metadata/runtime_settings.json` (menimpa `coding_server.env`, tetap dipakai setelah restart), dan dicatat
di audit log. **Kembalikan bawaan** menghapus file itu. Mematikan sandbox (`CS_SANDBOX=none`) sengaja tidak bisa dari
aplikasi. API: `GET`/`PUT /api/v1/system/sandbox`, `POST /api/v1/system/sandbox/reset`.

### Membuka server web dari sandbox (Flask, FastAPI, http.server, …)
Karena sandbox tanpa jaringan, `app.run(host="0.0.0.0", port=5000)` hanya hidup **di dalam** sandbox:
`http://<IP-Pi>:5000` tidak bisa dibuka (Flask hanya menampilkan `127.0.0.1`). Cara membukanya:

1. Jalankan file server-nya dengan ▶ seperti biasa.
2. Begitu program membuka port, layar **Build Output** menampilkan tombol **Buka web :5000** (satu tombol per port).
3. Ketuk tombolnya: browser HP membuka aplikasi di `http://<IP-Pi>:8801/` (origin pratinjau, port `CS_PREVIEW_PORT`).

Cara kerjanya: program dibungkus jembatan kecil (`backend/core/port_bridge.py`) yang meneruskan port LISTEN di
sandbox ke Unix socket; origin pratinjau menjadi reverse proxy ke socket itu. Program **tetap tanpa internet/LAN**,
tautan memakai token milik pemilik job (berlaku 1 jam) dan otomatis mati saat program berhenti. API:
`GET /api/v1/execution/{id}/web` (port terbuka) dan `POST /api/v1/execution/{id}/web?port=5000` (buat URL).

- Server ikut dihentikan saat `CS_RUN_TIMEOUT` (bawaan 60 dtk) habis. Untuk uji lebih lama, isi **timeout** di
  run profile (maks. 10× `CS_RUN_TIMEOUT`) atau naikkan batas waktu program di Pengaturan → Sandbox & eksekusi.
- Aplikasi dilayani di root origin pratinjau, jadi path absolut (`/static/…`, redirect ke `/login`) tetap jalan.
  WebSocket (mis. hot reload Vite) belum diteruskan.
- Bila `CS_SANDBOX_NETWORK=true` atau `CS_SANDBOX=none`, program memakai jaringan host: buka langsung `http://<IP-Pi>:<port>`.

Bila kernel tidak mendukung user namespace, server **menolak** menjalankan kode (`503 sandbox_unavailable`).
Mode tanpa sandbox hanya bisa dipilih eksplisit (`CS_SANDBOX=none`, tidak disarankan).

---

## Konfigurasi
Semua kunci ada di `deployment/configuration/coding_server.env`
(contoh lengkap: [`coding_server.env.example`](deployment/configuration/coding_server.env.example)).
Setelah mengubah file ini, jalankan `./scripts/restart.sh`.

| Kunci | Bawaan | Keterangan |
|---|---|---|
| `CS_HOST` / `CS_PORT` | `0.0.0.0` / `8800` | alamat server |
| `CS_PREVIEW_PORT` | `CS_PORT`+1 (`8801`) | pratinjau HTML di origin terpisah (halaman pengguna tidak satu origin dengan API); `0` = layani di origin API. Bila memakai reverse proxy/firewall, buka juga port ini |
| `CS_ADMIN_USERNAME` / `CS_ADMIN_PASSWORD` | `admin` / kosong | admin utama; sandi kosong = dari `initial_admin_password.txt` |
| `CS_ACCESS_TOKEN_MINUTES` / `CS_REFRESH_TOKEN_DAYS` | 720 / 30 | masa berlaku token |
| `CS_MAX_CONCURRENT_JOBS` / `CS_MAX_QUEUED_JOBS` | 2 / 20 | antrean eksekusi |
| `CS_RUN_TIMEOUT` / `CS_BUILD_TIMEOUT` | 60 / 300 dtk | batas waktu run/build |
| `CS_MEMORY_LIMIT_MB` / `CS_MIN_FREE_MEMORY_MB` | 1024 / 512 | batas RAM per job / RAM bebas minimum |
| `CS_SANDBOX` | `auto` | `auto` · `bwrap` · `none` |
| `CS_SANDBOX_NETWORK` | `false` | internet untuk program pengguna |
| `CS_INSTALL_NETWORK` / `CS_INSTALL_TIMEOUT` | `true` / 900 | internet & batas waktu untuk instal dependensi |
| `CS_TERMINAL_NETWORK` | `false` (file contoh: `true`) | internet di terminal |
| `CS_API_DOCS` | `false` | buka `/docs`, `/redoc`, `/openapi.json` (tanpa login) |
| `CS_WEB_PROXY_MAX_BODY_MB` | `25` | batas data yang diteruskan **Buka web** |
| `CS_MAX_UPLOAD_MB` / `CS_MAX_ZIP_MB` | 200 / 1024 | batas satu file unggahan dari HP / isi satu ZIP unduhan |
| `CS_HTTP_ALLOW_PRIVATE` | `false` | HTTP client boleh ke IP lokal (192.168.x.x) |
| `CS_BACKUP_RETENTION` | 7 | jumlah backup harian yang disimpan |
| `CS_AI_BASE_URL` / `CS_AI_MODEL` | – | koneksi AI awal (opsional, bisa diatur dari APK) |
| `CS_AGENT_MAX_STEPS` / `CS_AGENT_TASK_TIMEOUT` | 100 / 21600 dtk | batas atas langkah per task (nilai bawaan diatur di APK) & waktu agen (6 jam) |
| `CS_LLAMA_PRESETS_FILE` | `~/models/coding_server_presets.ini` | file preset konteks llama-server yang ditulis dari APK |

---

## Mengelola server
```bash
./scripts/start.sh | stop.sh | restart.sh | status.sh    # kontrol service
./scripts/admin_password.sh [--set|--random]             # sandi admin utama
.venv/bin/python scripts/backup.py create|list|verify|restore NAMA
./scripts/install_runtimes.sh                            # pasang/ulang .NET, PHP, clangd, pyright
```
**Update server**
```bash
cd ~/Coding_server && git pull && .venv/bin/pip install -r requirements.txt && ./scripts/restart.sh
```
Migrasi database berjalan otomatis saat start (idempoten).

**Uninstall**
```bash
./scripts/uninstall.sh              # hapus service, autostart, proses, venv, log, cache; DATA dipertahankan
./scripts/uninstall.sh --purge      # + hapus data (backup akhir dibuat dulu di ~)
./scripts/uninstall.sh --dry-run    # lihat apa yang akan dihapus
```
Opsi lain: `--remove-runtimes`, `--remove-repo`, dan `-y` (tanpa konfirmasi).

**Log**: `logs/server.log`, `logs/service.log`, dan `logs/audit.log` (login, eksekusi, perubahan pengguna, dsb).

---

## Struktur proyek
```
Coding_server/
├── backend/                 FastAPI
│   ├── api/                 router REST & WebSocket (auth, files, execution, agent, ai, git, …)
│   ├── services/            logika: auth, file, project, execution, deps_install, terminal, git, http,
│   │                        database, backup, monitor, ai, agent_service, agent_tools, model_bench, lsp, …
│   ├── engines/             BaseEngine + python, javascript, php, go, c, cpp, java, csharp, sql, web, shell
│   ├── core/                sandbox (bwrap), process_manager, job_queue, security, permissions, logging
│   ├── database/db.py       SQLite metadata (WAL) + migrasi ringan
│   ├── schemas/models.py    kontrak request/response (Pydantic)
│   └── tests/               pytest (auth, profil, file, engine, sandbox, install, AI, agent, keamanan)
├── android/                 aplikasi Android (Gradle, Kotlin, Compose)
│   └── app/src/main/java/id/codingserver/android/
│       ├── data/            api (Retrofit/WebSocket), settings (DataStore), update (pembaruan APK)
│       ├── ui/              dashboard, projects, editor, terminal, output, ai, agent, git, database,
│       │                    http, monitor, settings, theme, common
│       └── agent/           layanan notifikasi pemantau AI Agent
├── web_editor/              sumber CodeMirror 6 & xterm.js → dibundel ke aset Android (test/: uji Chromium headless)
├── model_profiles/          profil parameter per model AI (hasil Uji Model)
├── scripts/                 install, start/stop/restart/status, admin_password, backup, uninstall, runtime
├── deployment/              template systemd & contoh konfigurasi .env
├── docs/                    dokumentasi teknis
├── workspace/               (runtime) projects/, database/, metadata/, history/, cache/
├── logs/  backups/          (runtime)
└── .github/workflows/       backend.yml (pytest) · android.yml (build APK + GitHub Release)
```

---

## Pengembangan & pengujian
**Backend**
```bash
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/python -m pytest -q backend/tests          # di Pi: termasuk uji sandbox bwrap asli
CS_SANDBOX=none python -m pytest -q backend/tests    # mesin tanpa bwrap (uji sandbox dilewati)
```
Server dev: `.venv/bin/uvicorn backend.main:app --reload --port 8800`.

**Android** (build lokal ARM64 di Pi):
```bash
cd android && echo "sdk.dir=$HOME/android-sdk" > local.properties
./gradlew -Pcodingserver.localArm64 -Pcodingserver.allowDebugSigning \
  -Pandroid.aapt2FromMavenOverride=$HOME/android-sdk/aapt2-arm64/aapt2 testDebugUnitTest assembleDebug
```
**Editor web (CodeMirror) — dibundel ke aset Android:**
```bash
cd web_editor && npm ci && npm run build && npm test   # uji API editor di Chromium headless
```

APK resmi (compileSdk 37.1, targetSdk 35, tanda tangan rilis) dibuat oleh GitHub Actions setiap push ke `main` lalu diterbitkan sebagai
`android-latest`. Detail ada di [docs/ANDROID.md](docs/ANDROID.md) dan [docs/TESTING.md](docs/TESTING.md).

---

## Keamanan
- Sandi di-hash dengan **scrypt**. Token JWT terdiri dari access token (12 jam) dan refresh token (30 hari,
  **sekali pakai**). Logout mencabut token.
- Rate limit login dan API, izin berbasis peran, dan isolasi proyek per pengguna.
- Sandbox bubblewrap untuk semua kode pengguna. Perintah sistem (uji, instal) disusun server, tidak pernah dari input mentah.
- Git: hooks dimatikan, hanya `https://`, token terenkripsi (Fernet) dan diberikan via `GIT_ASKPASS`.
- HTTP client anti-SSRF: menolak loopback, metadata cloud, dan jaringan privat, dicek ulang saat koneksi dan redirect.
- AI tidak pernah punya hak melebihi pemiliknya. Perubahan AI berupa proposal yang tercatat dan bisa dibatalkan.
- Audit log untuk aksi penting. Token dan sandi disensor dari log.
- Android: token disimpan di EncryptedSharedPreferences (Android Keystore). APK update diverifikasi SHA-256 dan
  tanda tangannya.

> Server memakai HTTP biasa untuk jaringan rumah. **Jangan buka port 8800 (dan 8801 pratinjau) ke internet.** Untuk akses dari luar, gunakan
> VPN (Tailscale/WireGuard) atau reverse proxy HTTPS. Detail ada di [docs/SECURITY.md](docs/SECURITY.md).

---

## Troubleshooting
| Gejala | Solusi |
|---|---|
| APK "Server tidak bisa dihubungi" | `./scripts/status.sh`; cek IP (`hostname -I`), HP & Pi satu jaringan, port 8800 |
| Lupa sandi admin utama | `./scripts/admin_password.sh` (tampilkan) / `--set` (ganti) |
| Lupa sandi akun lain | login sebagai admin utama → Pengaturan → Pengguna → ⋮ → Reset sandi |
| `pip install` gagal ("name resolution" / "externally-managed-environment") | pakai ⬇ Instal dependensi / tool `install_deps`; pastikan `CS_INSTALL_NETWORK=true` |
| `503 sandbox_unavailable` | pasang `bubblewrap`, pastikan user namespace aktif (`unshare -U true`) |
| Engine `NOT_INSTALLED` | pasang paketnya (`sudo apt install …` / `scripts/install_runtimes.sh`) → Monitor → Periksa ulang |
| Job ditolak `low_memory` / `queue_full` | tunggu job lain, bongkar model AI, atau naikkan batas di `.env` |
| Program `TIMEOUT` | naikkan `CS_RUN_TIMEOUT` atau timeout di request |
| Web Flask/FastAPI di `127.0.0.1:5000` tidak bisa dibuka | ketuk **Buka web :5000** di Build Output (lihat *Membuka server web dari sandbox*) |
| APK tidak mau update ("tanda tangan beda") | hapus aplikasi sekali, pasang APK dari Releases |
| Agen AI sangat lambat | wajar untuk model lokal di Pi; pakai model lebih kecil atau model online untuk peran Perencana |
| Pi macet / RAM penuh saat agen berjalan | AI Pengaturan → AI Agent → ⛔ Paksa lepas; kurangi "Model lokal termuat bersamaan" ke 1 |
| Agen gagal "konteks terlampaui" | naikkan konteks di AI Pengaturan → AI Agent → Konteks model (mis. 16K); jalankan perintah sudo yang ditampilkan bila diminta |
| Menu tidak ada (mis. Terminal, Backup) | peran akun tidak punya izinnya — minta admin mengubah peran |
| Autocomplete/error editor tidak muncul | ⋮ → Aktifkan language server; proyek harus terbuka; cek `GET /api/v1/lsp/status`; jalankan `scripts/install_runtimes.sh` |
| "Format kode" gagal | pesan menunjukkan error sintaks dari formatter; perbaiki kodenya dulu. Formatter hilang → `scripts/install_runtimes.sh` |
| Ganti nama C/C++ tidak mengubah semua file | file di luar proyek (header sistem) tidak pernah diubah; proyek > 60 file C/C++ hanya 60 pertama yang dianalisis |

Selengkapnya ada di [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md).

---

## Dokumentasi lengkap
| Dokumen | Isi |
|---|---|
| [ARCHITECTURE](docs/ARCHITECTURE.md) | lapisan, alur eksekusi, keputusan teknis |
| [INSTALLATION](docs/INSTALLATION.md) | instalasi rinci, autostart, login pertama |
| [BACKEND](docs/BACKEND.md) · [API_REFERENCE](docs/API_REFERENCE.md) | layanan backend & seluruh endpoint |
| [ANDROID](docs/ANDROID.md) | halaman aplikasi, build, rilis, penandatanganan |
| [EXECUTION_ENGINE](docs/EXECUTION_ENGINE.md) · [TERMINAL](docs/TERMINAL.md) | engine bahasa & terminal |
| [AI_AGENT](docs/AI_AGENT.md) | alur agen, tool, persetujuan, laporan |
| [DATABASE](docs/DATABASE.md) · [GIT](docs/GIT.md) | database manager & Git manager |
| [SECURITY](docs/SECURITY.md) · [SECURITY_REVIEW](docs/SECURITY_REVIEW.md) | kontrol keamanan & tinjauan |
| [TESTING](docs/TESTING.md) · [TROUBLESHOOTING](docs/TROUBLESHOOTING.md) | pengujian & pemecahan masalah |
| [CHANGELOG](docs/CHANGELOG.md) · [ROADMAP](docs/ROADMAP.md) · [PROJECT_STATUS](PROJECT_STATUS.md) | riwayat, rencana, status |
