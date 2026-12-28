package id.codingserver.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import id.codingserver.android.agent.AgentMonitorService
import id.codingserver.android.data.update.UpdateChecker
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.editor.EditorController
import id.codingserver.android.ui.nav.AppRoot
import id.codingserver.android.ui.terminal.TerminalController
import id.codingserver.android.ui.theme.CodingServerTheme
import id.codingserver.android.ui.theme.isAppDark
import kotlinx.coroutines.launch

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
            CodingServerTheme(theme) { AppRoot(vm, editor, terminal) }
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
