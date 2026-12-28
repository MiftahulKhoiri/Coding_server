package id.codingserver.android.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import id.codingserver.android.BuildConfig
import id.codingserver.android.data.api.BackupCreate
import id.codingserver.android.data.api.BackupInfo
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.data.settings.EditorFonts
import id.codingserver.android.data.update.ApkInstaller
import id.codingserver.android.data.update.AppRelease
import id.codingserver.android.data.update.AppUpdater
import id.codingserver.android.data.update.InstallEvent
import id.codingserver.android.data.update.UpdateChecker
import id.codingserver.android.data.update.VersionCompat
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.UserAvatar
import id.codingserver.android.ui.common.formatBytes
import id.codingserver.android.ui.common.formatTime
import id.codingserver.android.ui.common.kit.DetailLine
import id.codingserver.android.ui.common.kit.EmptyState
import id.codingserver.android.ui.common.kit.IconTile
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.ListRow
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.SearchField
import id.codingserver.android.ui.common.kit.SecondaryButton
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.ShellBar
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.common.kit.ToggleRow
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.common.kit.dangerText
import id.codingserver.android.ui.editor.EditorSettingsDialog
import id.codingserver.android.ui.home.MenuGroup
import id.codingserver.android.ui.terminal.TerminalSettingsDialog
import id.codingserver.android.ui.theme.AppTextScales
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Pengaturan: daftar kategori + pencarian → satu halaman per kategori.
 * Pengaturan yang sama juga bisa dibuka dari tempat pakainya (Editor → ⋮, Terminal → ⚙).
 */
@Composable
fun SettingsScreen(vm: AppViewModel, onOpen: (String) -> Unit) {
    val key by vm.settingsPage.collectAsState()
    val user by vm.user.collectAsState()
    val perms = user?.permissions.orEmpty()
    val page = SettingsPage.of(key)?.takeIf { it in SettingsCatalog.pages(perms) }
    fun show(p: SettingsPage?) = vm.selectSettingsPage(p?.key)

    BackHandler(enabled = page != null) { show(null) }
    if (page == null) { SettingsHome(vm, perms, ::show); return }
    ShellBar(title = page.title, onBack = { show(null) })
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Kit.gutter, vertical = Kit.s),
           verticalArrangement = Arrangement.spacedBy(Kit.m)) {
        when (page) {
            SettingsPage.ACCOUNT -> ProfileSection(vm)
            SettingsPage.USERS -> AccountManagerSection(vm, onServers = { onOpen("servers") })
            SettingsPage.LOOK -> { ThemeSettingsCard(vm); FontSettingsCard(vm) }
            SettingsPage.EDITOR -> EditorTerminalSection(vm)
            SettingsPage.AI -> {
                if ("execute" in perms || "ai_manage" in perms) SectionCard(padded = false) {
                    ListRow("Model & izin agent", supporting = "Pilih model, sambungan API, dan izin AI Agent", chevron = true,
                            leading = { IconTile(Icons.Default.Psychology, MenuGroup.AI) }, onClick = { onOpen("ai_models") })
                }
                ThinkStyleSettingsCard(vm)
            }
            SettingsPage.SERVER -> {
                SectionCard(padded = false) {
                    ListRow("Ganti server", supporting = vm.client.collectAsState().value?.server?.name, chevron = true,
                            leading = { IconTile(Icons.Default.Dns, MenuGroup.SYSTEM) }, onClick = { onOpen("servers") })
                    ListRow("Monitor server", supporting = "Beban, bahasa terpasang, kompatibilitas", chevron = true,
                            leading = { IconTile(Icons.Default.Monitor, MenuGroup.SYSTEM) }, onClick = { onOpen("monitor") })
                }
                SandboxSettingsCard(vm)
            }
            SettingsPage.BACKUP -> BackupCard(vm)
            SettingsPage.UPDATE -> UpdateCard(vm)
        }
    }
}

private fun pageIcon(p: SettingsPage) = when (p) {
    SettingsPage.ACCOUNT -> Icons.Default.Person
    SettingsPage.USERS -> Icons.Default.Group
    SettingsPage.LOOK -> Icons.Default.Palette
    SettingsPage.EDITOR -> Icons.Default.Code
    SettingsPage.AI -> Icons.Default.AutoFixHigh
    SettingsPage.SERVER -> Icons.Default.Dns
    SettingsPage.BACKUP -> Icons.Default.Backup
    SettingsPage.UPDATE -> Icons.Default.SystemUpdate
}

@Composable
private fun SettingsHome(vm: AppViewModel, perms: List<String>, onPage: (SettingsPage) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val user by vm.user.collectAsState()
    val client by vm.client.collectAsState()
    val theme by vm.appTheme.collectAsState()
    val update by UpdateChecker.available.collectAsState()
    // Teks pendukung = nilai yang sedang dipakai, supaya terlihat tanpa membuka halamannya.
    fun now(p: SettingsPage): String = when (p) {
        SettingsPage.ACCOUNT -> listOfNotNull(user?.shownName, user?.email?.ifBlank { null }).joinToString(", ")
        SettingsPage.USERS -> "Masuk sebagai @${user?.username ?: "-"}"
        SettingsPage.LOOK -> "${theme.mode.label}, ${theme.accent.label.lowercase()}, teks ${AppTextScales.firstOrNull { abs(it.first - theme.textScale) < 0.01f }?.second?.lowercase() ?: "khusus"}"
        SettingsPage.EDITOR -> "Huruf kode, simpan otomatis, tombol terminal"
        SettingsPage.AI -> "Animasi: ${theme.thinkStyle.label}"
        SettingsPage.SERVER -> client?.server?.name ?: "-"
        SettingsPage.BACKUP -> "Salinan database & konfigurasi"
        SettingsPage.UPDATE -> update?.let { "Versi baru tersedia (build ${it.build})" } ?: "Versi ${BuildConfig.VERSION_NAME}"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Kit.gutter, vertical = Kit.s),
           verticalArrangement = Arrangement.spacedBy(Kit.m)) {
        SearchField(query, { query = it }, "Cari pengaturan")
        if (query.isNotBlank()) {
            val found = SettingsCatalog.search(query, perms)
            if (found.isEmpty()) EmptyState(Icons.Default.Search, "Tidak ada pengaturan bernama \"${query.trim()}\".")
            else SectionCard(padded = false) {
                found.forEach { e -> ListRow(e.title, supporting = e.page.title, chevron = true, onClick = { onPage(e.page) }) }
            }
            return@Column
        }
        val pages = SettingsCatalog.pages(perms)
        // Tiga kelompok pendek: orangnya, aplikasinya, servernya.
        listOf(listOf(SettingsPage.ACCOUNT, SettingsPage.USERS),
               listOf(SettingsPage.LOOK, SettingsPage.EDITOR, SettingsPage.AI, SettingsPage.UPDATE),
               listOf(SettingsPage.SERVER, SettingsPage.BACKUP)).forEach { group ->
            SectionCard(padded = false) {
                group.filter { it in pages }.forEach { p ->
                    ListRow(p.title, supporting = now(p), supportingLines = 1, chevron = true,
                            leading = {
                                if (p == SettingsPage.ACCOUNT) UserAvatar(client, user, Kit.tile)
                                else IconTile(pageIcon(p), if (p == SettingsPage.AI) MenuGroup.AI else MenuGroup.SYSTEM)
                            }, onClick = { onPage(p) })
                }
            }
        }
    }
}

/** Pengaturan editor & terminal yang paling sering diubah; selebihnya lewat panel lengkap masing-masing. */
@Composable
private fun EditorTerminalSection(vm: AppViewModel) {
    val ed by vm.editorPrefs.collectAsState()
    val term by vm.terminalPrefs.collectAsState()
    var editorAll by remember { mutableStateOf(false) }
    var terminalAll by remember { mutableStateOf(false) }
    SectionCard("Editor", padded = false) {
        ToggleRow("Simpan otomatis", ed.autoSave, { vm.setEditorPrefs(ed.copy(autoSave = it)) }, supporting = "Dua detik setelah berhenti mengetik")
        ToggleRow("Bantuan kode pintar", ed.lsp, { vm.setEditorPrefs(ed.copy(lsp = it)) }, supporting = "Saran, penanda error, dan lompat ke definisi")
        ToggleRow("Tombol simbol di bawah kode", ed.keyBar, { vm.setEditorPrefs(ed.copy(keyBar = it)) })
        ToggleRow("Ketuk kode memunculkan keyboard", ed.tapKeyboard, { vm.setEditorPrefs(ed.copy(tapKeyboard = it)) })
        ListRow("Huruf, warna, dan lainnya", supporting = "${EditorFonts[ed.fontFamily] ?: ed.fontFamily}, ukuran ${ed.fontSize}", chevron = true,
                onClick = { editorAll = true })
    }
    SectionCard("Terminal", padded = false) {
        ToggleRow("Tombol tambahan", term.showKeys, { vm.setTerminalPrefs(term.copy(showKeys = it)) }, supporting = "ESC, CTRL, ALT, dan panah seperti Termux")
        ToggleRow("Ketuk terminal memunculkan keyboard", term.tapKeyboard, { vm.setTerminalPrefs(term.copy(tapKeyboard = it)) })
        ListRow("Huruf, tema, dan kursor", supporting = "${EditorFonts[term.fontFamily] ?: term.fontFamily}, ukuran ${term.fontSize}", chevron = true,
                onClick = { terminalAll = true })
    }
    if (editorAll) EditorSettingsDialog(vm) { editorAll = false }
    if (terminalAll) TerminalSettingsDialog(term, onChange = { vm.setTerminalPrefs(it) }, onDismiss = { terminalAll = false })
}

@Composable
private fun UpdateCard(vm: AppViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val install by ApkInstaller.events.collectAsState()
    val autoRelease by UpdateChecker.available.collectAsState()
    var release by remember { mutableStateOf<AppRelease?>(null) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    val updater = remember { AppUpdater() }
    // Versi server dari /system/health (server yang sedang tersambung) untuk dibandingkan dengan versi aplikasi.
    val client by vm.client.collectAsState()
    var serverVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.health() }.onSuccess { serverVersion = it.version.ifBlank { null } }
    }
    val r = release ?: autoRelease
    val newer = r != null && r.build > BuildConfig.VERSION_CODE
    SectionCard("Versi", info = "Aplikasi memeriksa versi terbaru di GitHub saat dibuka, saat kembali ke aplikasi, dan tiap 6 jam. " +
        "Bila ada yang baru, muncul notifikasi dan pemberitahuan di atas layar.\n\nPemasangan tetap butuh persetujuanmu di layar Android, " +
        "dan hanya diterima bila tanda tangan aplikasinya sama.",
        action = { StatusPill(if (newer) "Ada versi baru" else "Terpasang", if (newer) Tone.ACCENT else Tone.OK) }) {
        DetailLine("Aplikasi", VersionCompat.appLabel(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
        DetailLine("Server", serverVersion?.let { "v$it" } ?: if (client == null) "belum tersambung" else "…")
        VersionCompat.mismatchWarning(BuildConfig.VERSION_NAME, serverVersion)?.let {
            Text(it, color = dangerText(), style = MaterialTheme.typography.bodySmall)
        }
        if (r != null && newer) {
            Text("Tersedia ${r.title}", style = MaterialTheme.typography.bodyLarge)
            PrimaryButton("Unduh & pasang (${formatBytes(r.sizeBytes)})", {
                if (!ApkInstaller.canInstall(ctx)) {
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
                } else scope.launch {
                    val dest = File(ctx.cacheDir, "update/CodingServer.apk")
                    runCatching {
                        progress = 0f
                        updater.download(r, dest) { done, total -> progress = if (total > 0) done.toFloat() / total else null }
                        ApkInstaller.install(ctx, dest)
                    }.onFailure { updateMsg = it.message }
                    progress = null
                }
            }, Modifier.fillMaxWidth(), icon = Icons.Default.SystemUpdate, busy = progress != null)
        }
        progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
        updateMsg?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        when (val e = install) {
            is InstallEvent.Failed -> Text(e.message, color = dangerText())
            InstallEvent.WaitingUser -> Text("Setujui pemasangan di layar Android…")
            InstallEvent.Success -> Text("Versi baru terpasang")
            InstallEvent.None -> {}
        }
        SecondaryButton("Periksa sekarang", {
            updateMsg = "Memeriksa…"
            scope.launch {
                runCatching { UpdateChecker.check(ctx, force = true) }.onSuccess { found ->
                    release = found
                    updateMsg = if (found != null) null else "Sudah versi terbaru"
                }.onFailure { updateMsg = it.message }
            }
        }, Modifier.fillMaxWidth())
    }
}

/** Cadangan server (khusus admin utama) — ditampilkan di Pengaturan dan Monitor. */
@Composable
fun BackupCard(vm: AppViewModel) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    val scope = rememberCoroutineScope()
    var backups by remember { mutableStateOf<List<BackupInfo>?>(null) }
    var busy by remember { mutableStateOf(false) }
    if (user?.permissions?.contains("system") != true) return
    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.backups() }.onSuccess { backups = it.backups }
    }
    SectionCard("Cadangan server", supporting = "Salinan database & konfigurasi, langsung diperiksa setelah dibuat",
                info = "Mengembalikan cadangan dilakukan di server:\nscripts/backup.py restore NAMA") {
        backups?.forEach { b ->
            Column {
                Text(b.name, style = MaterialTheme.typography.bodyMedium)
                Text("${formatTime(b.created_at)}, ${formatBytes(b.size)}", style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (backups?.isEmpty() == true) Text("Belum ada cadangan.", style = MaterialTheme.typography.bodyMedium)
        PrimaryButton("Buat cadangan", {
            client?.let { c ->
                busy = true
                scope.launch {
                    apiCall { c.api.createBackup(BackupCreate("android")) }.onSuccess {
                        vm.toast("Cadangan ${it.name} dibuat dan lolos pemeriksaan")
                        apiCall { c.api.backups() }.onSuccess { b -> backups = b.backups }
                    }.onFailure { vm.toast(it.message ?: "Gagal membuat cadangan") }
                    busy = false
                }
            }
        }, Modifier.fillMaxWidth(), busy = busy)
    }
}
