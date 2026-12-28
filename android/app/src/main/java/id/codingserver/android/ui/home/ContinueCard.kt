package id.codingserver.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.data.api.RecentFile
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.EditorTab
import id.codingserver.android.ui.RunningProcess
import id.codingserver.android.ui.common.kit.IconTile
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.KitTextButton
import id.codingserver.android.ui.common.kit.LangTile
import id.codingserver.android.ui.common.kit.ListRow
import id.codingserver.android.ui.common.kit.LocalAppShell
import id.codingserver.android.ui.common.kit.PollEffect
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.TileButton
import kotlinx.coroutines.launch

/** Isi kartu Lanjutkan dari tab editor & riwayat file server (fungsi murni; diuji di HomeMenuTest). */
object ContinueLogic {
    data class Files(val last: String?, val others: List<String>)

    /** [last] = tab aktif proyek ini, lalu tab lain, lalu file terakhir di server. [others] = file baru lainnya. */
    fun files(projectId: String, tabs: List<EditorTab>, activeId: String?, recent: List<RecentFile>, max: Int = 5): Files {
        val mine = tabs.filter { it.projectId == projectId }
        val order = (listOfNotNull(mine.firstOrNull { it.id == activeId }) + mine.asReversed()).map { it.path } +
            recent.filter { it.project_id == projectId }.map { it.path }
        val all = order.distinct()
        return Files(all.firstOrNull(), all.drop(1).take(max))
    }
}

/** Kartu Lanjutkan: proyek yang dibuka + file terakhir, dengan Buka, Jalankan, Terminal. */
@Composable
internal fun ContinueCard(vm: AppViewModel, onOpen: (String) -> Unit) {
    val client by vm.client.collectAsState()
    val project by vm.project.collectAsState()
    val tabs by vm.tabs.collectAsState()
    val activeId by vm.activeTab.collectAsState()
    val user by vm.user.collectAsState()
    val perms = user?.permissions.orEmpty()
    val shell = LocalAppShell.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var recent by remember { mutableStateOf<List<RecentFile>>(emptyList()) }
    var starting by remember { mutableStateOf(false) }
    LaunchedEffect(client, project?.id) {
        client?.let { c -> apiCall { c.api.recent() }.onSuccess { recent = it.files } }
    }

    Surface(shape = Kit.cardShape, color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.fillMaxWidth()) {
        val p = project
        if (p == null) {
            Column(Modifier.padding(Kit.inset), verticalArrangement = Arrangement.spacedBy(Kit.m)) {
                Text("Pilih proyek untuk mulai menulis kode.", style = MaterialTheme.typography.bodyLarge)
                PrimaryButton("Pilih proyek", shell::pickProject, Modifier.fillMaxWidth(), icon = Icons.Default.Folder)
            }
            return@Surface
        }
        val files = remember(p.id, tabs, activeId, recent) { ContinueLogic.files(p.id, tabs, activeId, recent) }
        fun openFile(path: String) { vm.addOrFocusTab(EditorTab(p.id, path, null)); onOpen("editor") }
        fun runFile(path: String) {
            val tab = tabs.firstOrNull { it.projectId == p.id && it.path == path }
            if (tab?.dirty == true) { vm.toast("${tab.name} belum disimpan. Simpan dulu, lalu jalankan."); openFile(path); return }
            starting = true
            scope.launch {
                vm.execute(FileEntry(path.substringAfterLast('/'), path, "file"), build = false, projectId = p.id)
                    .onSuccess { onOpen("output") }.onFailure { vm.toast(it.message ?: "Gagal menjalankan") }
                starting = false
            }
        }
        Column(Modifier.padding(start = Kit.m, end = Kit.m, top = Kit.m, bottom = if (files.others.isEmpty()) Kit.m else Kit.xs),
               verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            Row(
                Modifier.fillMaxWidth().clip(Kit.controlShape)
                    .clickable(role = Role.Button, onClickLabel = "Ganti proyek", onClick = shell::pickProject).heightIn(min = Kit.touch),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Kit.m),
            ) {
                LangTile(p.language, Icons.Default.Folder, 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
                         overflow = TextOverflow.Ellipsis)
                    // Awal path dipotong: nama file di ujung yang penting.
                    Text(files.last ?: "Belum ada file yang dibuka", style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                         overflow = TextOverflow.StartEllipsis)
                }
                Icon(Icons.Default.UnfoldMore, null)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Kit.s)) {
                val last = files.last
                TileButton(if (last != null) "Buka" else "Pilih file", if (last != null) Icons.Default.Code else Icons.Default.Folder,
                           Modifier.weight(1f), primary = true) { if (last != null) openFile(last) else onOpen("explorer") }
                if ("execute" in perms) TileButton("Jalankan", Icons.Default.PlayArrow, Modifier.weight(1f),
                                                   enabled = last != null && !starting) { last?.let(::runFile) }
                if ("terminal" in perms) TileButton("Terminal", Icons.Default.Terminal, Modifier.weight(1f)) { onOpen("terminal") }
            }
            if (files.others.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Kit.s)) {
                files.others.forEach { path ->
                    Box(Modifier.heightIn(min = Kit.touch).clip(Kit.wellShape).clickable(role = Role.Button) { openFile(path) },
                        contentAlignment = Alignment.Center) {
                        Text(path.substringAfterLast('/'), style = MaterialTheme.typography.labelLarge, maxLines = 1,
                             modifier = Modifier.clip(Kit.wellShape).background(cs.onPrimaryContainer.copy(alpha = 0.10f))
                                 .padding(horizontal = Kit.m, vertical = Kit.s))
                    }
                }
            }
        }
    }
}

/** Proses yang sedang berjalan di server; tidak tampil bila tidak ada. */
@Composable
internal fun RunningStrip(vm: AppViewModel, onOpen: (String) -> Unit, onAll: () -> Unit) {
    val client by vm.client.collectAsState()
    var procs by remember { mutableStateOf<List<RunningProcess>>(emptyList()) }
    PollEffect(client, everyMs = 6_000) { procs = vm.runningProcesses() }
    if (procs.isEmpty()) return
    SectionCard(padded = false) {
        procs.take(2).forEach { p ->
            ListRow(processTitle(p), supporting = p.detail, titleLines = 1, supportingLines = 1, chevron = true,
                    leading = { ProcessTile(p) }, onClick = { openProcess(vm, p, onOpen) })
        }
        if (procs.size > 2) KitTextButton("Lihat ${procs.size - 2} proses lain", onAll, Modifier.padding(horizontal = Kit.xs))
    }
}

/** Judul tanpa emoji awalan (ikon sudah menunjukkan jenisnya). */
internal fun processTitle(p: RunningProcess): String = p.title.dropWhile { !it.isLetterOrDigit() }.ifBlank { p.title }

@Composable
internal fun ProcessTile(p: RunningProcess) = when (p.kind) {
    RunningProcess.Kind.AGENT -> IconTile(Icons.Default.AutoFixHigh, MenuGroup.AI)
    RunningProcess.Kind.BENCH -> IconTile(Icons.Default.Science, MenuGroup.AI)
    RunningProcess.Kind.RUN -> IconTile(Icons.Default.PlayArrow, MenuGroup.DEVELOPMENT)
}

internal fun openProcess(vm: AppViewModel, p: RunningProcess, onOpen: (String) -> Unit) {
    if (p.kind == RunningProcess.Kind.AGENT) vm.openAgentTask(p.targetId)
    onOpen(p.route)
}
