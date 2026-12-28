# Aplikasi Android

Kotlin + Jetpack Compose (Material 3), Retrofit + OkHttp (REST & WebSocket), kotlinx.serialization,
DataStore (konfigurasi), EncryptedSharedPreferences + **Android Keystore** (token, tidak pernah plaintext).
Editor = WebView memuat `assets/web/editor.html` (CodeMirror 6, dibundel dari `web_editor/`, tanpa CDN);
Terminal = WebView `assets/web/terminal.html` (xterm.js). minSdk 26 (Android 8.0), targetSdk 35.

## Halaman
| Halaman | Fungsi (semuanya memanggil backend nyata) |
|---|---|
| Koneksi Server | tambah/ubah/hapus server, tes koneksi (`/system/health`), hubungkan/putuskan, status online/offline |
| Login | `/auth/login`; token disimpan terenkripsi; refresh otomatis (rotasi) saat 401 |
| Dashboard | IP server, CPU/RAM/disk/suhu, jumlah proyek, eksekusi aktif, proyek terbaru (`/monitor/dashboard`, refresh 5 dtk) |
| Proyek | daftar, buat (dengan template bahasa), hapus, clone dari Git |
| Project Explorer | pohon folder (lazy), buka, buat file/folder, ganti nama, salin, pindah, hapus, cari nama/isi, favorit, refresh, jalankan; **unggah dari HP & unduh ke HP** (lihat di bawah) |
| Code Editor | banyak tab, simpan (deteksi konflik SHA-256), simpan sebagai, run, build, undo/redo, cari & ganti, ke baris, simbol, ke definisi, fold, word wrap, font, tema, riwayat versi/restore |
| Terminal | banyak sesi PTY, xterm.js, tombol ESC/TAB/Ctrl-C/D/Z/L/panah, tutup sesi |
| Build Output | status, fase build/run, stdout/stderr real-time berwarna, stdin, Stop, exit code, durasi, lokasi artefak, error compiler yang bisa diklik (lompat ke baris + diagnostics di editor), riwayat eksekusi, pratinjau HTML |
| AI Chat | chat streaming dengan model aktif, "Berpikir…", proses berpikir bisa dibuka, riwayat percakapan, sertakan file editor, salin / sisipkan kode ke editor |
| Model AI | Lokal/Online → koneksi (tambah/ubah/hapus, API key) → daftar model (status termuat) → Terapkan; status muat, Bongkar model, parameter chat |
| Database | DB pengguna / DB di proyek, buat DB, skema, query mode baca/tulis, tabel hasil, konfirmasi operasi destruktif |
| Git | init, status, commit, pull, push, diff, branch, checkout, remote, token Git (disimpan terenkripsi di server), log |
| HTTP Client | method, URL, header, query, body (json/form/raw), status/waktu/header/body (JSON dirapikan), koleksi tersimpan |
| Server Monitor | CPU per core, RAM, disk, suhu, uptime, jaringan, job, status & versi compiler, proses teratas (admin) |
| Pengaturan | akun & logout, preferensi editor, **periksa & pasang pembaruan APK**, status AI, backup (admin) |

Bila server tidak bisa dihubungi, aplikasi tetap berjalan dan menampilkan banner **OFFLINE** (health dicek
tiap 5–15 detik) — tidak ada data palsu.

## Unggah & unduh file
- **Unggah:** Project Explorer → tombol **+** → *Unggah dari HP* (banyak file sekaligus, semua jenis), atau menu file/folder → *Unggah ke folder ini*,
  atau dari aplikasi lain (Galeri, Files, WhatsApp, …) → *Bagikan* → **Unggah ke Coding Server** → pilih proyek & folder.
- **Unduh:** menu file → *Unduh ke HP* / *Bagikan*; folder → *Unduh ke HP (ZIP)*; seluruh proyek → menu ⋮ → *Unduh proyek (ZIP)*.
  Android 10+ menyimpan ke `Download/CodingServer`; Android 8-9 menanyakan lokasinya. Tidak ada izin penyimpanan yang diminta.
- Nama yang sudah ada ditanyakan: *Ganti*, *Simpan dengan nama baru*, atau *Lewati* (bisa diterapkan ke semua).
- Transfer berjalan satu per satu dan lanjut saat pindah layar; kartu di bawah Explorer menampilkan progres, batal, dan ulangi. Transfer
  berhenti bila aplikasi ditutup, dan bisa terhenti bila Android membekukan aplikasi di latar belakang.
- Batas ukuran diatur di server: `CS_MAX_UPLOAD_MB` (200) dan `CS_MAX_ZIP_MB` (1024). Butuh server 1.30.0+.
- Kode: `data/transfer/` (TransferApi, TransferManager, DeviceFiles) dan `ui/transfer/`. File mengalir tanpa ditampung di RAM; SHA-256 unggahan
  dicocokkan dengan jawaban server.

## Build & rilis otomatis
Workflow `.github/workflows/android.yml` pada setiap push ke `main` yang mengubah `android/**` atau `web_editor/**`:
1. build aset editor (`npm ci && npm run build`),
2. menjalankan backend asli lalu `testDebugUnitTest` (unit test + **uji kontrak API** ke backend),
3. `assembleRelease` (R8/minify), 4. menerbitkan **CodingServer.apk** ke GitHub Release `android-latest`
   dengan judul `Coding Server Android (build #N)`; N = `versionCode`.

Aplikasi membaca rilis itu (Pengaturan → Periksa pembaruan), mengunduh, memverifikasi ukuran & SHA-256,
lalu memasang lewat `PackageInstaller` (Android meminta konfirmasi).

## Penandatanganan APK
- Kunci rilis: `android/signing/release.jks.enc` (AES-256, PBKDF2 600k). Password-nya **tidak** ada di repo;
  salinannya disimpan di Raspberry Pi: `~/.coding_server_signing/ANDROID_KEYSTORE_PASSWORD` (0600).
- Isi secret repo **`ANDROID_KEYSTORE_PASSWORD`** (GitHub → Settings → Secrets and variables → Actions) dengan isi file itu.
- Sebelum secret diisi, CI tetap membuat APK tetapi ditandatangani **kunci debug** (ada peringatan di catatan rilis).
  Setelah secret diisi, tanda tangan berubah → **hapus aplikasi sekali** lalu pasang APK baru; setelah itu update otomatis lancar.

## Build lokal di Raspberry Pi (ARM64)
```bash
cd android
echo "sdk.dir=$HOME/android-sdk" > local.properties
./gradlew -Pcodingserver.localArm64 -Pcodingserver.allowDebugSigning \
  -Pandroid.aapt2FromMavenOverride=$HOME/android-sdk/aapt2-arm64/aapt2 testDebugUnitTest assembleDebug
# uji kontrak ke server lokal:
CS_SERVER_URL=http://127.0.0.1:8800 CS_ADMIN_PASSWORD=... ./gradlew ... testDebugUnitTest
```
`localArm64` memakai compileSdk 34 karena aapt2 ARM64 Debian belum membaca android.jar API 35+; APK resmi tetap dari CI (compileSdk 37.1). Toolchain: AGP 9.5 (Kotlin bawaan AGP, tanpa plugin `kotlin-android`), Gradle 9.6, Kotlin 2.4, JDK 17+.
