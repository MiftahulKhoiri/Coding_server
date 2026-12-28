package id.codingserver.android.ui.settings

/** Halaman Pengaturan. [perm] = hak yang dibutuhkan agar kategori tampil. */
enum class SettingsPage(val key: String, val title: String, val perm: String? = null) {
    ACCOUNT("akun", "Profil & akun tertaut"),
    USERS("pengguna", "Sesi & pengguna"),
    LOOK("tampilan", "Tampilan"),
    EDITOR("editor", "Editor & terminal"),
    AI("ai", "AI & animasi"),
    SERVER("server", "Server & sandbox"),
    BACKUP("cadangan", "Cadangan server", "system"),
    UPDATE("pembaruan", "Pembaruan aplikasi");

    companion object { fun of(key: String?) = entries.firstOrNull { it.key == key } }
}

/** Satu pengaturan yang bisa dicari. [keywords] = kata lain yang mungkin diketik pengguna. */
data class SettingEntry(val title: String, val page: SettingsPage, val keywords: String = "", val perm: String? = null)

/** Isi Pengaturan untuk daftar kategori & pencarian (fungsi murni; diuji di SettingsCatalogTest). */
object SettingsCatalog {
    val ENTRIES = listOf(
        SettingEntry("Nama, foto, bio", SettingsPage.ACCOUNT, "profil avatar latar email"),
        SettingEntry("Ganti sandi", SettingsPage.ACCOUNT, "password kata sandi"),
        SettingEntry("Akun GitHub & Google", SettingsPage.ACCOUNT, "tautkan oauth push client id"),
        SettingEntry("Keluar dari akun", SettingsPage.USERS, "logout sesi"),
        SettingEntry("Kelola pengguna", SettingsPage.USERS, "tambah peran admin reset sandi", "users"),
        SettingEntry("Mode terang atau gelap", SettingsPage.LOOK, "tema dark light amoled hitam"),
        SettingEntry("Warna tema & latar", SettingsPage.LOOK, "aksen background dinamis"),
        SettingEntry("Warna ikon menu", SettingsPage.LOOK, "warna-warni ikut tema"),
        SettingEntry("Jenis & ukuran huruf", SettingsPage.LOOK, "font teks besar kecil"),
        SettingEntry("Huruf & warna editor", SettingsPage.EDITOR, "font kode word wrap tab"),
        SettingEntry("Simpan otomatis", SettingsPage.EDITOR, "autosave"),
        SettingEntry("Bantuan kode pintar", SettingsPage.EDITOR, "language server lsp autocomplete"),
        SettingEntry("Tampilan & tombol terminal", SettingsPage.EDITOR, "termux esc ctrl kursor keyboard"),
        SettingEntry("Animasi berpikir AI", SettingsPage.AI, "live gaya"),
        SettingEntry("Model & izin agent", SettingsPage.AI, "ai pengaturan profil api"),
        SettingEntry("Ganti server", SettingsPage.SERVER, "koneksi alamat"),
        SettingEntry("Batas waktu & RAM program", SettingsPage.SERVER, "sandbox timeout memori", "system"),
        SettingEntry("Akses internet program", SettingsPage.SERVER, "sandbox jaringan", "system"),
        SettingEntry("Buat cadangan", SettingsPage.BACKUP, "backup restore", "system"),
        SettingEntry("Periksa versi baru", SettingsPage.UPDATE, "update apk versi"),
    )

    fun pages(perms: Collection<String>): List<SettingsPage> = SettingsPage.entries.filter { it.perm == null || it.perm in perms }

    fun search(query: String, perms: Collection<String>): List<SettingEntry> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val allowed = pages(perms)
        return ENTRIES.filter { e ->
            e.page in allowed && (e.perm == null || e.perm in perms) &&
                (e.title.contains(q, true) || e.keywords.contains(q, true) || e.page.title.contains(q, true))
        }
    }
}
