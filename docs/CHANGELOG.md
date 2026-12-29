# Changelog

## 1.31.0 — 2026-12-29
AI Agent dapat **mode Analisis** (baca saja): backend. **Server perlu diperbarui** (migrasi DB kecil: kolom
`agent_tasks.mode`, SCHEMA_VERSION 4). Belum ada perubahan tampilan APK — layar hasil Analisis menyusul setelah
redesign tampilan tahap 2.

### Mode Analisis (riset kode, tanpa mengubah file)
- Task agent kini punya **mode**: `kode` (seperti biasa) atau `analisis` (baca saja). `AgentTaskCreate.mode`
  diteruskan ke pembuatan task; `analisis` memaksa auto-apply mati.
- **Gerbang baca-saja**: di mode analisis hak agent dibatasi `read` saja sehingga tool tulis/eksekusi tidak tersedia
  (gerbang di luar prompt — model tidak bisa mengubah kode walau mencoba). Tool difilter per-mode.
- Agent memakai peran & prompt sistem **Peneliti**, lalu menghasilkan laporan terstruktur lewat `finish_analysis`:
  `report.analysis = {architecture, findings[], summary}`. Tiap temuan: `kind` (bug|pengembangan), `file`, `line`,
  `severity`/`effort`, `description`, `suggestion`.
- Diuji dengan model lokal nyata (Qwen2.5-Coder-7B di llama-server Pi 5): alur baca-saja → `finish_analysis` berjalan,
  tanpa proposal perubahan file.

## 1.30.0 — 2026-12-29
Tiga perbaikan besar aplikasi digabung: transfer file HP↔server, tata ulang tampilan tahap 1, dan animasi berpikir baru.
**Server perlu diperbarui** (endpoint transfer file baru di backend). Aplikasi juga perlu diperbarui.

### Transfer file HP ↔ server (unggah & unduh)
- Backend: endpoint `POST /files/upload` (body mentah, bukan multipart), `GET /files/download` (biner utuh, dukung
  Range), `GET /files/download-zip` (folder atau seluruh proyek sebagai ZIP dibuat sambil dikirim).
- Hemat RAM untuk Pi 3 (1 GB): isi file tidak pernah ditampung di memori — unggahan ditulis per blok ke file sementara,
  ZIP dibuat streaming. Batas `CS_MAX_UPLOAD_MB` (200) & `CS_MAX_ZIP_MB` (1024); sisa disk dijaga.
- Keamanan: nama file klien tidak dipercaya (ambil nama dasar, tolak karakter kontrol & nama terlalu panjang), semua
  path lewat anti-traversal/symlink, unggah ke dalam `.git` ditolak. Konflik nama: error / rename / overwrite
  (versi lama masuk riwayat). Perbaikan: pemulihan file biner dari riwayat kini pakai byte asli (tidak rusak).
- Aplikasi: unggah dari HP, unduh ke HP, terima file lewat "Bagikan", Explorer ditata ulang, dialog pilih folder tujuan.

### Tata ulang tampilan (tahap 1)
- Kit komponen bersama & skema warna satu aksen; bilah bawah tetap (Beranda, File, Editor, Terminal, AI) dengan beranda
  berkartu "Lanjutkan"; navigasi dirombak (`ui/nav/AppRoot`, `NavBars`, `NavLogic`).
- Server, Masuk, Ringkasan, Proyek, Git cepat, Monitor, dan Pengaturan (per kategori + pencarian) memakai kit baru.
- Rapi pada teks besar & layar 360dp.

### Animasi berpikir "hidup"
- Animasi berpikir ditulis ulang: mesin napas/impuls bersama, gaya "Karakter hidup" (robot dengan ekspresi), semua gaya
  diselaraskan. Poles setelah tinjauan visual: alis ramah, kata tidak bertumpuk, neuron merata, gelombang tidak mentok.

## 1.29.0 — 2026-12-15
Hasil uji AI Agent mandiri (Qwen3.5-9B di Pi 5, 110 menit, task tidak selesai): sebagian besar waktunya habis karena
server, bukan model. **Server dan aplikasi perlu diperbarui.**

### Agent lebih cepat di llama-server
- **Cache prompt bertahan antar langkah**: riwayat dipangkas dengan histeresis (mulai 85%, sampai 60% anggaran) dan
  dibekukan, tidak lagi dihitung ulang tiap langkah; anggaran mengikuti ukuran konteks server, bukan tetap 48 000 karakter.
- Instruksi peran pindah dari system prompt ke akhir riwayat: ganti Perencana/Pelaksana/Peninjau tidak memproses ulang semuanya.
- Slot llama-server tetap per task; info slot diperbarui berkala sehingga aman bila llama-server diganti ke `-np 1`.
- Templat Qwen3.5: jawaban lama dirender sama seperti saat dibuat, jadi tidak diproses ulang.
- **`update_plan` cukup mengirim perubahan** (`done`, `status`, `add`); sebelumnya ±42% token jawaban habis untuk menulis
  ulang seluruh rencana. Bentuk lama (`steps`) tetap diterima.

### Perbaikan
- Risiko: kata sensitif dicocokkan per kata nama path, jadi `tokenizer.py` tidak lagi HIGH dan menahan mode Otomatis.
- Pesan "SEARCH tidak ditemukan" menyebut baris yang menyimpang + cuplikan file bernomor.
- LSP Python/TypeScript jalan bila node dipasang di folder home (Pi 3); stderr LSP dicatat saat keluar sendiri.
- Statistik langkah: token baru, token cache, dan ukuran konteks dipisah; tok/dtk dihitung setelah token pertama.
- Log: `git/status` pada proyek tanpa Git tidak lagi memenuhi server.log.

### Aplikasi
- Live → Membaca konteks menampilkan **progres nyata** (persen, token, bagian dari cache).
- Live → Rencana menampilkan perubahan rencana di atas rencana tersimpan.
- Log agent menampilkan ukuran konteks + persen cache per langkah, dan catatan saat konteks dipangkas.
- Lihat konteks: tanda untuk pesan yang dipersingkat pada langkah sebelumnya.

## 1.28.2 — 2026-12-15
Perbaikan tampilan APK saja (**backend tidak berubah**; server tidak wajib diperbarui — Pengaturan akan menampilkan
server 1.28 · aplikasi 1.28 tanpa peringatan karena hanya beda patch). Versi dinaikkan agar nomor versi APK ikut naik.

### Gaya animasi "Gelembung pikiran" (layar Live → Berpikir)
- **Awan jauh lebih lebar**: ±90% lebar panggung dan ±46% tinggi area animasi, tetap berbentuk awan (tonjolan di atas &
  bawah), naik-turun pelan. Robot di kiri bawah dikecilkan (40 dp; 30 dp di pratinjau) dengan dua gelembung kecil ke awan.
- **Berisi teks pikiran**, bukan hanya 3 titik: "kalimat yang sedang dipikirkan" = ±300 karakter terakhir isi pikiran
  ASLI, dipotong di awal kalimat (atau awal kata dengan "…"), markdown/penanda daftar/backtick/link dibersihkan
  (`bubbleThought` / `cleanThought`). Sengaja berbeda dari panel ISI PIKIRAN (daftar catatan): awan = aliran kalimat
  terkini seperti "suara hati".
- **Teks berjalan sendiri** (gaya teleprompter): token baru muncul di bawah, gulungan menyusul pelan & halus; tepi atas/
  bawah memudar ke warna awan; teks pendek diam di tengah; stream berhenti → gulungan berhenti di akhir. Titik kecil
  berkedip di ujung kalimat selama token masih masuk. Teks kosong → 3 titik berdenyut seperti sebelumnya.
- Font Nunito 15 sp (12 sp di pratinjau Pengaturan), warna terang dengan kontras ≥ 4.5:1 terhadap awan; mengikuti aksen
  tema bila Warna ikon menu = Ikut tema. "Hapus animasi" → potongan terakhir statis tanpa gulir.
- Hemat: teks diukur ulang hanya saat potongan kalimat berubah (titik potong sengaja melompat per kalimat/60 karakter
  agar tidak reflow tiap token), kuas fade di-cache, tanpa recomposition per frame.
- Pratinjau di Pengaturan › Tampilan › Animasi berpikir otomatis memakai tampilan baru dengan contoh teks yang ada.
- Tes unit baru di `ThinkStyleTest` (teks pendek, panjang dengan/ tanpa tanda baca, markdown/daftar, kosong, teks
  sangat panjang).

## 1.28.1 — 2026-12-15
Perapian kode backend (refactor murni, **perilaku tidak berubah**): 8 fungsi rank D dipecah. Server perlu diperbarui
hanya agar versinya sama dengan aplikasi.

### Cara aman
- Sebelum memecah: tes karakterisasi ditulis & dijalankan di kode LAMA sampai cakupan baris tiap fungsi ≥ 90%
  (`~/tools/covrun.py` + `funccov.py`), lalu refactor, lalu tes yang sama harus tetap lulus.
- `test_characterization_ask.py` (20 tes) mengunci `AgentService._ask_model_live`: pesan/temperature/max_tokens/extra
  di SETIAP percobaan (normal, profil mati, konteks terlampaui dengan/tanpa ukuran, batas token per menit termasuk
  lantai 512 & batas terlalu kecil), early-stop setelah tool call lengkap, urutan status task, event context_trim,
  live, statistik, snapshot konteks, error akhir, timeout. Cakupan 95% → 100%.
- `test_characterization_d.py` (golden master `data/characterization_d.json`, dibuat dari kode lama; 69 tes):
  `_apply` 18 skenario (bongkar model lama/dipakai agent/gagal, muat/tunggu/gagal/timeout, online), `update_user`
  24 kasus izin/validasi, `run_checks` 13 lingkungan mesin palsu, `detect` 20 proyek, `_finish`, `save_agent_models`
  13 patch, `ModelBench.public` 14 baris.

### Radon (cc) sebelum → sesudah
| Fungsi | Sebelum | Sesudah | Cakupan sebelum refactor |
|---|---|---|---|
| AgentService._ask_model_live | D (28) | A (5) — bagian terbesar `_shrink_request` C (14), `_LiveStream._chunk` B (10) | 95% → 100% |
| AIService._apply | D (28) | C (12) — `_load_local` B (9), `_release_previous` B (6) | 73% → 100% |
| AuthService.update_user | D (30) | C (13) — `_guard_root_update` B (9), `_user_changes` B (7) | 83% → 100% |
| compat.run_checks | D (29) | A (3) — 10 pemeriksaan terpisah, terbesar B (8) | 69% → 100% |
| test_detect.detect | D (29) | A (3) — satu fungsi per framework, terbesar B (9) | 64% → 95% |
| AgentService._finish | D (21) | B (9) — `_verified` B (10) | 100% |
| AIService.save_agent_models | D (25) | B (10) — `_merged_prompts` B (7) | 83% → 100% |
| ModelBench.public | D (23) | C (14) | 100% |

Belum dipecah (rank D tersisa, dengan alasan): `AIService.chat_stream` (baru diubah di 1.28.0 untuk konteks asli —
dirapikan setelah stabil), `HttpService.send` (cakupan 38%, jalur jaringan/SSRF), `GeminiProvider/AnthropicProvider
._stream_once` (parser stream penyedia online, sulit diuji tanpa penyedia asli), `ws_chat` & `preview._proxy`
(WebSocket/proxy), `LspService._extra_server`, `build_settings` (pemetaan env satu per satu, risiko rendah tapi
manfaat kecil).

## 1.28.0 — 2026-12-15
Layar **Membaca konteks** kini menampilkan konteks ASLI yang dikirim ke model (bukan rekonstruksi dari log), dan versi
aplikasi disamakan dengan versi server. Backend berubah → server Pi 5/Pi 3 perlu diperbarui.

### Konteks asli (backend)
- Snapshot pesan PERSIS yang dikirim ke `prov.stream_chat` pada panggilan model terakhir, disimpan di memori (diganti
  tiap panggilan, LRU 64 kunci) — modul baru `backend/services/context_snapshot.py`. Yang disimpan hanya referensi
  daftar pesan (tanpa menyalin isi) + riwayat sebelum `_compact` untuk menandai pesan yang **dipangkas** /
  **dibuang** (dibuang = hanya penanda indeks & jumlah karakter, tanpa isi).
- Metadata: model, peran (planner/executor/reviewer), temperature, max_tokens, extra profil, nomor langkah, waktu,
  ±token per pesan & total. Label otomatis: System (+ prompt peran / aturan model), Tugas, Hasil tool · NAMA,
  Hasil tool · format salah, Instruksi peninjau, Cek diff, Minta isi file, Jawaban model; AI Chat: Riwayat ·
  pengguna / jawaban AI, Pertanyaan (+ konteks file), Minta lanjutkan; Uji Model: Soal kasus.
- Endpoint baru (konten utuh; respons dibatasi ±2 MB dengan penanda `truncated`):
  - `GET /api/v1/agent/tasks/{id}/context` — hanya pemilik task / admin (aturan akses task yang sama).
  - `GET /api/v1/ai/bench/{id}/context` — kasus Uji Model yang sedang/terakhir berjalan (termasuk permintaan lanjutan
    isi file).
  - `GET /api/v1/ai/conversations/{id}/context` — jawaban AI Chat terakhir/yang sedang dibuat; hanya pemilik percakapan.
- Status task/uji hanya membawa penanda kecil `context_rev` (di `live` dan di objek task/uji) agar aplikasi tahu kapan
  mengambil ulang; isi konteks TIDAK ada di status polling.
- AI Chat: event `{type: "status", phase: "prompt", context_rev, approx_prompt_tokens}` tepat sebelum permintaan
  ke model (fase "membaca konteks" sebelum token pertama).

### Konteks asli (APK)
- Tahap **Membaca** (AI Agent, Uji Model, dan kini juga AI Chat) memakai konteks dari endpoint: satu lembar catatan
  per pesan dengan label, peran, ±token; lembar yang dipangkas berwarna jingga, yang tidak dikirim merah. Baris meta:
  model · peran · langkah · temp · max_tokens · total ±token. Diambil saat `context_rev` berubah (cache per revisi).
- Tombol **Lihat konteks** (header Live) & "Lihat konteks utuh" (lembar): konteks panggilan terakhir layar penuh,
  isi UTUH di LazyColumn (dirender per blok ≤ 40 baris agar teks panjang tidak lag), bisa dipilih, tombol salin per
  lembar, daftar lembar untuk melompat.
- Server lama / endpoint gagal → lembar rekonstruksi lama (`readingSheets()`), ditandai "rekonstruksi dari log".

### Versi aplikasi = versi server
- `versionName` APK dibaca dari `VERSION = "x.y.z"` di `backend/config.py` saat build (gagal dibaca → build error yang
  jelas); `versionCode` tetap nomor build CI (pemeriksa pembaruan tetap membandingkan nomor build). Tampilan:
  "v1.28.0 (build N)". Judul rilis CI: "Coding Server Android v1.28.0 (build #N)".
- Pengaturan › Pembaruan aplikasi: versi aplikasi & versi server (dari health) + peringatan bila mayor/minor beda
  ("Server 1.25 · aplikasi 1.28 — perbarui server").

### Tes
- Backend: `test_context_snapshot.py` (label, penandaan `_compact` mengikuti `_compact` asli, batas ukuran, LRU,
  snapshot Uji Model = pesan yang dikirim penyedia palsu), agent (snapshot sama persis dengan permintaan ke penyedia,
  penandaan dipangkas/dibuang, user lain ditolak), AI Chat (snapshot, label, fase prompt, user lain ditolak), Uji Model
  (endpoint).
- Android: `LiveContextTest` (parsing respons, label/lembar, baris meta, keterangan pemangkasan, cadangan rekonstruksi,
  blok teks utuh, fase prompt AI Chat), `VersionCompatTest` (perbandingan versi, label, nomor build dari judul rilis).

## 1.27.0 — 2026-12-15
Layar **AI Live** (AI Agent, AI Chat, Uji Model) mendapat 5 gaya animasi "berpikir" baru yang bisa dipilih atau
berganti otomatis. Backend tidak berubah (hanya nomor versi), jadi server Pi 5/Pi 3 tidak perlu diperbarui.

### Gaya animasi berpikir
Panggung gelap & panel "ISI PIKIRAN" di bawah sama untuk semua gaya; yang berganti hanya animasi di area atas.
- **Jaringan neuron** — gaya sebelumnya (perilaku tidak berubah).
- **Orbit** — inti ungu berdenyut (0,85↔1,1 tiap 1,6 dtk) + 3 cincin putus-putus (6/10/16 dtk, cincin tengah
  berlawanan arah) dengan partikel biru/hijau/oranye; orbit sedikit lebih cepat saat teks pikiran sedang di-stream.
- **Gelombang** — 26 bar equalizer ungu/biru; amplitudo besar saat token mengalir, tenang bila tidak ada token
  baru > 1,5 dtk.
- **Konstelasi** — 1 bintang per baris/catatan pikiran (maks 14), tata letak tetap dari id tugas, garis
  tersambung digambar bertahap.
- **Kata kunci mengalir** — chip kata (mono) naik & memudar ±5 dtk; kata DIAMBIL dari isi pikiran asli (nama
  file, identifier, kata ≥ 4 huruf tanpa stopword Indonesia/Inggris). Isi pikiran kosong → titik berdenyut saja.
- **Gelembung pikiran** — ikon robot + gelembung & awan naik-turun pelan, 3 titik berdenyut. Paling ringan.
- Warna ungu utama ikut aksen tema bila Warna ikon menu = *Ikut tema*. Pengaturan sistem "Hapus animasi"
  (skala durasi animator 0) → gaya baru tampil diam.

### Pengaturan › Warna › Animasi berpikir (layar Live)
- Pilihan: **Berganti otomatis** (bawaan) atau salah satu gaya, dengan pratinjau kecil.
- Berganti otomatis → "Ganti gaya": **Tiap tugas** (bawaan; dari hash id task — stabil saat layar diputar),
  Tiap langkah (hash id + nomor langkah), Tiap 10 dtk (berurutan, crossfade). AI Chat memakai id percakapan +
  jumlah jawaban, Uji Model memakai id run + jumlah kasus selesai.
- Disimpan di kunci baru `app_think_style` / `app_think_rotate` (kunci lama tidak berubah); berlaku langsung.

### Tes
- `ThinkStyleTest`: bawaan, simpan/baca preferensi, pemilihan gaya deterministik & menyebar ke 6 gaya, rotasi
  10 dtk berurutan, ekstraksi kata kunci, batas jumlah bintang, tata letak konstelasi deterministik.

## 1.26.0 — 2026-12-15
Tampilan layar **AI Live** (AI Agent, AI Chat, Uji Model) mengikuti gaya beranda baru. Backend tidak berubah (hanya
nomor versi), jadi server Pi 5/Pi 3 tidak perlu diperbarui.

### Bingkai & kontrol ikut tema
- Latar luar, header (LIVE/OFF, chip mode, judul, tombol Tutup, progres) dan bar bawah memakai colorScheme
  (background/surface) dengan aksen kelompok AI beranda (ungu); bila Pengaturan › Tampilan › Warna ikon menu =
  *Ikut tema*, aksen = warna aksen tema (termasuk Dinamis). Tombol "Ikuti baris terbaru" ikut aksen.
- Semua teks/ikon bingkai dijamin kontras ≥ 4,5:1 di mode terang & gelap (`MenuColors.ensureContrast`); diuji untuk
  semua kombinasi aksen × latar × terang/gelap × AMOLED × gaya ikon (`LiveColorsTest`).
- Kartu status task (AgentStatusHero): warna fase/tahap/eskalasi dibuat terbaca di kartu (mis. ungu "Berpikir" di
  tema gelap).

### Isi adegan tetap
- Editor, terminal, kertas catatan, "Isi pikiran" dan efek neuron tetap memakai palet ilustrasinya sendiri, kini
  di dalam "panggung" gelap bersudut membulat; logika & animasi adegan tidak berubah (AgentLiveModeTest 28 tes).

### Ikon
- Emoji label diganti Material Icons: chip mode, jejak tool di bar bawah, judul adegan, nama model (robot),
  lembar konteks, berkas model, status editor (menulis/mencari/tersimpan/gagal/menunggu), pena tulisan tangan,
  baris pikiran/alat, serta baris model/eskalasi/isi pikiran/waktu di kartu status task.

## 1.25.0 — 2026-12-15
Server: dukungan mesin RAM kecil (Raspberry Pi 3 1 GB) dan perapian kode berkompleksitas tinggi. APK tidak berubah.

### Mesin RAM kecil (Pi 3)
- Langkah build/kompilasi (run & debug) memakai batas RAM sendiri: setengah RAM mesin, maks. 1024 MB, tidak pernah
  di bawah batas program. Di Pi 3 (batas program 238 MB) "hello world" Go kini bisa dikompilasi (batas build 477 MB).
  Mesin ≥ 4 GB (Pi 5) tidak berubah: build tetap 1024 MB.
- Go di mesin < 2 GB: kompilasi tidak paralel (`GOFLAGS=-p=1`, `GOGC=50`). Mesin besar tidak berubah.
- Status bahasa: executable kosong / salah arsitektur CPU dilaporkan jelas ("rusak … pasang ulang").
- `install_runtimes.sh`: gopls dibangun di folder disk (bukan tmpfs `/tmp` yang kecil di Pi 3) dan mode hemat RAM.
- Autostart tanpa sudo (cron `@reboot`): `start.sh`/`stop.sh`/`status.sh` memeriksa PID file benar-benar milik
  `run_server.sh` instalasi ini. PID file basi setelah reboot tidak lagi membuat server dianggap sudah jalan, dan
  `stop.sh` tidak mengirim sinyal ke proses lain yang kebetulan mendapat nomor PID yang sama.

### Perapian kode (refactor murni, perilaku sama)
- `AgentService._loop` (kompleksitas F 44 → B 7), `ModelBench._run_case` (E 36 → B 7), `ExecutionService._run`
  (E 32 → B 6), `FormatService._extra_tool` (E 31 → A 4, tabel dispatch per bahasa), `ModelBench._run` (D 28 → A 4).
- Tes karakterisasi ditulis lebih dulu untuk jalur yang jarang terjadi (jeda antar langkah, batas langkah, eskalasi
  saat model gagal/berakhir, coba ulang koneksi, timeout, lanjutan write_file, pembatalan job, jembatan port, dll.).
  Tes backend: 353 → 388.

## 1.24.0 — 2026-12-15
Rombakan navigasi APK: menu samping (drawer) diganti **beranda gaya launcher Android** + **panel cepat**.
Backend tidak berubah (hanya nomor versi), jadi server di Pi 3 tidak perlu diperbarui.

### Beranda (route `home`, tujuan awal setelah login)
- Header "Halo, <nama>" + avatar (→ Pengaturan), kartu status server (nama · terhubung/offline, proyek & alamat,
  chip ONLINE/OFFLINE; ketuk → Koneksi Server), kolom **cari menu** (menyaring ikon secara langsung).
- Grid ikon 4 kolom per kelompok: WORKSPACE, DEVELOPMENT, AI, PROJECT TOOLS, SISTEM (+ Keluar aplikasi). Izin per
  kelompok tetap dihormati (menu tanpa hak disembunyikan). Dashboard lama tetap ada sebagai salah satu ikon.
- Dock bawah: Code Editor, Terminal, AI Chat, AI Agent. Versi aplikasi tampil kecil di bawah beranda.
- Layar lain: tombol kiri TopAppBar kini **Beranda** (bukan menu); editor & terminal punya tombol Beranda di baris
  atasnya. Back Android kembali ke beranda; Back di beranda membuka dialog keluar (Minimalkan bila ada proses).

### Panel cepat
- Dibuka dengan tombol ▼ di header beranda atau menarik header ke bawah; ditutup dengan Back, ketuk luar, atau
  geser ke atas.
- Ubin: Server (online = hijau), Model AI (status dari `/ai/status`, ketuk → AI Pengaturan), AI Agent (berjalan =
  ungu), Terminal, Jalankan (file aktif → editor), Ganti server.
- Beban CPU & RAM (data yang sama dengan Server Monitor, diperbarui hanya selama panel terbuka).
- Proses berjalan (task AI Agent, Uji Model, program yang dijalankan) dengan tombol **Lihat** dan **Hentikan**.

### Tampilan
- Pengaturan › Tampilan › **Warna ikon menu**: *Warna-warni* (bawaan; warna tetap per kelompok, versi lebih gelap di
  mode terang, kontras ≥ 4,5:1) atau *Ikut tema* (ikon = warna aksen, termasuk Dinamis). Berlaku langsung, ada pratinjau.

## 1.23.0 — 2026-12-14
Perbaikan 8 bug dari uji end-to-end terhadap server produksi (memakai API seperti APK).

### Keamanan
- **KRITIS — folder server terlihat dari terminal.** Engine HTML/CSS mengembalikan executable `"browser"`
  (bukan path); `runtime_root()` me-resolve-nya relatif ke folder kerja server, sehingga seluruh folder
  Coding_server (`secret.key`, `initial_admin_password.txt`, database, file env, proyek pengguna lain) ter-mount
  read-only ke setiap sesi terminal. Akun mana pun yang boleh membuka terminal bisa membacanya.
  - `runtime_root()` kini hanya menerima path absolut ke file yang ada (dan bukan `$HOME` sendiri).
  - Pengaman umum di sandbox (`bind_allowed`): bind yang memperlihatkan `$HOME`, folder server, workspace,
    folder proyek induk, metadata, database, backup, log, riwayat, atau konfigurasi ditolak (dicatat di log),
    untuk terminal, run, LSP, format, debug, git, dan tool agent.
  - Uji regresi: dari terminal, secret.key, DB, file server, dan proyek lain tidak terlihat.
  - **`scripts/rotate_secret.py`** (baru): ganti `secret.key` saat server mati — DB dicadangkan (0600), rahasia
    tersimpan (API key AI, token Git, token kontrol llama-server, secret OAuth) dienkripsi ulang, kunci lama
    disimpan 0600 di metadata. Semua sesi login lama tidak berlaku. Kunci di server Pi 5 sudah dirotasi.
  - **Sandi admin utama sebaiknya diganti**: `scripts/admin_password.sh --set` (atau `--random`) di server.
- Pesan error dan perintah run tidak lagi menampilkan path server: path proyek ditampilkan relatif,
  folder lain sebagai `<workspace>` / `<server>`.

### AI
- **AI Chat memuat model terpilih sendiri** bila belum termuat (setelah restart server, dibongkar karena idle,
  atau dipakai agent), sama seperti agent — tidak lagi menolak "belum dikonfigurasi". Kemajuan terlihat di
  gelembung jawaban ("Memuat model … N dtk"; event `status` baru, APK menampilkannya).
- **AI Agent dengan model lokal**: stream dihentikan begitu tool call pertama lengkap (JSON + blok kode yang
  dibutuhkan), jadi model lambat tidak lagi menulis sampai max_tokens sambil mengarang langkah berikutnya.
  Tanpa profil model, max_tokens per langkah 1024–4096 (dulu minimal 2048). Status "Memuat model … dtk" tidak
  lagi tertinggal setelah model siap.

### File & proyek
- Nama file 241–255 karakter tidak lagi 500 (nama file sementara dipendekkan); nama > 255 byte → 400
  `name_too_long`.
- Error tak tertangani dikembalikan sebagai JSON 500 tanpa memutus koneksi keep-alive (dulu permintaan
  berikutnya di koneksi yang sama gagal "Connection reset").
- Hapus proyek kini juga menghapus riwayat file (folder & baris), hasil run, proposal AI, task agent yang tidak
  aktif, dan cache build. Data yatim dari versi lama dibersihkan otomatis saat server mulai (DB dicadangkan dulu).
- Nama proyek yang hanya spasi → 422 validasi (dulu 409 conflict); spasi di tepi nama dibuang.

## 1.22.3 — 2026-12-14
### Model AI (APK) — tampilan dropdown
- Semua kartu di Ringkasan, Model & Koneksi, AI Agent, dan Konfigurasi menjadi **dropdown**: semua tertutup saat
  tab pertama dibuka, **hanya satu bagian terbuka per tab** (membuka satu menutup yang lain), animasi buka-tutup,
  dan kartu yang dibuka otomatis digulir supaya terlihat. Laboratorium tidak berubah.
- Judul dropdown menampilkan **ringkasan nilai** di kanan (mis. Eskalasi online "Mati", RAM "maks 2 model",
  Konteks "16K token", Izin "Otomatis", status model aktif) beserta tombol ⓘ.
- Bagian yang terakhir terbuka **diingat per tab** saat pindah tab atau ke AI Chat lalu kembali.
- **Isian yang belum disimpan tidak hilang** saat bagian ditutup: isi bagian tetap tersusun (disembunyikan), jadi
  draf bisa dilanjutkan saat dibuka lagi.
- AI Agent diurutkan ulang: Peran model, Izin, Konteks, RAM, Eskalasi online, Ganti model saat kuota habis,
  Rekomendasi. Ringkasan: "Akses cepat" juga menjadi dropdown.
- Konfigurasi: chip Profil Model / Parameter Chat diganti dua dropdown; bagian yang terbuka mengisi sisa layar.
- Unit test baru aturan dropdown (AccordionTest).

## 1.22.2 — 2026-12-14
### Terminal
- **Prompt lebih pendek**: hanya nama proyek (+ subfolder bila ada), mis. `kalkulator-7ae650$` atau
  `kalkulator-7ae650/src$`, bukan lagi `coding_server:~/Coding_server/workspace/projects/…$` yang memakan dua baris di HP.
  Berlaku untuk sesi terminal baru.

## 1.22.1 — 2026-12-12
### Terminal (APK)
- **Tombol tambahan gaya Termux**: 2 baris tetap × 7 tombol, lebar sama, tanpa geser —
  `ESC / — HOME ↑ END PGUP` dan `⇆(TAB) CTRL ALT ← ↓ → PGDN`; warna mengikuti tema terminal; keyboard tetap
  keyboard bawaan HP.
- **CTRL & ALT sekali pakai** seperti Termux: ketuk CTRL lalu ketik huruf di keyboard HP (CTRL lalu c = Ctrl+C);
  tombol aktif disorot dan mati sendiri setelah dipakai. Berlaku juga untuk tombol di baris (CTRL+← =
  `ESC[1;5D`, ALT+huruf = ESC+huruf, CTRL+/ = `^_`).
- Panah & PgUp/PgDn **diulang selama ditahan**; getaran halus saat tombol disentuh.
- Panah memakai **mode kursor aplikasi** bila program memintanya (vim, less, htop: `ESC O A`).
- Tombol ⌨ pindah ke bar atas; baris lama (^C ^D ^Z ^L ^A ^E ^R ^U ^W + simbol) tetap ada sebagai
  "Baris pintasan ekstra" (opsional, bisa digeser).
- Uji: 4 kasus terminal baru di Chromium (total 31/31) + unit test tata letak tombol.

## 1.22.0 — 2026-12-12
Upgrade besar toolchain Android & terminal, dan perapian dua fungsi paling kompleks yang tersisa.

### Android
- **AGP 9.5.3 + Gradle 9.6.0** dengan **Kotlin bawaan AGP** (plugin `org.jetbrains.kotlin.android` dihapus,
  `kotlinOptions` diganti default `compileOptions` Java 17); Kotlin 2.4.21. `Project.exec` (dihapus di Gradle 9)
  diganti `ProcessBuilder` untuk membangun aset editor.
- **compileSdk 37.1** (`release(37) { minorApiLevel = 1 }`; dibutuhkan Compose 1.13, Material3 1.5, core 1.19, lifecycle 2.11, navigation 2.10; targetSdk tetap 35). Pustaka terbaru: core 1.19, activity 1.13, Compose BOM 2026.12
  (Material3 1.5: `ExposedDropdownMenuAnchorType`), **lifecycle 2.11**, **navigation 2.10**, webkit 1.18,
  datastore 1.3, splashscreen 1.2, kotlinx-serialization 1.11, coroutines 1.11.
- **Aplikasi tidak lagi crash saat renderer WebView mati** (Android membunuhnya saat RAM HP penuh): editor &
  terminal dibuat ulang otomatis (`onRenderProcessGone`); file aman karena simpan otomatis.
- APK rilis lebih kecil: ±4,5 MB → ±3,4 MB.
- Ditahan (versi mayor, tidak diminta): OkHttp 5, Retrofit 3.

### Terminal & editor web
- **xterm.js 6** + addon-fit 0.11, **esbuild 0.28**.
- Uji terminal baru di Chromium headless (8 kasus: koneksi, resize, output & warna ANSI, tombol, tema, fit,
  putus) — total 27 uji editor+terminal. `CS_TERM.text()` membaca isi buffer terminal.

### Backend
- `ModelProfiles.decide` dipecah (kompleksitas 47 → 17) dan `test_results.parse` dipisah per framework
  (34 → di bawah 10 per fungsi), tanpa mengubah perilaku (dibuktikan output lama = baru untuk 5 framework);
  tes pengurai baru.

## 1.21.0 — 2026-12-11
Fitur sejak 1.20.0 plus perbaikan hasil audit 11 Des 2026 (laporan: dokumen proyek `AUDIT_2026-12-11.md`).

### Ditambah (4–11 Des)
- **Layar Live** untuk AI Agent, AI Chat, dan Uji Model: editor & terminal real-time, animasi berpikir.
- **Buka web**: server web program (Flask, FastAPI, http.server) dari sandbox dibuka lewat APK (proxy di port
  pratinjau, sandbox tetap tanpa jaringan).
- **Pengaturan sandbox & eksekusi dari APK**, khusus admin utama; berlaku tanpa restart.
- **Ganti model online otomatis saat kuota habis** (AI Chat & AI Agent), daftar cadangan bebas panjangnya.
- **Uji Model**: skor per fungsi (perencana, pelaksana, peninjau, penjelasan), kasus tinjau & jelaskan kode,
  pilih tes sendiri untuk uji/kalibrasi, soal chat diulang 3× (skor dirata-rata), tes sebagian tidak menimpa
  pengaturan model aktif.

### Diperbaiki (audit)
- **AI Agent tidak lagi gagal pada 413 "Request too large"** (batas token/menit Groq): riwayat & `max_tokens`
  dipangkas agar muat; bila batas terlalu kecil, pindah ke model cadangan.
- **Koneksi ke model putus sesaat**: langkah dicoba ulang (5/15/30 dtk); bila tetap putus, task **dijeda**
  (bisa dilanjutkan) alih-alih gagal. Uji Model juga mencoba ulang.
- **Uji Model tidak berhenti total** saat penyedia menolak jawaban model (gpt-oss memanggil tool di soal chat):
  kasus itu dihitung gagal, uji berlanjut.
- **Push profil model ke GitHub**: gagal (jaringan) → dicoba lagi otomatis 1/5/30 mnt; pesan jelas bila
  kredensial belum diatur atau GitHub lebih baru.
- Log `server.log` tidak lagi dipenuhi polling: GET berhasil & cepat dicatat di level DEBUG.

### Keamanan
- Tautan **pratinjau HTML & Buka web** ikut mati saat sesi pembuatnya logout, sandi diganti, atau akun
  dinonaktifkan (sebelumnya tetap berlaku sampai 1 jam).
- Proxy **Buka web** membatasi ukuran data yang diteruskan (`CS_WEB_PROXY_MAX_BODY_MB`, bawaan 25).
- **`/docs`, `/redoc`, `/openapi.json` mati secara bawaan** (`CS_API_DOCS=true` untuk menyalakan).
- **Unduhan runtime & alat editor diverifikasi SHA-256** dari daftar checksum resmi (Node.js, Go, JDK, Rust,
  Lua, Ruby, Dart, Zig, lua-language-server, StyLua, zls); unduhan yang tidak cocok ditolak sebelum diekstrak.
- APK: token login kini dienkripsi langsung dengan kunci **Android Keystore (AES-256-GCM)**, menggantikan
  `security-crypto` yang deprecated (**login ulang satu kali** setelah pembaruan); data aplikasi dikecualikan dari
  cadangan cloud & transfer perangkat; ExifInterface AndroidX.
- CI: APK bertanda tangan debug tidak pernah diterbitkan ke rilis `android-latest`.

### Perawatan
- `ruff` dengan konfigurasi proyek (`ruff.toml`) + langkah lint di CI; temuan diperbaiki.
- `AgentService._loop` dipecah menjadi helper (kompleksitas 69 → 44) tanpa mengubah perilaku.
- Tes baru: batas TPM, koneksi putus/jeda, penolakan penyedia di Uji Model, push ulang profil, token turunan
  sesi, batas body proxy, checksum runtime, editor_tools.
- Dependensi Android (Kotlin 2.1.21, Compose BOM 2025.06, core 1.16, activity 1.10, webkit 1.14, datastore 1.1.7; lifecycle/navigation tetap 2.8 karena lint lifecycle 2.9 butuh AGP lebih baru) dan editor
  CodeMirror diperbarui; skrip shell bersih dari peringatan shellcheck.

## 1.20.0 — 2026-12-03
Portabilitas: CODING_SERVER menyesuaikan diri dengan mesin tempat dipasang (Pi, PC, VPS) dan memberi tahu apa
yang tidak bisa jalan di mesin itu beserta cara memperbaikinya.

### Ditambah
- **Laporan kompatibilitas mesin**: `python3 -m backend.core.compat` (hanya pustaka standar, bisa sebelum
  instalasi), `GET /api/v1/system/compat`, di akhir `install.sh`, dan kartu **Kompatibilitas mesin** di APK
  (Monitor). Memeriksa OS, arsitektur, libc, Python, RAM, disk, sandbox bubblewrap (dengan diagnosis AppArmor /
  sysctl / container), manajer paket, systemd, Git, dan debugger; tiap masalah menyebut fitur yang terdampak dan
  perintah perbaikannya.
- `install.sh`: paket sistem lewat **apt, dnf, pacman, zypper, atau apk**; menguji sandbox bubblewrap dan, di
  Ubuntu 23.10+/24.04, memasang profil AppArmor yang mengizinkan user namespace **khusus bwrap** (dengan
  `--install-deps` atau persetujuan interaktif).

### Diperbaiki
- Python yang terpasang di `$HOME` (pyenv, conda, uv): engine SQL kini mem-bind folder Python-nya di sandbox;
  shim pyenv/asdf diganti interpreter aslinya untuk engine Python.
- Debugger C/C++/Rust memeriksa versi gdb (butuh ≥ 16; gdb 15.1 gagal di alur DAP) dan menampilkan alasan yang
  jelas alih-alih galat "configurationDone: notStopped".
- `constraints.txt` mendukung Python 3.10 (Ubuntu 22.04) dengan versi paket tersendiri.
- Pesan install.sh yang keliru "tanpa bubblewrap program berjalan tanpa sandbox" (server justru menolak
  menjalankan kode).

## 1.19.0 — 2026-12-03
Perbaikan kesiapan produksi (hasil review 3 Des 2026), terutama untuk CODING_SERVER di Pi 3 (RAM 1 GB).

### Keamanan
- **Ganti/reset sandi mencabut semua sesi lama.** Sebelumnya access token (12 jam) dan refresh token (30 hari)
  lama tetap berlaku setelah sandi diganti. Kini tabel `users` punya `token_version` yang naik setiap sandi
  diganti (oleh pengguna sendiri, direset admin, atau sandi root disinkronkan dari server); token versi lama
  ditolak (`token_revoked`). `POST /auth/password` kini mengembalikan token baru sehingga perangkat yang
  mengganti sandi tetap login (APK menyimpannya otomatis); perangkat lain harus login lagi. Token lama tanpa versi
  tetap berlaku setelah pembaruan server (tidak ada logout massal).

### Stabilitas (RAM kecil)
- **Batas RAM untuk sesi hidup lama**: terminal, language server (LSP), dan debugger kini dipantau. Bila RAM pohon
  prosesnya melebihi `CS_SESSION_MEMORY_LIMIT_MB` (auto: setengah RAM mesin; Pi 3 ≈ 450 MB, Pi 5 16 GB ≈ 8 GB):
  di terminal perintah paling boros dihentikan dan shell tetap hidup (pesan merah di terminal); LSP/debugger
  dihentikan. Kompilasi debug memakai batas `CS_MEMORY_LIMIT_MB` seperti Run.
- **Jumlah sesi LSP otomatis**: `CS_LSP_MAX_SESSIONS` auto 2 (RAM <2 GB) / 4 (2-8 GB) / 6 (≥8 GB).
- **Program pengguna jadi korban pertama OOM killer** (`oom_score_adj=1000` untuk semua proses di sandbox dan
  sesi terminal), sehingga bila RAM tetap habis kernel tidak membunuh server.
- Terminal: `setsid -w` sehingga pid sesi adalah induk seluruh proses shell. Sebelumnya induknya langsung keluar,
  akibatnya menutup sesi tidak selalu menghentikan proses latar (mis. `sleep 300 &`) dan RAM sesi tidak terpantau.
- `kill_tree` kini juga menghentikan proses induk yang bukan pemimpin grup proses.

### Operasional
- **`logs/service.log` tidak lagi tumbuh tanpa batas**: ke stdout (yang ditambahkan systemd ke service.log tanpa
  rotasi) kini hanya WARNING ke atas; semua log INFO tetap di `server.log` yang berotasi. `scripts/run_server.sh`
  juga merotasi service.log (>5 MB → 1 MB terakhir ke `service.log.1`) setiap server mulai.
- **Versi dependensi Python dikunci** di `constraints.txt` (termasuk dependensi turunan); `install.sh` dan CI
  memasang `-r requirements.txt -c constraints.txt`, dan pemindaian keamanan mengaudit versi terkunci. Instal
  ulang di Pi 3 / Pi 5 kini menghasilkan paket yang sama persis dengan yang teruji.

## 1.18.0 — 2026-12-03
### Ditambah
- **Konteks model untuk llama-server di mesin lain**: bila llama-server berjalan di mesin terpisah (mis. Pi 5
  khusus llama-server, CODING_SERVER di Pi 3), Konteks model kini terhubung ke **kontrol jarak jauh
  Llama_server_lokal** (`llama-control`, port llama-server + 1, mis. 8081). Di mesin llama-server jalankan
  `llama-lokal token`, lalu di APK: *AI Agent → Konteks model → 🔗 Hubungkan* (alamat + token, diuji sebelum
  disimpan; token terenkripsi). Simpan ukuran konteks → mesin llama-server menulis file presetnya sendiri dan
  router membacanya ulang tanpa restart. Diagnosis (`-c` mengalahkan preset, router belum memakai preset) datang
  dari mesin itu. Anggaran riwayat AI Agent memakai salinan konteks terakhir dari mesin jauh.
- Bila llama-server tidak berjalan di mesin CODING_SERVER, APK tidak lagi menampilkan perintah `sudo sed …` yang
  tidak berlaku, melainkan petunjuk `llama-lokal token` + tombol **Hubungkan**.
- API: `PUT /ai/context/remote {connection_id, url, token}`, `DELETE /ai/context/remote?connection_id=`;
  `GET /ai/context` menambah `mode` (local/remote), `remote`, `needs_remote`, `control_url_guess`.

## 1.17.0 — 2026-12-03
### Diubah
- **Pustaka prompt per peran AI Agent**: prompt peran kini berupa file Markdown di folder `agent_prompts/`
  (ikut repo, seperti `model_profiles/`). Tiap peran punya prompt asli (`prompt_planner_asli.md`,
  `prompt_executor_asli.md`, `prompt_reviewer_asli.md`) yang tidak bisa diubah/dihapus, plus prompt buatan
  pengguna (`prompt_<peran>_<nama>.md`) yang bisa dibuat, disalin, diubah, dan dihapus. Di APK, tombol **Prompt**
  membuka daftar prompt peran itu: pilih yang dipakai, **+ Prompt baru**, **Salin**, **Edit** (prompt asli →
  tersimpan sebagai salinan baru & langsung dipakai), **Hapus** (peran yang memakainya kembali ke asli).
  File buatan pengguna di-commit & di-push otomatis ke GitHub.
- API: `GET/POST /ai/agent-prompts`, `PUT/DELETE /ai/agent-prompts/{id}`; `PUT /ai/agent-models
  {"prompts": {"planner": "<id>" | null}}` memilih prompt. `GET /ai/agent-models` mengembalikan `prompts` (id) dan
  `prompt_names`. Prompt teks dari 1.16.0 otomatis dipindah menjadi file `prompt_<peran>_kustom.md`.

## 1.16.0 — 2026-12-03
### Ditambah
- **Prompt per peran AI Agent**: di AI Pengaturan → AI Agent → Peran model, setiap peran (Perencana, Pelaksana,
  Peninjau) kini punya tombol **Prompt** selain **Model**. Prompt peran ditambahkan ke aturan dasar agent saat peran
  itu menjawab (hanya untuk panggilan itu; riwayat/checkpoint tidak berubah). Bila dikosongkan, dipakai prompt
  bawaan server; teks yang sama dengan bawaan disimpan sebagai bawaan. Model eskalasi online memakai prompt
  Perencana. API: `PUT /ai/agent-models {"prompts": {"planner": "…" | null}}` (maks. 8000 karakter); `GET`
  mengembalikan `prompts` (null = bawaan) dan `default_prompts`.

## 1.15.0 — 2026-12-02
### Ditambah
- **AI Agent meninjau diff-nya sendiri sebelum selesai**: saat agen memanggil `finish`, server memberinya diff
  gabungan semua perubahan task (diterapkan & menunggu persetujuan) dan memintanya memeriksa sisa debug, kode
  terhapus, konsistensi nama/impor, lalu memperbaiki atau memanggil `finish` lagi. Tidak menghabiskan langkah;
  diulang bila ada perubahan baru setelah tinjauan (maks. 2 kali). Log: "🧐 Agen membaca ulang semua perubahannya".
- **Setujui sebagian (per hunk)**: kartu perubahan AI (AI Chat & AI Agent) punya tombol **Pilih bagian…** —
  centang bagian yang mau diterapkan; sisanya tetap isi lama. Diff, jumlah baris, dan "Batalkan perubahan" ikut
  menyesuaikan. API `GET /ai/proposals/{id}/hunks`, `decide {hunks: [...]}`.
- **Pratinjau HTML di origin terpisah**: halaman pengguna dilayani server kecil di port sendiri (`CS_PREVIEW_PORT`,
  bawaan 8801) tanpa API/dokumentasi, dengan CSP + `nosniff` + `no-referrer` + COOP. URL lama di origin API
  dialihkan (307), jadi APK lama tetap jalan. `CS_PREVIEW_PORT=0` = perilaku lama.

## 1.14.0 — 2026-12-02
### Ditambah
- **Debugger** untuk **Python** (debugpy) dan **C / C++ / Rust** (gdb `-i=dap`, dikompilasi otomatis `-g -O0`):
  breakpoint (ketuk kolom ● di kiri nomor baris, atau ⋮ › *Breakpoint di baris kursor*), lanjut, step over/into/out,
  jeda, hentikan; panel **Variabel** (bertingkat, Globals dimuat saat diketuk), **Stack** (pilih frame),
  **Output**, dan **Evaluasi** ekspresi. Baris yang sedang dieksekusi disorot dan file dibuka otomatis.
  Breakpoint ikut bergeser saat kode diedit dan bisa diubah selama sesi berjalan. Argumen/env/cwd memakai run
  profile aktif. Mulai: Code Editor › ⋮ › *🐞 Debug file ini*.
- Program yang di-debug berjalan di sandbox yang sama dengan Jalankan (tanpa jaringan, $HOME kosong);
  path asli server tidak pernah dikirim ke aplikasi. Maks. 2 sesi debug bersamaan (`CS_DEBUG_MAX_SESSIONS`).
- API `GET /debug/status`, WebSocket `/ws/debug?project_id&path` (protokol sederhana, alur DAP diatur server).
- `requirements.txt`: `debugpy`. Debug C/C++/Rust butuh `gdb` (`sudo apt install gdb`; versi ≥ 14).
### Diperbaiki
- Rust yang dipasang lewat **rustup** (mis. runner CI, banyak PC): `rustc`/`cargo`/`rustfmt` adalah shim yang hanya
  jalan lewat namanya; dulu path-nya diselesaikan ke `rustup` sehingga Jalankan, cargo test, rustfmt, dan
  rust-analyzer gagal ("unexpected argument"). Kini dipakai biner toolchain asli (`rustup which`).
### Perawatan
- **Cadangan otomatis DB metadata sebelum migrasi skema** (`coding_server.pre-migrate-v<lama>-<waktu>.db`, izin 0600,
  3 terakhir disimpan) memakai API backup SQLite.
- Workflow CI **Security scan**: `pip-audit` (requirements.txt) dan `gitleaks` (seluruh riwayat Git) saat dependensi
  berubah, tiap Senin, dan manual; `.gitleaks.toml` mengecualikan bundel hasil build & data uji.
- README, API_REFERENCE, FEATURE_STATUS, ROADMAP, PROJECT_STATUS diperbarui untuk 1.10–1.14.

## 1.13.0 — 2026-12-02
### Ditambah
- **Perbaikan cepat (quick fix) & refactor** dari language server: Code Editor › ⋮ › *Perbaikan cepat…* — daftar
  code action di kursor/seleksi (★ = disarankan), termasuk resolve dan perintah server (`workspace/applyEdit`).
  Perubahan ke file yang tidak terbuka diterapkan seperti rename (dengan cek konflik).
- **Cari simbol di proyek** (`workspace/symbol`): Code Editor › ⋮ › *Cari simbol di proyek…*, ketuk untuk melompat.
- **AI Agent tanpa polling**: WebSocket `/ws/agent/{task_id}` mendorong status, log, dan proposal begitu berubah
  (progres token maks. 1x/detik); APK memakai stream ini dan kembali ke polling bila koneksi gagal.

## 1.12.0 — 2026-12-02
### Ditambah
- **Testing Center** (menu DEVELOPMENT): pilih perintah uji yang terdeteksi, jalankan dengan penyaring nama tes,
  lihat hasil per kasus (✓ lulus, ✗ gagal + pesan, ○ dilewati), **Ulangi yang gagal** (pytest, go, cargo,
  unittest), buka file tes, dan riwayat uji proyek. Output live tetap di layar Build Output.
- Deteksi uji baru: **cargo test** (`Cargo.toml`), **zig build test** (`build.zig`), **prove** (Perl, folder `t/`);
  pytest kini dengan `-rA` dan go test `-v` agar hasil per kasus bisa diurai.
- API `GET /tests/detect`, `POST /tests/run` (`id`, `filter`), `GET /tests/results/{process_id}`, `GET /tests/history`.
### Diperbaiki
- Perintah buatan server (uji, instal dependensi) kini melihat runtime per-user (`~/.local/opt/...`) di sandbox —
  sebelumnya `cargo`/`zig` dari pemasang aplikasi tidak ditemukan.

## 1.11.0 — 2026-12-02
### Ditambah
- **Run profile per proyek** (`.codingserver/run.json`, ikut Git & backup): argumen, variabel lingkungan, folder
  kerja, stdin tetap, mode interaktif, dan batas waktu. Profil aktif dipakai tombol ▶ Jalankan & Build; file kosong =
  file yang sedang aktif. Env yang mengatur sandbox/engine (PATH, HOME, LD_*, BASH_ENV, …) ditolak.
- API `GET/PUT /projects/{id}/run-profiles`; `POST /execution/run|build` menerima `profile`, `env`, `cwd`
  (nilai request menang atas profil). `path` boleh kosong bila profil menentukan file.
- APK: Code Editor › ⋮ › **Run profile…** (tambah/ubah/hapus, pilih aktif), label `▶ nama-profil` di toolbar.

## 1.10.0 — 2026-12-02
### Ditambah
- **Language server & formatter untuk 6 bahasa baru** — autocomplete, error langsung di editor, ke definisi,
  referensi, rename, info simbol, outline, dan Format kode:
  | Bahasa | LSP | Formatter |
  |---|---|---|
  | Rust | rust-analyzer (+ rust-src untuk std) | rustfmt (edisi dari `Cargo.toml`, `rustfmt.toml` dihormati) |
  | Dart | `dart language-server` | `dart format` |
  | Zig | zls (versi dicocokkan dengan zig) | `zig fmt` |
  | Lua | lua-language-server | StyLua (`stylua.toml` dihormati) |
  | Ruby | ruby-lsp (diagnostik pull diubah proxy jadi push) | rufo |
  | Perl | PerlNavigator | perltidy (`.perltidyrc` dihormati) |
- `backend/services/editor_tools.py`: pemasang alat editor tanpa sudo ke `.lsp/` (komponen Rust ke toolchain-nya).
  Otomatis ikut terpasang saat bahasa dipasang dari aplikasi; `install_runtimes.sh` memasang untuk bahasa yang
  runtimenya sudah ada; CLI `python -m backend.services.editor_tools status|install|install-available`.
- API `POST /system/runtimes/{id}/tools`; daftar bahasa kini memuat `editor_tools` (status LSP & formatter).
- APK: Monitor › Bahasa pemrograman menampilkan "Editor: <lsp> ✓ · <formatter> ✓" dan tombol **Pasang alat**.
### Diperbaiki
- Proxy LSP mematikan server yang tidak keluar sendiri setelah `exit` (lua-language-server) dalam 3 detik.

## 1.9.0 — 2026-12-01
### Ditambah
- **7 bahasa baru** (total 18 engine), lengkap dengan run, cek error (build), template proyek, warna sintaks, snippet,
  dan error yang bisa diklik di layar Output:
  - **TypeScript** — cek tipe `tsc --noEmit` (atau `tsconfig.json` proyek), dijalankan dengan `tsx` (enum/namespace
    didukung). `.ts .mts .cts`.
  - **Rust** — satu file `rustc --edition 2021`, atau proyek Cargo (`Cargo.toml` → `cargo build` / `cargo run`,
    offline kecuali jaringan job diizinkan).
  - **Lua 5.4**, **Perl 5**, **Ruby** — cek sintaks (`loadfile` / `perl -c` / `ruby -wc`) lalu dijalankan.
  - **Dart** — `dart compile kernel` (cek error) lalu `dart run app.dill`.
  - **Zig** — `zig build-exe`, atau `zig build run` bila ada `build.zig`.
- **Pemasang tanpa sudo** untuk semua bahasa baru (Monitor › Bahasa pemrograman, `install.sh --runtimes`, atau CLI):
  TypeScript (npm: typescript, tsx, @types/node; Node.js ikut dipasang bila belum ada), Rust stabil resmi
  (rustc, cargo, rust-std), Dart SDK stabil, Zig stabil; Lua 5.4 dan Ruby dikompilasi dari sumber resmi.
  Perl lewat apt (bawaan hampir semua Linux). Arsip `.zip` dan `.tar.xz` kini didukung.
- Editor: warna sintaks Rust, Lua, Perl, Ruby, Dart, Zig, TOML; snippet dan outline untuk bahasa baru.
- APK: pilihan template proyek bahasa baru; parser error untuk tsc, rustc/cargo, Perl, Lua, Zig, Ruby, Dart.

## 1.8.0 — 2026-12-01
### Ditambah
- **Instal di mana saja**: batas sumber daya (job bersamaan, RAM per program, sisa RAM minimum, jumlah terminal)
  dihitung otomatis dari RAM & CPU mesin. Diuji di Raspberry Pi 3 B+ 1 GB. Nilai di `coding_server.env` tetap
  menimpa; `auto` atau kosong = otomatis. Profil tampil di Monitor.
- **Mode instalasi permanen atau manual** (`install.sh` menanyakan; atau `--permanent` / `--manual`). Ganti kapan
  saja dengan `scripts/autostart.sh on|off|status`.
- **Pilihan AI saat instalasi**: offline (llama-server lokal/LAN/Tailscale, mode router dideteksi otomatis) atau
  online (OpenAI, OpenRouter, Groq, DeepSeek, Anthropic, Gemini, custom). Koneksi "Dari konfigurasi server"
  mengikuti `CS_AI_*` setiap start (`CS_AI_KIND` baru: auto/openai/llama_router/anthropic/gemini).
- **Bahasa pemrograman dipilih sendiri** — Monitor › Bahasa pemrograman: centang hijau = terpasang, centang bahasa
  yang belum ada lalu Instal; log pemasangan tampil langsung; runtime yang dipasang dari aplikasi bisa dihapus.
  Node.js LTS, Go, JDK 21, .NET 8, PHP 8.3 tanpa sudo (`~/.local/opt`); C/C++ via apt bila ada sudo.
  API `/system/runtimes` (+ `/install`, `/{id}/remove`, `/job`); CLI `python -m backend.services.runtime_service`.
- `scripts/envset.py`: ubah kunci `coding_server.env` dengan aman (dipakai installer).

### Diubah
- `install_runtimes.sh` kini hanya memasang alat editor (LSP & formatter); .NET & PHP tidak lagi dipasang otomatis.
- `uninstall.sh --remove-runtimes` juga menghapus Node.js, Go, dan JDK yang dipasang CODING_SERVER.

## 1.7.4 — 2026-11-29
### Diubah
- **Warna Code Editor** (Editor gelap, preset One Dark/Dracula/…/Kertas, kembalikan warna otomatis) pindah dari
  Pengaturan → Warna ke **Code Editor → ⋮ → Pengaturan editor**.
- Kartu **Tema Terminal** dihapus dari Pengaturan → Warna (sudah ada di **Terminal → ⚙**).
- Pengaturan → Warna kini hanya berisi warna tampilan aplikasi.

## 1.7.3 — 2026-11-29
### Ditambah
- **Ikon Git di Project Explorer** (⟳) — muncul **hanya** untuk proyek repo Git yang remote `origin`-nya ke GitHub
  (hasil clone); proyek lokal biasa tidak menampilkannya. Badge = jumlah file berubah + commit belum di-push.
- Panel Git cepat: **Simpan & Push ke GitHub** (commit semua + push sekali ketuk, pesan commit boleh kosong →
  otomatis "Update dari Coding Server <tanggal>"), Pull, Commit saja, Push saja, Diff, Riwayat, pintasan ke Git lengkap.
  Memperingatkan file editor yang belum disimpan dan memberi petunjuk bila GitHub menolak login.
- `GET /git/status` kini juga mengirim `branch_name`, `upstream`, `ahead`, `behind`, `remote_url` (tanpa kredensial),
  `remote_host`, `github`.

## 1.7.2 — 2026-11-29
### Diubah
- Menu **"Model AI" → "AI Pengaturan"**, urutan: AI Chat · AI Agent · AI Pengaturan (ikon tetap).
- Jenis & ukuran huruf **kode** kini diatur di tempatnya: Code Editor → ⋮ → Pengaturan editor, dan Terminal → ⚙.
- Pengaturan → **Font** = huruf **tampilan aplikasi**: Bawaan (Roboto), Inter, Poppins, Nunito, Open Sans, Lato,
  Serif (TTF dibundel, SIL OFL) dan ukuran teks Kecil / Normal / Besar / Sangat besar.

## 1.7.1 — 2026-11-29
### Diubah
- **Pengaturan disusun ulang**: hanya 1 · Profil, 2 · Manajer akun, 3 · Pembaruan aplikasi, 4 · Font, 5 · Warna.
  Perilaku editor pindah ke Code Editor → ⋮ → **Pengaturan editor**; kartu AI dihapus (ada di Model AI);
  **Backup** pindah ke Server Monitor.
- **Profil**: latar profil di belakang foto (10 gradasi atau warna tema, disimpan di server `users.cover`),
  **ketuk foto = tampilan penuh** (cubit untuk memperbesar).
### Ditambahkan
- **Jenis huruf** Code Editor & Terminal: JetBrains Mono, Fira Code (ligatur), Source Code Pro, Ubuntu Mono,
  Roboto Mono, IBM Plex Mono (dibundel, lisensi SIL OFL), atau bawaan sistem — Pengaturan → Font.
- Pengaturan → Warna: tema aplikasi, preset warna Code Editor, tema Terminal di satu tempat.
### Diperbaiki
- **Terminal susah digeser**: gulir satu jari kini ditangani sendiri dengan momentum (xterm.js hampir tidak punya
  gulir sentuh di Android); di less/vim/top geser = tombol ↑/↓.
- Akun tertaut: pesan jelas bila Client ID belum diisi ("admin utama (akun @admin) harus mengisi Client ID").

## 1.7.0 — 2026-11-28
### Ditambahkan
- **Akun tertaut GitHub & Google** (Pengaturan → Akun tertaut), lewat OAuth *device flow* (tanpa domain publik):
  aplikasi menampilkan kode → buka github.com/login/device atau google.com/device → setujui.
  `POST /auth/identities/{github|google}/link`, `GET /auth/identities/flows/{id}`, `GET/DELETE /auth/identities…`.
- **Email profil = email aktif**: hanya boleh salah satu email terverifikasi dari akun tertaut (✓ terverifikasi);
  email ketikan ditolak (`email_unverified`). Email lama tetap tersimpan, ditandai "belum terverifikasi".
- **GitHub untuk push**: opsi "Izinkan push" menyimpan token (terenkripsi) sebagai kredensial Git github.com —
  Commit semua → Push langsung jalan tanpa token manual. Lepas tautan ikut menghapus token itu.
- **Commit atas nama sendiri**: nama tampilan & email terverifikasi dipakai sebagai author/committer Git
  (sebelumnya `username@coding-server.local`), sehingga commit tampil di profil GitHub.
- Admin utama mengisi Client ID GitHub OAuth App (Enable Device Flow) dan Client ID+secret Google
  ("TVs and Limited Input devices") di aplikasi (`PUT /auth/oauth/config`, secret terenkripsi) atau lewat env
  `CS_GITHUB_CLIENT_ID`, `CS_GOOGLE_CLIENT_ID`, `CS_GOOGLE_CLIENT_SECRET`.
### Database
- Tabel `user_identities`, kolom `users.email_verified` (migrasi otomatis).

## 1.6.2 — 2026-11-28
### Ditambahkan
- Project Explorer: **Buka di terminal** (ikon terminal di toolbar = akar proyek; menu ⋮ folder/file = folder itu).
  Tab sesi menampilkan nama foldernya.
- Terminal: `pip install …` otomatis memakai `.venv` di akar proyek (dibuat saat pertama dipakai) — pip sistem
  Debian menolak instal ("externally-managed-environment"); perintah **`deps`** memasang semua dependensi folder
  (requirements.txt / pyproject.toml, package.json, go.mod, composer.json). `npm`, `go get` langsung bisa.
### Keamanan
- File rc terminal ditulis server di folder yang hanya-baca di sandbox (tidak bisa diubah pengguna lain).

## 1.6.1 — 2026-11-28
### Ditambahkan
- Code Editor: tombol **⌨ buka/tutup keyboard** (toolbar & baris tombol ekstra) dan pengaturan **"Ketuk kode =
  keyboard muncul"** (Pengaturan → Editor / menu ⋮). Mati: ketukan hanya memindah kursor untuk membaca kode.
### Diperbaiki
- Menggeser kode untuk membaca tidak lagi memunculkan keyboard.
- **AI Chat tidak berhenti saat aplikasi ditutup / HP mati / layar terkunci**: jawaban dibuat di server sebagai
  pekerjaan tersendiri, disimpan ke percakapan, dan aplikasi menyambung lagi otomatis (⏳ di daftar percakapan).
  Sebelumnya jawaban dibatalkan, dan bila HP mati mendadak model lokal bisa tetap sibuk sehingga pertanyaan
  berikutnya tampak macet. Satu jawaban berjalan per pengguna; Stop dan "Paksa lepas" tetap menghentikannya.

## 1.6.0 — 2026-11-28 (IDE)
Fokus: Code Editor menjadi IDE yang lengkap untuk HP.
### Ditambahkan
- **Baris tombol ekstra** di atas keyboard: Tab/Shift-Tab, kurung & simbol (berpasangan otomatis), panah, Home/End,
  komentar, saran kode, duplikat & hapus baris.
- **Simpan otomatis** 2 dtk setelah berhenti mengetik; **tab terbuka dipulihkan** saat aplikasi dibuka lagi;
  **Buka file cepat** (`GET /files/list`, urutan nama → path → fuzzy).
- **Format kode** (`POST /files/format`): clang-format (C/C++/Java/C#), ruff (Python), prettier
  (JS/TS/CSS/HTML/JSON/YAML/Markdown), gofmt — di sandbox, menghormati `.clang-format`, `.prettierrc`, `pyproject.toml`.
- **Ganti nama simbol** & **cari semua referensi** lintas file (LSP; C/C++ menganalisis file proyek dulu),
  **petunjuk parameter** saat mengetik `(`/`,`, **panel Masalah** (penghitung ⛔/⚠ + daftar, lompat ke baris).
- **Language server baru**: JavaScript/TypeScript, Go (gopls), PHP (intelephense), HTML, CSS, JSON, Bash —
  selain C/C++ (clangd) dan Python (pyright). Semua di sandbox, dipasang `install_runtimes.sh`.
- **Cari & ganti di seluruh proyek** (`POST /files/grep`, `POST /files/replace`): teks/regex, huruf besar-kecil,
  kata utuh; tiap file yang diganti tercatat di riwayat versi.
- **Penanda baris Git** (ditambah/diubah/dihapus vs HEAD, termasuk perubahan belum disimpan; `GET /git/head-file`).
- **Outline** bersarang dari LSP + **breadcrumb** fungsi/kelas di kursor; **snippet** per bahasa (saran & menu).
- Uji editor di Chromium headless (`web_editor/test`, juga di CI).
### Diperbaiki
- Riwayat versi file dibatasi 50 versi per file (sebelumnya tumbuh tanpa batas).
- `install_runtimes.sh` memasang ulang clangd setiap kali dijalankan.
- Bundel editor: teks `</script>` di dalam kode tidak lagi memutus tag `<script>` inline.

## 1.5.0 — 2026-11-28 (rilis stabil)
### Ditambahkan
- **Profil pengguna**: foto profil (lama dihapus saat diganti), nama tampilan, email, bio; profil aktif di Dashboard
  & menu samping. **Admin utama (root) terkunci** sebagai akun pemulihan; sandinya hanya dari server.
- **Izin per kelompok**: hak baru `users`, `ai_manage`, `system` (khusus root). Admin biasa tanpa backup/proses/audit;
  hak tambahan `admin`/`users` hanya bisa diberi root. APK **menyembunyikan** menu, tab, dan tombol yang tidak diizinkan
  (drawer, Model AI, Backup, proses server, Explorer, Proyek, Editor).
- **Instal dependensi di sandbox** (pip ke `.venv` proyek, npm, go, composer) + tool agen `install_deps`.
- **Konteks model** llama-server (bawaan & per model) dari APK lewat file preset, tanpa restart.
- **Paksa lepas semua model dari RAM**: menjeda task AI Agent dari checkpoint dan menghentikan Uji Model.
- **Batas langkah per task** AI Agent diatur dari APK.
- Warna latar tampilan (7 pilihan), README ditulis ulang.
### Diperbaiki
- AI Agent: isi `write_file` yang rusak dipulihkan; konteks penuh → riwayat dipadatkan & diulang; galat berulang
  memicu eskalasi; jeda langsung berhenti walau model sedang berpikir; task lanjutan memakai prompt terbaru;
  cek otomatis sintaks & fungsi ganda setelah menulis kode; `finish` ditolak bila kode masih rusak.
- APK: upload foto profil selalu gagal; detail AI Agent tidak bisa digulir; log terbaru kini di atas.
- Backup menyertakan foto profil & sandi admin utama (izin 0600 saat restore).
- Tes LSP kadang gagal `CancelledError` (penutupan WebSocket kini rapi).

## 1.4.0 — 2026-11-24
### Keamanan
- **P0** Pencarian isi file tidak lagi membaca lewat symlink (sebelumnya symlink ke `~/.ssh/...` membocorkan isi).
- **P0** HTTP client: IP diperiksa saat koneksi TCP dibuat (anti DNS rebinding); klasifikasi IPv4-mapped IPv6, NAT64,
  6to4, CGNAT. Uji regresi di `test_security_regressions.py`.
### Ditambahkan
- **AI Coding Agent** (`/api/v1/agent/*`, layar **Agent Tasks** di APK): task persisten dengan rencana, tool
  ber-izin (baca/cari/edit via proposal/build/run/test/git), menunggu persetujuan sebelum menjalankan kode,
  perbaikan berulang, laporan (fakta terverifikasi server vs ringkasan AI), jeda/lanjut/batal/ulangi, pulih saat
  server restart. Lihat `docs/AI_AGENT.md`.
- **Risiko proposal AI** LOW/MEDIUM/HIGH; HIGH tidak pernah auto-apply dan butuh konfirmasi (dialog di APK).
- Deteksi perintah uji (pytest/unittest, go test, npm test, make test) + `ExecutionService.submit_command`.
- Menu APK dikelompokkan (Workspace, Development, AI Development, Project Tools, Server, System).
- Dokumen audit: `PROJECT_AUDIT.md`, `SECURITY_REVIEW.md`, `FEATURE_STATUS.md`, `ROADMAP.md`.
### Database
- Skema v3: tabel `agent_tasks`, `agent_events`; kolom `risk`, `risk_reasons`, `task_id` di `ai_proposals`
  (migrasi otomatis, data lama tetap; diuji pada DB v2).

## 1.3.0 — 2026-11-23
### Ditambahkan
- **Language server (LSP)**: clangd 22 (C/C++) dan pyright (Python) di Pi, lewat WebSocket `/ws/lsp`, di dalam
  sandbox bubblewrap (proyek read-only, tanpa jaringan, path asli disamarkan). Editor: autocomplete dari LSP,
  error/peringatan saat mengetik, **Info simbol di kursor**, **Ke definisi** lintas file (membuka file tujuan).
  Sakelar di Pengaturan → Editor. Dipasang otomatis tanpa sudo oleh `install_runtimes.sh`.
- **Build C/C++ multi-file**: CMake (Ninja, compile_commands.json), Makefile (`make run` / executable terbaru),
  dan mode otomatis multi-file dengan deteksi `main()`.
- **AI mengubah file proyek**: proposal dari jawaban AI (file utuh atau SEARCH/REPLACE toleran spasi/indentasi),
  kartu diff Terapkan/Tolak/Batalkan di aplikasi, sakelar terapkan otomatis, tab editor dimuat ulang, proposal basi
  ditolak, editan bisa dibatalkan.
### Diperbaiki
- Pesan error job tampil sebagai `\n` literal di output.

## 1.2.0 — 2026-11-23 (Android)
### Ditambahkan
- **Pilihan tema aplikasi** (Pengaturan → Tampilan): mode Ikuti sistem / Gelap / Terang, 11 warna aksen (Biru, Teal,
  Hijau, Ungu, Nila, Oranye, Merah, Merah muda, Kuning, Abu-abu, **Dinamis** = Material You dari wallpaper, Android 12+),
  dan latar **hitam pekat AMOLED**. Ikon status bar menyesuaikan tema. Disimpan di DataStore.
- **Preset warna editor** di dialog Warna editor: One Dark, Dracula, Monokai, Nord, Solarized Gelap/Terang,
  GitHub Gelap/Terang, Hitam AMOLED, Kertas (sekaligus memilih editor gelap/terang).
- Unit test tema (`ThemeTest`).

## 1.1.1 — 2026-11-23
### Ditambahkan
- `scripts/uninstall.sh`: hapus service systemd (system/user) + cron autostart, hentikan proses tersisa, bersihkan
  `.venv`, log, cache, PID, `__pycache__`. Opsi `--purge` (hapus data setelah backup akhir terverifikasi),
  `--remove-runtimes`, `--remove-repo`, `--dry-run`, `-y`. Penghapusan dibatasi ke folder instalasi.
- `CS_SERVICE_NAME` untuk menjalankan instalasi kedua (mis. uji) berdampingan dengan nama service berbeda.
- `install_runtimes.sh` mencatat runtime yang dipasangnya (`deployment/configuration/.installed_runtimes`).
### Diperbaiki
- Skrip mengenali unit systemd hanya dari namanya: `stop.sh`/`start.sh` dari salinan lain bisa mematikan service
  utama, dan installer salinan bisa menimpa unit-nya. Kini unit dianggap milik instalasi ini hanya bila `ExecStart`
  menunjuk ke folder ini; installer menolak menimpa unit milik folder lain.
- Pembersihan cron hanya menghapus baris milik folder ini (sebelumnya semua baris ber-marker).
- `status.sh` tidak lagi membuat ulang folder `logs/`/`workspace/` dan memberi pesan jelas bila venv tidak ada.
- Versi backend (`/system/health`) masih 1.0.0 padahal rilis 1.1.0 → kini 1.1.1.

## 1.1.0 — 2026-11-20
### Ditambahkan
- **AI Chat & Model AI** (konsep seperti ai_asisten): koneksi **lokal** (llama-server mode router di Pi, Ollama, server
  OpenAI-compatible lain) dan **online** (OpenAI, OpenRouter, Groq, DeepSeek, Anthropic, Google Gemini, custom).
  Alur: pilih Lokal/Online → koneksi → model → **Terapkan**. Model lokal dimuat saat diterapkan, model lama dibongkar,
  dan dibongkar otomatis bila idle (default 15 menit). API key terenkripsi, tidak pernah dikirim ke HP.
- Chat streaming via WebSocket `/ws/ai/chat` (proses berpikir model ditampilkan terpisah), riwayat percakapan per
  pengguna, sertakan file yang terbuka di editor sebagai konteks, blok kode bisa disalin / disisipkan ke editor,
  tombol "Tanya AI tentang error ini" di Build Output.
- Info versi APK di header menu samping (selain di Pengaturan → Pembaruan aplikasi).
### Diperbaiki
- Editor tidak bisa mengetik di sebagian HP: CodeMirror di Android memakai API EditContext yang input keyboard-nya
  tidak sampai ke editor pada sebagian WebView/keyboard → dimatikan (pakai contenteditable). WebView editor/terminal
  kini memakai context Activity + fokus saat disentuh; konten diberi `imePadding` (Android 15 edge-to-edge) agar baris
  yang diketik tidak tertutup keyboard; editor tanpa file terbuka kini read-only dengan petunjuk + tombol **File baru**.


## 1.0.0 — 2026-11-20
### Ditambahkan
- Backend FastAPI modular: auth (scrypt, JWT access/refresh rotasi, pencabutan, rate limit), izin berbasis peran, audit log.
- File & project manager aman (traversal/symlink), tulis atomik, deteksi konflik, riwayat versi & restore, favorit, file terakhir, pencarian.
- Execution manager: antrean, batas job bersamaan, cek RAM, timeout, watchdog RAM, rlimit, batas output, cancel, stdin, streaming WebSocket, riwayat.
- 11 engine: Python, Node.js, PHP, Go, C, C++, Java, C#, SQLite, HTML/CSS (pratinjau), Bash — semuanya lolos uji di Raspberry Pi 5 ARM64.
- Sandbox bubblewrap untuk eksekusi, terminal, dan Git.
- Terminal PTY multi-sesi lewat WebSocket.
- Database manager SQLite, Git manager (token terenkripsi), HTTP client anti-SSRF, system monitor, backup/restore terverifikasi + backup harian otomatis, fondasi AI agent.
- Web editor CodeMirror 6 + terminal xterm.js (bundel offline).
- Aplikasi Android (Compose) lengkap 12 halaman, update otomatis dari GitHub Releases, CI build APK + uji kontrak API.
- Skrip instalasi, systemd (system & user), health check, backup CLI, dokumentasi.

### Diperbaiki selama pengujian
- Terminal: `pty.fork()` di proses multi-thread → `subprocess` + `setsid --ctty`; `remove_reader` sebelum `close(fd)` (fd pidfd dicuri callback terminal sehingga eksekusi berikutnya menggantung).
- Engine memakai path asli executable (symlink di `~/.local/bin` tidak ada di sandbox).
- .NET: lock `~/.dotnet/corefx` writable & W^X dimatikan (SIGXFSZ).
- Pemisahan pernyataan SQL per karakter `;` (bukan per baris).
