package id.codingserver.android.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.GitClone
import id.codingserver.android.data.api.Project
import id.codingserver.android.data.api.ProjectCreate
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.LANGUAGES
import id.codingserver.android.ui.common.kit.ActionSheet
import id.codingserver.android.ui.common.kit.ButtonRow
import id.codingserver.android.ui.common.kit.ChoiceChips
import id.codingserver.android.ui.common.kit.ConfirmSheet
import id.codingserver.android.ui.common.kit.EmptyState
import id.codingserver.android.ui.common.kit.ErrorState
import id.codingserver.android.ui.common.kit.FieldLabel
import id.codingserver.android.ui.common.kit.InputSheet
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.KitAction
import id.codingserver.android.ui.common.kit.KitSheet
import id.codingserver.android.ui.common.kit.langName
import id.codingserver.android.ui.common.kit.LangTile
import id.codingserver.android.ui.common.kit.ListRow
import id.codingserver.android.ui.common.kit.LoadingState
import id.codingserver.android.ui.common.kit.LocalAppShell
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.ProjectList
import id.codingserver.android.ui.common.kit.SearchField
import id.codingserver.android.ui.common.kit.SecondaryButton
import id.codingserver.android.ui.common.kit.ShellBar
import id.codingserver.android.ui.common.kit.accentText
import id.codingserver.android.ui.home.HomeMenu
import kotlinx.coroutines.launch

/** Kelola proyek: cari, buka, buat, clone dari Git, hapus. */
@Composable
fun ProjectsScreen(vm: AppViewModel, onOpen: (Project) -> Unit) {
    val client by vm.client.collectAsState()
    val current by vm.project.collectAsState()
    val me by vm.user.collectAsState()
    var projects by remember { mutableStateOf<List<Project>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var cloning by remember { mutableStateOf(false) }
    var busyClone by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Project?>(null) }
    var deleting by remember { mutableStateOf<Project?>(null) }
    val scope = rememberCoroutineScope()
    val shell = LocalAppShell.current
    // Peran tanpa hak tulis (Runner/Viewer) tidak bisa membuat atau meng-clone proyek.
    val canWrite = me?.permissions?.contains("write") == true
    val canDelete = me?.permissions?.contains("delete") == true

    LaunchedEffect(client, reload) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.projects() }.onSuccess { projects = it; error = null }.onFailure { error = it.message }
    }
    fun open(p: Project) { vm.openProject(p); onOpen(p) }

    ShellBar(listOf(KitAction("Muat ulang", Icons.Default.Refresh, pinned = true) { reload++ }))
    Column(Modifier.fillMaxSize()) {
        val list = projects
        error?.let { ErrorState(it, Modifier.padding(horizontal = Kit.gutter, vertical = Kit.s)) { reload++ } }
        if (busyClone) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            list == null -> if (error == null) LoadingState()
            list.isEmpty() -> EmptyState(Icons.Default.Folder, "Belum ada proyek di server ini.",
                actionLabel = if (canWrite) "Buat proyek" else null, onAction = { creating = true },
                secondLabel = "Clone dari Git", onSecond = { cloning = true })
            else -> {
                if (list.size > 5) SearchField(query, { query = it }, "Cari proyek", Modifier.padding(horizontal = Kit.gutter, vertical = Kit.xs))
                LazyColumn(Modifier.weight(1f)) {
                    val shown = ProjectList.arrange(list, current?.id, query)
                    if (shown.isEmpty()) item { EmptyState(Icons.Default.Search, "Tidak ada proyek bernama \"${query.trim()}\".") }
                    items(shown, key = { it.id }) { p ->
                        ListRow(p.name, titleLines = 1, supportingLines = 3,
                            supporting = ProjectList.describe(p) + if (p.description.isNotBlank()) "\n${p.description}" else "",
                            leading = { LangTile(p.language, Icons.Default.Folder, 44.dp) },
                            trailing = {
                                if (current?.id == p.id) Icon(Icons.Default.Check, "Sedang dibuka", tint = accentText())
                                IconButton({ menuFor = p }) { Icon(Icons.Default.MoreVert, "Aksi untuk ${p.name}") }
                            },
                            onLongClick = { menuFor = p }, onClick = { open(p) })
                    }
                }
                if (canWrite) ButtonRow(Modifier.padding(horizontal = Kit.gutter, vertical = Kit.s)) {
                    SecondaryButton("Clone Git", { cloning = true }, Modifier.weight(1f), icon = Icons.Default.CloudDownload, busy = busyClone)
                    PrimaryButton("Proyek baru", { creating = true }, Modifier.weight(1f), icon = Icons.Default.Add)
                }
            }
        }
    }

    menuFor?.let { p ->
        ActionSheet(p.name, listOfNotNull(
            KitAction("Buka file proyek", Icons.Default.FolderOpen) { open(p) },
            if (HomeMenu.isAllowed("terminal", me?.permissions.orEmpty()))
                KitAction("Buka di terminal", Icons.Default.Terminal) { vm.openProject(p); vm.openTerminalAt(""); shell.open("terminal") } else null,
            if (canWrite) KitAction("Buka Git", Icons.Default.AccountTree) { vm.openProject(p); shell.open("git") } else null,
            if (canDelete) KitAction("Hapus proyek", Icons.Default.Delete, danger = true) { deleting = p } else null,
        ), { menuFor = null }, supporting = p.description.ifBlank { null })
    }
    if (creating) CreateProjectSheet({ creating = false }) { name, lang, desc ->
        val c = client ?: return@CreateProjectSheet
        scope.launch {
            apiCall { c.api.createProject(ProjectCreate(name, desc, lang)) }
                .onSuccess { reload++; open(it) }.onFailure { vm.toast(it.message ?: "Gagal membuat proyek") }
        }
    }
    if (cloning) InputSheet("Clone dari Git", "Alamat repo", "Clone", placeholder = "https://github.com/nama/repo.git", onConfirm = { url ->
        val c = client ?: return@InputSheet
        busyClone = true
        scope.launch {
            apiCall { c.api.gitClone(GitClone(url)) }
                .onSuccess { vm.openProject(it.project); reload++; vm.toast("${it.project.name} selesai di-clone") }
                .onFailure { vm.toast(it.message ?: "Clone gagal") }
            busyClone = false
        }
    }, onDismiss = { cloning = false })
    deleting?.let { p ->
        ConfirmSheet("Hapus \"${p.name}\"?", "Semua file proyek ini di server ikut terhapus dan tidak bisa dikembalikan.", "Hapus proyek", onConfirm = {
            val c = client ?: return@ConfirmSheet
            scope.launch {
                apiCall { c.api.deleteProject(p.id) }.onSuccess {
                    if (current?.id == p.id) vm.closeProject()
                    reload++
                }.onFailure { vm.toast(it.message ?: "Gagal menghapus") }
            }
        }, onDismiss = { deleting = null })
    }
}

@Composable
private fun CreateProjectSheet(onDismiss: () -> Unit, onCreate: (String, String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("python") }
    KitSheet(onDismiss, "Proyek baru") { close ->
        Column(Modifier.padding(horizontal = Kit.xl), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nama proyek") }, singleLine = true, shape = Kit.controlShape,
                              modifier = Modifier.fillMaxWidth())
            OutlinedTextField(desc, { desc = it }, label = { Text("Deskripsi (boleh kosong)") }, shape = Kit.controlShape,
                              modifier = Modifier.fillMaxWidth())
            FieldLabel("Mulai dari contoh")
            ChoiceChips(LANGUAGES + "", lang, { lang = it }) { Text(if (it.isBlank()) "Kosong" else langName(it)) }
            ButtonRow(Modifier.padding(vertical = Kit.s)) {
                SecondaryButton("Batal", { close {} }, Modifier.weight(1f))
                PrimaryButton("Buat proyek", { close { onCreate(name.trim(), lang, desc.trim()) } }, Modifier.weight(1f), enabled = name.isNotBlank())
            }
        }
    }
}
