package id.codingserver.android.ui.home

import androidx.compose.ui.graphics.Color
import id.codingserver.android.ui.theme.MenuIconStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Kelompok menu beranda (tiap kelompok paling banyak 4 menu = satu baris di HP). Warna aksen per kelompok konstan (tidak ikut palet aksen pengguna) supaya ikon
 * mudah dikenali; varian terang dipakai saat aplikasi bertema terang (kontras di latar putih).
 */
enum class MenuGroup(
    val title: String,
    val fgDark: Color, val bgDark: Color,
    val fgLight: Color, val bgLight: Color,
) {
    WORKSPACE("Proyek", Color(0xFF8AB4F8), Color(0xFF1E2A3D), Color(0xFF1A56C4), Color(0xFFDCE8FD)),
    DEVELOPMENT("Jalankan & uji", Color(0xFF81C995), Color(0xFF1C2E23), Color(0xFF1B6E36), Color(0xFFDCF2E2)),
    AI("AI", Color(0xFFC58AF9), Color(0xFF2C2140), Color(0xFF7B2CBF), Color(0xFFEEDFFC)),
    TOOLS("Data & server", Color(0xFFFDB16E), Color(0xFF3A2A1A), Color(0xFF9A4E00), Color(0xFFFDE8D2)),
    SYSTEM("Aplikasi", Color(0xFF78D9EC), Color(0xFF173238), Color(0xFF00687F), Color(0xFFD6F2F8));

    fun fg(dark: Boolean) = if (dark) fgDark else fgLight
    fun bg(dark: Boolean) = if (dark) bgDark else bgLight
}

/**
 * Satu tujuan navigasi. [label] = teks pendek di bawah ikon beranda, [title] = judul bilah atas layar itu.
 * [perm] = hak yang dibutuhkan; item disembunyikan bila pengguna tidak punya hak itu.
 * [keywords] = nama lama & kata lain, hanya untuk pencarian.
 */
data class MenuSpec(
    val route: String,
    val label: String,
    val group: MenuGroup,
    val perm: String? = null,
    val title: String = label,
    val keywords: String = "",
)

/** Daftar menu bersama: grid beranda, panel cepat, dan judul bilah atas memakai sumber yang sama. */
object HomeMenu {
    const val HOME = "home"
    const val EXIT_LABEL = "Keluar aplikasi"

    val ITEMS: List<MenuSpec> = listOf(
        MenuSpec("projects", "Proyek", MenuGroup.WORKSPACE, keywords = "clone template baru"),
        MenuSpec("explorer", "File", MenuGroup.WORKSPACE, keywords = "Project Explorer folder upload unduh"),
        MenuSpec("editor", "Editor", MenuGroup.WORKSPACE, keywords = "Code Editor kode"),
        MenuSpec("git", "Git", MenuGroup.WORKSPACE, perm = "write", keywords = "commit push pull branch"),
        MenuSpec("terminal", "Terminal", MenuGroup.DEVELOPMENT, perm = "terminal", keywords = "shell bash"),
        MenuSpec("output", "Output", MenuGroup.DEVELOPMENT, title = "Output program", keywords = "Build Output hasil jalan log"),
        MenuSpec("tests", "Tes", MenuGroup.DEVELOPMENT, perm = "execute", title = "Tes proyek", keywords = "Testing Center uji"),
        MenuSpec("http", "HTTP", MenuGroup.DEVELOPMENT, perm = "execute", title = "HTTP Client", keywords = "api request"),
        // Uji Model & Profil Model ada di dalam Model AI (Laboratorium & Konfigurasi), bukan menu terpisah.
        MenuSpec("ai_chat", "Chat", MenuGroup.AI, perm = "execute", title = "AI Chat"),
        MenuSpec("agent", "Agent", MenuGroup.AI, perm = "execute", title = "AI Agent", keywords = "task tugas"),
        MenuSpec("ai_models", "Model", MenuGroup.AI, title = "Model AI", keywords = "AI Pengaturan uji profil benchmark"),
        MenuSpec("database", "Database", MenuGroup.TOOLS, keywords = "sqlite sql"),
        MenuSpec("dashboard", "Ringkasan", MenuGroup.TOOLS, title = "Ringkasan server", keywords = "Dashboard aktivitas"),
        MenuSpec("monitor", "Monitor", MenuGroup.TOOLS, title = "Monitor server", keywords = "Server Monitor cpu ram bahasa backup"),
        MenuSpec("servers", "Server", MenuGroup.TOOLS, title = "Server", keywords = "Koneksi Server ganti"),
        MenuSpec("settings", "Pengaturan", MenuGroup.SYSTEM, keywords = "tema font akun"),
    )

    fun allowed(spec: MenuSpec, perms: Collection<String>) = spec.perm == null || spec.perm in perms

    fun visible(perms: Collection<String>): List<MenuSpec> = ITEMS.filter { allowed(it, perms) }

    fun isAllowed(route: String, perms: Collection<String>): Boolean =
        ITEMS.firstOrNull { it.route == route }?.let { allowed(it, perms) } ?: true

    /** Cocokkan teks cari (tanpa beda huruf besar/kecil) dengan label, judul, atau awal kata kunci. Kosong = semua. */
    fun matches(spec: MenuSpec, query: String): Boolean {
        val q = query.trim()
        return q.isEmpty() || spec.label.contains(q, ignoreCase = true) || spec.title.contains(q, ignoreCase = true) ||
            " ${spec.keywords}".contains(" $q", ignoreCase = true)
    }

    fun search(items: List<MenuSpec>, query: String): List<MenuSpec> = items.filter { matches(it, query) }

    /** Item dikelompokkan per [MenuGroup] sesuai urutan enum; kelompok kosong dibuang. */
    fun grouped(items: List<MenuSpec>): List<Pair<MenuGroup, List<MenuSpec>>> =
        MenuGroup.entries.mapNotNull { g -> items.filter { it.group == g }.takeIf { it.isNotEmpty() }?.let { g to it } }

    /** Judul bilah atas untuk rute; null bila rute tidak ada di menu. */
    fun titleFor(route: String?): String? = ITEMS.firstOrNull { it.route == route }?.title
}

/** Warna ikon (fg) & kotak ikon (bg) untuk satu item menu. */
data class IconColors(val fg: Color, val bg: Color)

/** Perhitungan warna ikon menu (fungsi murni; diuji di HomeMenuTest). */
object MenuColors {
    /** Kontras minimum ikon terhadap kotaknya (WCAG AA teks normal). */
    const val MIN_CONTRAST = 4.5

    private fun channel(c: Float): Double = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    fun luminance(c: Color): Double = 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    fun contrast(a: Color, b: Color): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    fun mix(a: Color, b: Color, t: Float) = Color(
        red = a.red + (b.red - a.red) * t, green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t, alpha = 1f,
    )

    /** Gelapkan (latar terang) atau terangkan (latar gelap) [fg] sedikit demi sedikit sampai kontras ≥ [min]. */
    fun ensureContrast(fg: Color, bg: Color, min: Double = MIN_CONTRAST): Color {
        if (contrast(fg, bg) >= min) return fg
        val toward = if (luminance(bg) > 0.18) Color.Black else Color.White
        var t = 0.05f
        while (t <= 1f) {
            val c = mix(fg, toward, t)
            if (contrast(c, bg) >= min) return c
            t += 0.05f
        }
        return toward
    }

    /**
     * [primary]/[surface] dari colorScheme aktif. Mode "Ikut tema": ikon = primary, kotak = surface yang diwarnai
     * primary (primaryContainer bawaan skema statis aplikasi tidak mengikuti palet aksen, jadi diturunkan sendiri).
     */
    fun forGroup(group: MenuGroup, style: MenuIconStyle, dark: Boolean, primary: Color, surface: Color): IconColors =
        when (style) {
            MenuIconStyle.COLORFUL -> IconColors(group.fg(dark), group.bg(dark))
            MenuIconStyle.THEMED -> {
                val bg = mix(surface, primary, if (dark) 0.22f else 0.16f)
                IconColors(ensureContrast(primary, bg), bg)
            }
        }
}
