# Kit tampilan

Semua layar disusun dari komponen di folder ini. Jangan membuat kartu, baris, menu, atau dialog sendiri; bila ada yang
kurang, tambahkan di sini. Teks: bahasa Indonesia, pendek, tombol diawali kata kerja, tanpa titik tengah (·) sebagai
pemisah dan tanpa emoji.

## Aturan ukuran & warna (`KitTokens.kt`)

- Jarak: `Kit.gutter` tepi layar, `Kit.m` antar kartu, `Kit.s` di dalam kartu. Target sentuh minimal `Kit.touch` (48dp).
- Bentuk: `sheetShape` > `cardShape` > `controlShape` > `wellShape`. `pillShape` hanya untuk status.
- Satu aksen (`primary`). Warna lain hanya untuk makna, lewat `Tone` + `toneColors(tone)`; jangan memakai
  `OkGreen`/`WarnAmber`/`ErrRed` untuk teks (kontrasnya kurang di mode terang).
- Teks beraksen di atas kartu: `accentText()`, teks bahaya: `dangerText()`.
- Gerak: `tween(Kit.FAST)` / `tween(Kit.NORMAL)`. Setelan "hapus animasi" di Android otomatis dipatuhi.

## Bilah atas

Bilah atas digambar kerangka (`ui/nav/AppRoot.kt`): judul dari `HomeMenu`, nama proyek untuk rute di
`NavLogic.PROJECT_ROUTES`. Layar cukup mendaftarkan aksinya. Paling banyak dua `pinned`; sisanya masuk "Lainnya".

```kotlin
ShellBar(listOf(
    KitAction("Muat ulang", Icons.Default.Refresh, pinned = true) { reload++ },
    KitAction("Hapus semua", Icons.Default.Delete, danger = true) { confirm = true },
))
ShellBar(title = "Detail tugas", onBack = { selected = null })   // halaman di dalam satu rute
```

`AppTopBar` langsung hanya di luar kerangka (Server). Editor & terminal punya kepala sendiri (`NavLogic.OWN_HEADER`).

## Pindah layar dari dalam layar

```kotlin
val shell = LocalAppShell.current
shell.open("explorer")     // rute HomeMenu; Kembali pulang ke layar ini
shell.pickProject()        // panel pilih proyek
```

## Komponen

| Kebutuhan | Pakai | Contoh |
|---|---|---|
| Kelompok isi | `SectionCard` | `SectionCard("Beban") { Meter("CPU", 12.0, "12%") }` |
| Daftar yang bisa diketuk | `ListRow` di `SectionCard(padded = false)` atau `LazyColumn` | `ListRow("main.py", supporting = "src", chevron = true) { open() }` |
| Sakelar | `ToggleRow` | `ToggleRow("Simpan otomatis", on, { on = it })` |
| Pilihan 2–8 | `ChoiceChips` dengan `FieldLabel` | `ChoiceChips(modes, mode, { mode = it }) { Text(it.label) }` |
| Pilihan banyak | `ChoiceSheet` (pengganti dropdown) | `ChoiceSheet("Model", list.map { Choice(it, it) }, sel, { sel = it }, close)` |
| Pindah bagian 2–4 | `SegmentedTabs` | `SegmentedTabs(listOf("Output", "Riwayat"), tab, { tab = it })` |
| Menu ⋮ / tekan lama | `ActionSheet` | `ActionSheet(file.name, actions, { menu = false })` |
| Yakin? | `ConfirmSheet` (tombol menyebut aksinya) | `ConfirmSheet("Hapus app.py?", "…", "Hapus file", ::hapus, close)` |
| Isian satu kolom | `InputSheet` | `InputSheet("File baru", "Nama", "Buat file", ::buat, close)` |
| Formulir / isi bebas | `KitSheet` | `KitSheet(close, "Proyek baru") { tutup -> … tutup { simpan() } }` |
| Tombol | `PrimaryButton` (satu per kelompok), `SecondaryButton`, `KitTextButton`, `ButtonRow` | `ButtonRow { SecondaryButton(…, Modifier.weight(1f)); PrimaryButton(…, Modifier.weight(1f)) }` |
| Aksi sejajar berikon | `TileButton` | `TileButton("Jalankan", Icons.Default.PlayArrow, Modifier.weight(1f)) { run() }` |
| Cari | `SearchField` | `SearchField(q, { q = it }, "Cari file")` |
| Status | `StatusPill` | `StatusPill("Gagal", Tone.ERROR)` |
| Rincian nama–nilai | `DetailLine` | `DetailLine("Kernel", info.kernel)` |
| Beban | `Meter` | `Meter("RAM", 41.0, "3,2 GB dari 8 GB")` |
| Ikon awal baris | `IconTile` (kelompok atau `Tone`), `LangTile` (proyek/file) | `LangTile("python", Icons.Default.Folder)` |
| Kosong | `EmptyState` (selalu beri tombol) | `EmptyState(Icons.Default.Science, "Belum ada tes.", actionLabel = "Pilih file", onAction = …)` |
| Butuh proyek | `NoProjectState()` | otomatis untuk rute di `NavLogic.NEEDS_PROJECT` |
| Muat pertama | `LoadingState` | `LoadingState(rows = 3)` |
| Gagal | `ErrorState` | `ErrorState(msg) { reload++ }` |
| Data berkala | `PollEffect` (berhenti di latar belakang) | `PollEffect(client, everyMs = 5_000) { muat() }` |

## Periksa sebelum selesai

Render gelap & terang, skala teks 1.3 dan lebar 360dp: tidak ada teks penting terpotong, tombol utama terjangkau ibu
jari, satu `PrimaryButton` per kelompok, dan setiap aksi berbahaya lewat `ConfirmSheet`.
