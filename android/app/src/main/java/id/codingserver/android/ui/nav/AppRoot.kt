package id.codingserver.android.ui.nav

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import id.codingserver.android.agent.AgentMonitorService
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.data.update.UpdateChecker
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.AuthState
import id.codingserver.android.ui.EditorTab
import id.codingserver.android.ui.agent.AgentScreen
import id.codingserver.android.ui.ai.AiChatScreen
import id.codingserver.android.ui.ai.AiModelScreen
import id.codingserver.android.ui.ai.AiModelTab
import id.codingserver.android.ui.common.kit.ActionSheet
import id.codingserver.android.ui.common.kit.AppShell
import id.codingserver.android.ui.common.kit.AppTopBar
import id.codingserver.android.ui.common.kit.BarActions
import id.codingserver.android.ui.common.kit.ButtonRow
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.KitAction
import id.codingserver.android.ui.common.kit.KitSheet
import id.codingserver.android.ui.common.kit.LocalAppShell
import id.codingserver.android.ui.common.kit.LocalShellBar
import id.codingserver.android.ui.common.kit.LocalShellRoute
import id.codingserver.android.ui.common.kit.NoProjectState
import id.codingserver.android.ui.common.kit.NoticeBar
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.ProjectSwitcher
import id.codingserver.android.ui.common.kit.SecondaryButton
import id.codingserver.android.ui.common.kit.SegmentedTabs
import id.codingserver.android.ui.common.kit.ShellBarState
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.dashboard.DashboardScreen
import id.codingserver.android.ui.database.DatabaseScreen
import id.codingserver.android.ui.editor.EditorController
import id.codingserver.android.ui.editor.EditorScreen
import id.codingserver.android.ui.git.GitScreen
import id.codingserver.android.ui.home.HomeMenu
import id.codingserver.android.ui.home.HomeScreen
import id.codingserver.android.ui.http.HttpScreen
import id.codingserver.android.ui.monitor.MonitorScreen
import id.codingserver.android.ui.output.OutputScreen
import id.codingserver.android.ui.projects.ExplorerScreen
import id.codingserver.android.ui.projects.ProjectsScreen
import id.codingserver.android.ui.servers.LoginScreen
import id.codingserver.android.ui.servers.ServersScreen
import id.codingserver.android.ui.settings.SettingsPage
import id.codingserver.android.ui.settings.SettingsScreen
import id.codingserver.android.ui.terminal.TerminalController
import id.codingserver.android.ui.terminal.TerminalScreen
import id.codingserver.android.ui.testing.TestingScreen
import kotlinx.coroutines.launch

/** Rute lama (notifikasi Uji Model, tautan internal) → bagian Model AI yang sesuai. */
private val AI_ROUTE_ALIAS = mapOf("ai_bench" to AiModelTab.LAB, "ai_profiles" to AiModelTab.CONFIG)

/**
 * Kerangka aplikasi: bilah atas, bilah bawah (atau samping di layar lebar), pemberitahuan, panel pilih proyek,
 * dan semua rute. Aturan pindah layar ada di [NavLogic].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppRoot(vm: AppViewModel, editor: EditorController, terminal: TerminalController) {
    val nav = rememberNavController()
    val auth by vm.auth.collectAsState()
    val user by vm.user.collectAsState()
    val client by vm.client.collectAsState()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val activity = LocalActivity.current
    val bar = remember { ShellBarState() }
    var exitWork by remember { mutableStateOf<List<String>?>(null) }
    var pickProject by remember { mutableStateOf(false) }
    var aiPicker by remember { mutableStateOf(false) }
    // Tujuan tempat layar turunan dibuka, bagian AI terakhir, dan layar asal (untuk tombol Kembali).
    var base by rememberSaveable { mutableStateOf(NavTab.HOME) }
    var lastAi by rememberSaveable { mutableStateOf(AiSection.CHAT.route) }
    var returnTo by rememberSaveable { mutableStateOf<String?>(null) }
    var stateServer by rememberSaveable { mutableStateOf<String?>(null) }
    val perms = user?.permissions.orEmpty()
    val loggedIn = auth == AuthState.LOGGED_IN

    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
    LaunchedEffect(auth) {
        val target = when (auth) {
            AuthState.NO_SERVER -> "servers"
            AuthState.LOGGED_OUT -> "login"
            AuthState.LOGGED_IN -> if (route == null || route == "login" || route == "servers") HomeMenu.HOME else null
        }
        if (target != null && target != route) nav.navigate(target) { popUpTo(0) }
    }
    // Ganti server: keadaan layar yang disimpan milik server lama dibuang.
    val serverId = client?.server?.id
    LaunchedEffect(serverId) {
        if (serverId == null) return@LaunchedEffect
        if (stateServer != null && stateServer != serverId) {
            (NavTab.entries.map { it.root } + AiSection.entries.map { it.route }).distinct().forEach { nav.clearBackStack(it) }
            returnTo = null
            lastAi = AiSection.CHAT.route
        }
        stateServer = serverId
    }
    LaunchedEffect(route) {
        if (route == HomeMenu.HOME) returnTo = null
        NavLogic.tabOf(route)?.let { base = it }
        if (NavLogic.tabOf(route) == NavTab.AI) lastAi = route!!
    }

    fun goHome() {
        returnTo = null
        base = NavTab.HOME
        if (!nav.popBackStack(HomeMenu.HOME, inclusive = false)) nav.navigate(HomeMenu.HOME) { popUpTo(0) }
    }
    /**
     * Buka [r] sebagai layar utama di atas Beranda. Layar yang ditinggalkan disimpan keadaannya.
     * [from] = layar asal untuk Kembali; [keepSub] = tampilkan lagi layar turunan terakhir (hanya untuk bilah bawah).
     */
    fun go(r: String, from: String? = null, keepSub: Boolean = false) {
        val alias = AI_ROUTE_ALIAS[r]
        if (alias != null) vm.selectAiModelTab(alias.key)
        val target = if (alias != null) AiSection.MODEL.route else r
        if (target == HomeMenu.HOME) { goHome(); return }
        returnTo = from
        if (target == route) return
        base = NavLogic.tabOf(target) ?: NavTab.HOME
        if (nav.popBackStack(target, inclusive = false)) return
        nav.navigate(target) {
            popUpTo(HomeMenu.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        if (!keepSub) nav.popBackStack(target, inclusive = false)
    }
    /** Pindah ke tujuan lain dari dalam sebuah layar; Kembali pulang ke layar itu. */
    fun jump(r: String) = go(r, from = NavLogic.origin(route, base))
    /** Dari grid beranda & panel cepat: Pengaturan selalu mulai dari daftar kategori. */
    fun openMenu(r: String) {
        if (r == "settings") vm.selectSettingsPage(null)
        go(r)
    }
    /** Layar turunan (hasil jalan, Git): ditumpuk di atas layar sekarang. */
    fun push(r: String) = nav.navigate(r) { launchSingleTop = true }
    fun back() {
        val origin = returnTo
        when {
            origin != null && NavLogic.tabOf(route) != null -> go(origin)
            !nav.popBackStack() -> goHome()
        }
    }
    fun selectTab(t: NavTab) = when {
        t == NavTab.HOME -> goHome()
        // Diketuk lagi saat berada di layar turunannya → kembali ke layar utama tujuan itu.
        t == NavLogic.selected(route, base) && NavLogic.tabOf(route) == null -> go(NavLogic.target(t, lastAi, perms))
        t == NavLogic.tabOf(route) -> Unit
        else -> go(NavLogic.target(t, lastAi, perms), keepSub = true)
    }

    // Dibuka dari notifikasi AI Agent → pindah ke layar Agent (layar itu yang membuka detail task).
    val agentTarget by vm.agentTarget.collectAsState()
    LaunchedEffect(agentTarget, auth) {
        if (agentTarget != null && loggedIn && route != "agent") go("agent")
    }
    val openRoute by vm.openRoute.collectAsState()
    LaunchedEffect(openRoute, auth) {
        val requested = openRoute ?: return@LaunchedEffect
        if (loggedIn) {
            // "settings" hanya diminta oleh notifikasi pembaruan aplikasi.
            if (requested == "settings") vm.selectSettingsPage(SettingsPage.UPDATE.key)
            go(requested)
            vm.consumeRoute()
        }
    }

    val shell = remember { ShellProxy() }
    shell.onOpen = { r ->
        if (r == "settings") vm.selectSettingsPage(null)
        if (NavLogic.tabOf(r) != null || r in AI_ROUTE_ALIAS) jump(r) else push(r)
    }
    shell.onHome = ::goHome
    shell.onPick = { pickProject = true }

    val ime = WindowInsets.isImeVisible
    val showBar = NavLogic.showBar(route, loggedIn, ime)
    val size = LocalWindowInfo.current.containerSize
    val rail = with(LocalDensity.current) { NavLogic.useRail(size.width / density, size.height / density) }
    val tabs = NavLogic.tabs(perms)
    val selected = NavLogic.selected(route, base)
    fun longPress(t: NavTab) { if (t == NavTab.AI) aiPicker = true }

    CompositionLocalProvider(LocalAppShell provides shell, LocalShellBar provides bar) {
        Row(Modifier.fillMaxSize()) {
            if (rail && showBar) AppNavRail(tabs, selected, ::selectTab, ::longPress)
            Scaffold(
                modifier = Modifier.weight(1f).then(
                    if (rail && showBar) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)) else Modifier),
                snackbarHost = { SnackbarHost(snack) },
                topBar = {
                    if (route != null && NavLogic.showBar(route, loggedIn, ime = false)) Surface(color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxWidth().statusBarsPadding()
                                   .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                            ShellTopBar(vm, bar, route, perms, canGoBack = NavLogic.tabOf(route) == null, onBack = ::back,
                                        onPick = { pickProject = true }, onAi = { go(it) })
                            ShellNotices(vm, route) { vm.selectSettingsPage(SettingsPage.UPDATE.key); go("settings") }
                        }
                    }
                },
                bottomBar = {
                    if (showBar && !rail) AppBottomBar(tabs, selected, NavLogic.compact(route), ::selectTab, ::longPress)
                },
            ) { pad ->
                // imePadding: dengan edge-to-edge (Android 15) adjustResize tidak lagi mengecilkan jendela,
                // jadi konten (editor/terminal) harus diberi padding keyboard agar baris yang diketik tidak tertutup.
                AppNavHost(nav, vm, editor, terminal, returnTo != null, { go(it) }, ::openMenu, ::jump, ::push, ::back,
                           onExit = { scope.launch { exitWork = vm.runningWork() } },
                           modifier = Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize())
            }
        }
    }

    // Lapisan unggah/unduh file HP <-> server (dialog pilih folder, progres, konflik nama).
    id.codingserver.android.ui.transfer.TransferOverlays(vm)
    if (pickProject) ProjectSwitcher(vm, { pickProject = false }) { go("projects") }
    if (aiPicker) ActionSheet("AI", NavLogic.aiSections(perms).map { s ->
        KitAction(s.label, aiIcon(s), aiHint(s)) { go(s.route) }
    }, { aiPicker = false })
    exitWork?.let { work ->
        ExitSheet(work, onDismiss = { exitWork = null }, onMinimize = {
            // Pemantau latar belakang menyala selama masih ada proses -> notifikasi saat selesai.
            activity?.let { AgentMonitorService.start(it) }
            activity?.moveTaskToBack(true)
        }, onExit = {
            if (work.isEmpty()) activity?.let { AgentMonitorService.stop(it) }
            activity?.finishAndRemoveTask()
        })
    }
}

/** Objek kerangka yang tetap sama selama aplikasi hidup, supaya layar tidak digambar ulang tiap pindah rute. */
private class ShellProxy : AppShell {
    var onOpen: (String) -> Unit = {}
    var onHome: () -> Unit = {}
    var onPick: () -> Unit = {}
    override fun open(route: String) = onOpen(route)
    override fun home() = onHome()
    override fun pickProject() = onPick()
}

private fun aiIcon(s: AiSection) = when (s) {
    AiSection.CHAT -> Icons.Default.SmartToy
    AiSection.AGENT -> Icons.Default.AutoFixHigh
    AiSection.MODEL -> Icons.Default.Psychology
}

private fun aiHint(s: AiSection) = when (s) {
    AiSection.CHAT -> "Tanya jawab tentang kode"
    AiSection.AGENT -> "Beri tugas, AI mengerjakannya di proyek"
    AiSection.MODEL -> "Pilih, atur, dan uji model"
}

/** Bilah atas kerangka. Dipisah agar perubahan aksi layar hanya menggambar ulang bilah ini. */
@Composable
private fun ShellTopBar(vm: AppViewModel, bar: ShellBarState, route: String, perms: Collection<String>, canGoBack: Boolean,
                        onBack: () -> Unit, onPick: () -> Unit, onAi: (String) -> Unit) {
    if (route in NavLogic.OWN_HEADER) return
    val spec = bar.specs[route]
    val project by vm.project.collectAsState()
    val sections = NavLogic.aiSections(perms)
    if (NavLogic.tabOf(route) == NavTab.AI && sections.size > 1) {
        // Layar AI: pilihan bagian menggantikan judul agar tidak ada dua baris kepala.
        Row(Modifier.fillMaxWidth().padding(start = Kit.gutter, end = Kit.xs, top = Kit.xs), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Kit.xs)) {
            SegmentedTabs(sections.map { it.label }, sections.indexOfFirst { it.route == route }, { onAi(sections[it].route) }, Modifier.weight(1f))
            Row {
                BarActions(spec?.actions.orEmpty() + if (route in NavLogic.PROJECT_ROUTES)
                    listOf(KitAction("Ganti proyek", Icons.Default.Folder, project?.name, pinned = true, onClick = onPick)) else emptyList(), "AI")
            }
        }
        return
    }
    val inProject = route in NavLogic.PROJECT_ROUTES
    AppTopBar(
        title = spec?.title ?: HomeMenu.titleFor(route) ?: "Coding Server",
        subtitle = spec?.subtitle ?: if (inProject) project?.name ?: "Pilih proyek" else null,
        onSubtitle = if (inProject) onPick else null,
        onBack = spec?.onBack ?: if (canGoBack) onBack else null,
        actions = spec?.actions.orEmpty(),
    )
}

@Composable
private fun ShellNotices(vm: AppViewModel, route: String, onUpdate: () -> Unit) {
    val online by vm.online.collectAsState()
    val update by UpdateChecker.available.collectAsState()
    // Beranda menampilkan keadaan server di kepalanya sendiri.
    if (online == false && route != HomeMenu.HOME)
        NoticeBar("Server tidak terjangkau. Mencoba menyambung lagi…", Tone.ERROR)
    // Editor & terminal tidak diganggu; pemberitahuan sistem dan Beranda tetap memberi tahu.
    val upd = update
    if (upd != null && route != "settings" && !NavLogic.compact(route))
        NoticeBar("Versi baru aplikasi tersedia (build ${upd.build})", Tone.ACCENT, actionLabel = "Perbarui", onClick = onUpdate)
}

private val SUB_ROUTES = setOf("output", "git", "settings", "projects", "dashboard", "monitor", "tests", "database", "http")

@Composable
private fun AppNavHost(
    nav: NavHostController, vm: AppViewModel, editor: EditorController, terminal: TerminalController, hasOrigin: Boolean,
    go: (String) -> Unit, openMenu: (String) -> Unit, jump: (String) -> Unit, push: (String) -> Unit, back: () -> Unit, onExit: () -> Unit, modifier: Modifier,
) {
    val project by vm.project.collectAsState()

    /** Layar dalam kerangka: mengenal rutenya sendiri, dan Kembali menuju layar asal bila ada. */
    fun NavGraphBuilder.screen(route: String, content: @Composable () -> Unit) = composable(route) {
        CompositionLocalProvider(LocalShellRoute provides route) {
            BackHandler(enabled = hasOrigin && NavLogic.tabOf(route) != null, onBack = back)
            if (route in NavLogic.NEEDS_PROJECT && project == null) NoProjectState() else content()
        }
    }
    fun openFile(e: FileEntry) {
        val p = vm.project.value ?: return
        vm.addOrFocusTab(EditorTab(p.id, e.path, null, language = e.language))
        jump("editor")
    }
    fun openAi(tab: AiModelTab) { vm.selectAiModelTab(tab.key); go(AiSection.MODEL.route) }

    NavHost(
        nav, startDestination = "servers", modifier = modifier,
        // Pindah tujuan: pudar singkat. Layar turunan: geser sedikit dari kanan, kembali ke kanan.
        enterTransition = {
            if (targetState.destination.route in SUB_ROUTES) slideInHorizontally(tween(Kit.NORMAL)) { it / 10 } + fadeIn(tween(Kit.NORMAL))
            else fadeIn(tween(Kit.FAST))
        },
        exitTransition = { fadeOut(tween(Kit.FAST)) },
        popEnterTransition = { fadeIn(tween(Kit.FAST)) },
        popExitTransition = {
            if (initialState.destination.route in SUB_ROUTES) slideOutHorizontally(tween(Kit.NORMAL)) { it / 10 } + fadeOut(tween(Kit.FAST))
            else fadeOut(tween(Kit.FAST))
        },
    ) {
        composable("servers") {
            ServersScreen(vm, onBack = if (nav.previousBackStackEntry != null) back else null) {
                if (vm.auth.value == AuthState.LOGGED_IN) nav.navigate(HomeMenu.HOME) { popUpTo(0) }
            }
        }
        composable("login") { LoginScreen(vm, onLoggedIn = {}, onChangeServer = { vm.disconnect() }) }
        // Beranda gaya launcher = tujuan awal setelah login (menggantikan menu samping).
        screen(HomeMenu.HOME) { HomeScreen(vm, onOpen = openMenu, onExit = onExit) }
        screen("dashboard") {
            DashboardScreen(vm, onOpen = go) { p -> vm.openProject(p); go("explorer") }
        }
        screen("projects") { ProjectsScreen(vm) { go("explorer") } }
        screen("explorer") {
            val scope = rememberCoroutineScope()
            ExplorerScreen(vm, onOpenFile = ::openFile, onRun = { e ->
                vm.toast("Menjalankan ${e.name}…")
                scope.launch {
                    vm.execute(e, build = false).onSuccess { push("output") }.onFailure { vm.toast(it.message ?: "Gagal") }
                }
            }, onInstall = { pkgs ->
                vm.toast("Menginstal dependensi…")
                scope.launch {
                    vm.installDeps(packages = pkgs).onSuccess { push("output") }.onFailure { vm.toast(it.message ?: "Gagal") }
                }
            }, onOpenTerminal = { path -> vm.openTerminalAt(path); jump("terminal") }, onOpenGit = { push("git") })
        }
        screen("editor") { EditorScreen(vm, editor) { push("output") } }
        screen("terminal") { TerminalScreen(vm, terminal) }
        screen("output") { OutputScreen(vm, editor, onGotoEditor = { jump("editor") }, onAskAi = { jump("ai_chat") }) }
        screen("tests") { TestingScreen(vm, onOpenOutput = { push("output") }, onOpenFile = ::openFile) }
        screen("ai_chat") {
            AiChatScreen(vm, editor, onOpenModels = { openAi(AiModelTab.MODELS) }, onOpenEditor = { jump("editor") })
        }
        screen("ai_models") { AiModelScreen(vm, onOpenChat = { go("ai_chat") }, onOpenAgentTasks = { go("agent") }) }
        // Rute lama tetap terdaftar (notifikasi/APK lama): diarahkan ke bagian yang sesuai di Model AI.
        AI_ROUTE_ALIAS.keys.forEach { alias -> composable(alias) { LaunchedEffect(Unit) { go(alias) } } }
        screen("agent") { AgentScreen(vm, onOpenModels = { openAi(AiModelTab.AGENT) }) }
        screen("database") { DatabaseScreen(vm) }
        screen("git") { GitScreen(vm) }
        screen("http") { HttpScreen(vm) }
        screen("monitor") { MonitorScreen(vm) }
        screen("settings") { SettingsScreen(vm, onOpen = go) }
    }
}

/** Keluar aplikasi: bila masih ada proses berjalan, sarankan minimalkan (proses tetap jalan di server). */
@Composable
private fun ExitSheet(work: List<String>, onDismiss: () -> Unit, onMinimize: () -> Unit, onExit: () -> Unit) {
    KitSheet(onDismiss, if (work.isEmpty()) "Keluar dari Coding Server?" else "Masih ada proses berjalan",
             if (work.isEmpty()) "Tidak ada proses yang sedang berjalan."
             else "Proses tetap lanjut di server. Minimalkan supaya kamu dapat notifikasi saat selesai.") { close ->
        Column(Modifier.padding(horizontal = Kit.xl, vertical = Kit.s), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            work.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (work.isEmpty()) ButtonRow {
                SecondaryButton("Batal", { close {} }, Modifier.weight(1f))
                PrimaryButton("Keluar", { close(onExit) }, Modifier.weight(1f))
            } else {
                PrimaryButton("Minimalkan", { close(onMinimize) }, Modifier.fillMaxWidth())
                ButtonRow {
                    SecondaryButton("Batal", { close {} }, Modifier.weight(1f))
                    SecondaryButton("Tutup aplikasi", { close(onExit) }, Modifier.weight(1f))
                }
            }
        }
    }
}
