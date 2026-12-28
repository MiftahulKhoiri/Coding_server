package id.codingserver.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import id.codingserver.android.data.update.UpdateChecker
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import id.codingserver.android.agent.AgentMonitorService
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.AuthState
import id.codingserver.android.ui.EditorTab
import id.codingserver.android.ui.agent.AgentScreen
import id.codingserver.android.ui.ai.AiChatScreen
import id.codingserver.android.ui.ai.AiModelScreen
import id.codingserver.android.ui.ai.AiModelTab
import id.codingserver.android.ui.dashboard.DashboardScreen
import id.codingserver.android.ui.home.HomeMenu
import id.codingserver.android.ui.home.HomeScreen
import id.codingserver.android.ui.database.DatabaseScreen
import id.codingserver.android.ui.editor.EditorController
import id.codingserver.android.ui.editor.EditorScreen
import id.codingserver.android.ui.git.GitScreen
import id.codingserver.android.ui.http.HttpScreen
import id.codingserver.android.ui.monitor.MonitorScreen
import id.codingserver.android.ui.output.OutputScreen
import id.codingserver.android.ui.testing.TestingScreen
import id.codingserver.android.ui.projects.ExplorerScreen
import id.codingserver.android.ui.projects.ProjectsScreen
import id.codingserver.android.ui.servers.LoginScreen
import id.codingserver.android.ui.servers.ServersScreen
import id.codingserver.android.ui.settings.SettingsScreen
import id.codingserver.android.ui.terminal.TerminalController
import id.codingserver.android.ui.terminal.TerminalScreen
import id.codingserver.android.ui.theme.CodingServerTheme
import id.codingserver.android.ui.theme.isAppDark
import kotlinx.coroutines.launch

/** Rute lama (notifikasi Uji Model, tautan internal) → bagian Model AI yang sesuai. */
private val AI_ROUTE_ALIAS = mapOf("ai_bench" to AiModelTab.LAB, "ai_profiles" to AiModelTab.CONFIG)

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val editor by lazy { EditorController(this).also { e -> e.lspConfig = { vm.lspConfigJson() } } }
    private val terminal by lazy { TerminalController(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme by vm.appTheme.collectAsState()
            val dark = isAppDark(theme)
            // Ikon status bar/navigasi mengikuti tema aplikasi (bukan tema sistem).
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) androidx.activity.SystemBarStyle.dark(transparent)
                            else androidx.activity.SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            CodingServerTheme(theme) { App(vm, editor, terminal) }
        }
        handleAgentIntent(intent)
        // Dibuat ulang / dibuka lagi dari daftar aplikasi terakhir membawa intent lama: jangan tawarkan file yang sama dua kali.
        if (savedInstanceState == null && intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
            vm.transfers.receive(intent)
        // Izin notifikasi (Android 13+) sejak awal: pembaruan APK, task agent & Uji Model memakai notifikasi.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) lifecycleScope.launch { UpdateChecker.check(this@MainActivity, force = false) }
    }

    override fun onResume() {
        super.onResume()
        // Kembali ke aplikasi: cek APK baru (dibatasi tiap 30 menit di UpdateChecker).
        lifecycleScope.launch { UpdateChecker.check(this@MainActivity) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAgentIntent(intent)
        vm.transfers.receive(intent)
    }

    /** Notifikasi membawa id task agent atau layar yang harus dibuka. */
    private fun handleAgentIntent(intent: android.content.Intent?) {
        val key = AgentMonitorService.EXTRA_OPEN_TASK
        intent?.getStringExtra(key)?.let { taskId ->
            intent.removeExtra(key)
            vm.openAgentTask(taskId)
        }
        intent?.getStringExtra(UpdateChecker.EXTRA_OPEN_ROUTE)?.let { r ->
            intent.removeExtra(UpdateChecker.EXTRA_OPEN_ROUTE)
            vm.requestRoute(r)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(vm: AppViewModel, editor: EditorController, terminal: TerminalController) {
    val nav = rememberNavController()
    val auth by vm.auth.collectAsState()
    val online by vm.online.collectAsState()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val update by UpdateChecker.available.collectAsState()
    val activity = androidx.activity.compose.LocalActivity.current
    var exitDialog by remember { mutableStateOf(false) }
    var exitWork by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
    LaunchedEffect(auth) {
        val target = when (auth) {
            AuthState.NO_SERVER -> "servers"
            AuthState.LOGGED_OUT -> "login"
            AuthState.LOGGED_IN -> if (route == null || route == "login" || route == "servers") HomeMenu.HOME else null
        }
        if (target != null && target != route) nav.navigate(target) { popUpTo(0) }
    }
    // Dibuka dari notifikasi AI Agent → pindah ke layar Agent Tasks (layar itu yang membuka detail task).
    val agentTarget by vm.agentTarget.collectAsState()
    LaunchedEffect(agentTarget, auth) {
        if (agentTarget != null && auth == AuthState.LOGGED_IN && route != "agent")
            nav.navigate("agent") { launchSingleTop = true; popUpTo(HomeMenu.HOME) }
    }
    val openRoute by vm.openRoute.collectAsState()
    LaunchedEffect(openRoute, auth) {
        val requested = openRoute ?: return@LaunchedEffect
        if (auth == AuthState.LOGGED_IN) {
            val alias = AI_ROUTE_ALIAS[requested]
            if (alias != null) vm.selectAiModelTab(alias.key)
            val r = if (alias != null) "ai_models" else requested
            if (r != route) nav.navigate(r) { launchSingleTop = true; popUpTo(HomeMenu.HOME) }
            vm.consumeRoute()
        }
    }

    /** Kembali ke beranda (layar lain di atasnya dibuang); beranda selalu jadi dasar back stack setelah login. */
    fun goHome() {
        if (!nav.popBackStack(HomeMenu.HOME, inclusive = false)) nav.navigate(HomeMenu.HOME) { popUpTo(0) }
    }
    /** Buka layar dari beranda/panel: Back dari layar itu kembali ke beranda. */
    fun go(r: String) {
        val alias = AI_ROUTE_ALIAS[r]
        if (alias != null) vm.selectAiModelTab(alias.key)
        val target = if (alias != null) "ai_models" else r
        when {
            target == HomeMenu.HOME -> goHome()
            target != route -> nav.navigate(target) { launchSingleTop = true; popUpTo(HomeMenu.HOME) }
        }
    }
    fun askExit() {
        scope.launch {
            exitWork = vm.runningWork()
            exitDialog = true
        }
    }

    val loggedIn = auth == AuthState.LOGGED_IN
    // Layar tanpa TopAppBar (beranda punya header sendiri; editor & terminal punya baris menu ringkas).
    val noAppBar = route == HomeMenu.HOME || route == "editor" || route == "terminal"
    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            // Tanpa AppBar jarak status bar harus diberikan sendiri; TopAppBar biasanya
            // yang menanganinya, dan Scaffold tidak menambahkannya lagi selama topBar ada.
            if (loggedIn) Column(if (noAppBar) Modifier.statusBarsPadding() else Modifier) {
                if (!noAppBar) TopAppBar(
                    title = {
                        Text(HomeMenu.titleFor(route) ?: "Coding Server", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = { IconButton(onClick = ::goHome) { Icon(Icons.Default.Apps, "Beranda") } },
                )
                // Beranda menampilkan status server di kartunya sendiri (chip ONLINE/OFFLINE).
                if (online == false && route != HomeMenu.HOME) Text(
                    "Server OFFLINE — data tidak bisa dimuat. Mencoba menghubungkan ulang…",
                    color = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.error).padding(6.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                // Banner pembaruan APK (tidak perlu lagi cek manual di Pengaturan).
                val upd = update
                if (upd != null && route != "settings") Text(
                    "⬆️ Versi baru tersedia (build ${upd.build}) — ketuk untuk memperbarui",
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary)
                        .clickable { go("settings") }.padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    ) { pad ->
        // imePadding: dengan edge-to-edge (Android 15) adjustResize tidak lagi mengecilkan jendela,
        // jadi konten (editor/terminal) harus diberi padding keyboard agar baris yang diketik tidak tertutup.
        NavGraph(nav, vm, editor, terminal, onOpen = ::go, onHome = ::goHome, onExit = ::askExit,
                 modifier = Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize())
    }

    id.codingserver.android.ui.transfer.TransferOverlays(vm)
    if (exitDialog) ExitDialog(
        work = exitWork,
        onDismiss = { exitDialog = false },
        onMinimize = {
            exitDialog = false
            // Pemantau latar belakang menyala selama masih ada proses -> notifikasi saat selesai.
            activity?.let { AgentMonitorService.start(it) }
            activity?.moveTaskToBack(true)
        },
        onExit = {
            exitDialog = false
            if (exitWork.isEmpty()) activity?.let { AgentMonitorService.stop(it) }
            activity?.finishAndRemoveTask()
        },
    )
}

@Composable
private fun NavGraph(nav: NavHostController, vm: AppViewModel, editor: EditorController, terminal: TerminalController,
                     onOpen: (String) -> Unit, onHome: () -> Unit, onExit: () -> Unit, modifier: Modifier) {
    fun openFile(e: FileEntry) {
        val p = vm.project.value ?: return
        vm.addOrFocusTab(EditorTab(p.id, e.path, null, language = e.language))
        nav.navigate("editor") { launchSingleTop = true }
    }
    /**
     * Pindah antar-layar AI (Chat ⇄ Model AI ⇄ Agent) tanpa menumpuk back stack: bila layar tujuan sudah ada
     * di bawah, kembali ke sana (state-nya tetap); bila belum, buka di atas layar sekarang.
     */
    fun openAiRoute(target: String) {
        if (!nav.popBackStack(target, inclusive = false)) nav.navigate(target) { launchSingleTop = true }
    }
    fun openAi(tab: AiModelTab) {
        vm.selectAiModelTab(tab.key)
        openAiRoute("ai_models")
    }
    NavHost(nav, startDestination = "servers", modifier = modifier) {
        composable("servers") {
            ServersScreen(vm) {
                if (vm.auth.value == AuthState.LOGGED_IN) nav.navigate(HomeMenu.HOME) { popUpTo(0) }
            }
        }
        composable("login") { LoginScreen(vm, onLoggedIn = {}, onChangeServer = { vm.disconnect() }) }
        // Beranda gaya launcher = tujuan awal setelah login (menggantikan menu samping).
        composable(HomeMenu.HOME) { HomeScreen(vm, onOpen = onOpen, onExit = onExit) }
        composable("dashboard") {
            DashboardScreen(vm, onProfile = { nav.navigate("settings") { launchSingleTop = true } }) { p ->
                vm.openProject(p); nav.navigate("explorer") { launchSingleTop = true }
            }
        }
        composable("projects") { ProjectsScreen(vm) { nav.navigate("explorer") { launchSingleTop = true } } }
        composable("explorer") {
            val scope = rememberCoroutineScope()
            ExplorerScreen(vm, onOpenFile = ::openFile, onRun = { e ->
                vm.toast("Menjalankan ${e.name}…")
                scope.launch {
                    vm.execute(e, build = false).onSuccess { nav.navigate("output") { launchSingleTop = true } }
                        .onFailure { vm.toast(it.message ?: "Gagal") }
                }
            }, onInstall = { pkgs ->
                vm.toast("Menginstal dependensi…")
                scope.launch {
                    vm.installDeps(packages = pkgs).onSuccess { nav.navigate("output") { launchSingleTop = true } }
                        .onFailure { vm.toast(it.message ?: "Gagal") }
                }
            }, onOpenTerminal = { path ->
                vm.openTerminalAt(path)
                nav.navigate("terminal") { launchSingleTop = true }
            }, onOpenGit = { nav.navigate("git") { launchSingleTop = true } })
        }
        composable("editor") { EditorScreen(vm, editor, onHome) { nav.navigate("output") { launchSingleTop = true } } }
        composable("terminal") { TerminalScreen(vm, terminal, onHome) }
        composable("output") {
            OutputScreen(vm, editor, onGotoEditor = { nav.navigate("editor") { launchSingleTop = true } },
                         onAskAi = { nav.navigate("ai_chat") { launchSingleTop = true } })
        }
        composable("tests") {
            TestingScreen(vm, onOpenOutput = { nav.navigate("output") { launchSingleTop = true } }, onOpenFile = ::openFile)
        }
        composable("ai_chat") {
            AiChatScreen(vm, editor, onOpenModels = { openAi(AiModelTab.MODELS) },
                         onOpenEditor = { nav.navigate("editor") { launchSingleTop = true } })
        }
        composable("ai_models") {
            AiModelScreen(vm, onOpenChat = { openAiRoute("ai_chat") }, onOpenAgentTasks = { openAiRoute("agent") })
        }
        // Rute lama tetap terdaftar (notifikasi/APK lama): diarahkan ke bagian yang sesuai di Model AI.
        AI_ROUTE_ALIAS.forEach { (alias, tab) ->
            composable(alias) {
                LaunchedEffect(Unit) {
                    vm.selectAiModelTab(tab.key)
                    nav.navigate("ai_models") { popUpTo(alias) { inclusive = true }; launchSingleTop = true }
                }
            }
        }
        composable("agent") { AgentScreen(vm, onOpenModels = { openAi(AiModelTab.AGENT) }) }
        composable("database") { DatabaseScreen(vm) }
        composable("git") { GitScreen(vm) }
        composable("http") { HttpScreen(vm) }
        composable("monitor") { MonitorScreen(vm) }
        composable("settings") { SettingsScreen(vm) { nav.navigate("servers") } }
    }
}


/** Dialog keluar: bila masih ada proses berjalan, sarankan minimalkan (proses tetap jalan di server). */
@Composable
private fun ExitDialog(work: List<String>, onDismiss: () -> Unit, onMinimize: () -> Unit, onExit: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, null) },
        title = { Text(if (work.isEmpty()) "Keluar dari Coding Server?" else "Masih ada proses berjalan") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (work.isEmpty()) Text("Tidak ada proses yang sedang berjalan. Aplikasi akan ditutup.")
                else {
                    work.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text("Proses berjalan di server Pi dan tetap lanjut walau aplikasi ditutup. Pilih Minimalkan agar " +
                             "pemantau tetap aktif & kamu dapat notifikasi saat selesai.",
                         style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = {
            if (work.isEmpty()) TextButton(onClick = onExit) { Text("Keluar") }
            else TextButton(onClick = onMinimize) { Text("Minimalkan") }
        },
        dismissButton = {
            Row {
                if (work.isNotEmpty()) TextButton(onClick = onExit) { Text("Tutup aplikasi") }
                TextButton(onClick = onDismiss) { Text("Batal") }
            }
        },
    )
}
