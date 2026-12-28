package id.codingserver.android.ui.nav

import id.codingserver.android.ui.home.HomeMenu

/** Lima tujuan tetap di bilah bawah. [root] = layar pertama tujuan itu. */
enum class NavTab(val root: String, val label: String, val perm: String? = null) {
    HOME(HomeMenu.HOME, "Beranda"),
    FILE("explorer", "File"),
    EDITOR("editor", "Editor"),
    TERMINAL("terminal", "Terminal", "terminal"),
    AI("ai_chat", "AI", "execute"),
}

/** Bagian di dalam tujuan AI; dipilih di bilah atas layar AI atau dengan menekan lama ikon AI. */
enum class AiSection(val route: String, val label: String, val perm: String? = null) {
    CHAT("ai_chat", "Chat", "execute"),
    AGENT("agent", "Agent", "execute"),
    MODEL("ai_models", "Model"),
}

/**
 * Aturan navigasi (fungsi murni; diuji di NavLogicTest).
 * Susunan layar selalu: Beranda → satu layar utama → layar turunannya. Pindah tujuan mengganti layar utama,
 * tidak menumpuk, sehingga Kembali dari tujuan mana pun menuju Beranda.
 */
object NavLogic {
    /** Layar yang isinya bergantung pada proyek yang dibuka; nama proyek tampil di bilah atas dan bisa diganti. */
    val PROJECT_ROUTES = setOf("explorer", "git", "tests", "output", "database", "agent", "ai_chat")
    /** Layar yang tidak berguna tanpa proyek: kerangka menampilkan ajakan memilih proyek. */
    val NEEDS_PROJECT = setOf("explorer", "git", "tests")
    /** Layar dengan kepala sendiri (bilah atas kerangka tidak digambar). */
    val OWN_HEADER = setOf(HomeMenu.HOME, "editor", "terminal", "servers", "login")

    fun tabs(perms: Collection<String>): List<NavTab> = NavTab.entries.filter { it.perm == null || it.perm in perms }

    fun aiSections(perms: Collection<String>): List<AiSection> = AiSection.entries.filter { it.perm == null || it.perm in perms }

    /** Tujuan yang memiliki [route] sebagai layar utama; null untuk layar lain (Git, Pengaturan, …). */
    fun tabOf(route: String?): NavTab? = when {
        route == null -> null
        AiSection.entries.any { it.route == route } -> NavTab.AI
        else -> NavTab.entries.firstOrNull { it.root == route }
    }

    /** Tujuan yang disorot: layar utama menentukan sendiri; layar turunan ikut tujuan tempat ia dibuka. */
    fun selected(route: String?, base: NavTab): NavTab = tabOf(route) ?: base

    /** Rute yang dibuka saat [tab] diketuk. AI membuka bagian terakhir yang dipakai bila masih diizinkan. */
    fun target(tab: NavTab, lastAi: String, perms: Collection<String>): String =
        if (tab != NavTab.AI) tab.root
        else aiSections(perms).let { s -> s.firstOrNull { it.route == lastAi } ?: s.firstOrNull() ?: AiSection.MODEL }.route

    fun showBar(route: String?, loggedIn: Boolean, ime: Boolean): Boolean =
        loggedIn && !ime && route != null && route != "servers" && route != "login"

    /** Editor & terminal butuh tinggi layar: bilah bawah dibuat pendek (nama hanya di tujuan aktif). */
    fun compact(route: String?): Boolean = route == "editor" || route == "terminal"

    /** Bilah samping untuk tablet dan HP mendatar. */
    fun useRail(widthDp: Float, heightDp: Float): Boolean = widthDp >= 600f || (heightDp < 480f && widthDp > heightDp)

    /** Asal yang dicatat saat sebuah layar membuka tujuan lain, supaya Kembali pulang ke asalnya. */
    fun origin(route: String?, base: NavTab): String? =
        (if (route == null || route == "output") base.root else route).takeIf { it != HomeMenu.HOME }
}
