package id.codingserver.android.ui.projects

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.FavoriteRequest
import id.codingserver.android.data.api.FileCreate
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.data.api.FileMove
import id.codingserver.android.data.api.FileRename
import id.codingserver.android.data.api.GitStatus
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.data.transfer.TransferDirection
import id.codingserver.android.data.transfer.TransferNames
import id.codingserver.android.data.transfer.TransferStatus
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.ConfirmDialog
import id.codingserver.android.ui.common.ErrorCard
import id.codingserver.android.ui.common.InputDialog
import id.codingserver.android.ui.common.formatBytes
import id.codingserver.android.ui.transfer.DownloadRequest
import id.codingserver.android.ui.transfer.TransferCard
import id.codingserver.android.ui.transfer.rememberDownloader
import id.codingserver.android.ui.transfer.rememberUploadPicker
import kotlinx.coroutines.launch

private sealed interface Dlg {
    data class NewFile(val parent: String) : Dlg
    data class NewFolder(val parent: String) : Dlg
    data class Rename(val e: FileEntry) : Dlg
    data class Delete(val e: FileEntry) : Dlg
    data class Copy(val e: FileEntry) : Dlg
    data class Move(val e: FileEntry) : Dlg
}

/** Baris semu di bawah folder terbuka yang isinya kosong. */
private const val EMPTY_ROW = "empty"

internal fun parentOf(path: String) = if (path.contains('/')) path.substringBeforeLast('/') else ""
private fun join(parent: String, name: String) = if (parent.isEmpty()) name else "$parent/$name"

/** Project Explorer: pohon folder, unggah/unduh HP, buka/buat/ganti nama/hapus/salin/pindah/cari/refresh. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExplorerScreen(vm: AppViewModel, onOpenFile: (FileEntry) -> Unit, onRun: (FileEntry) -> Unit,
                   onInstall: (List<String>) -> Unit = {}, onOpenTerminal: (String) -> Unit = {},
                   onOpenGit: () -> Unit = {}) {
    val client by vm.client.collectAsState()
    val project by vm.project.collectAsState()
    val me by vm.user.collectAsState()
    val perms = me?.permissions.orEmpty().toSet()
    val canWrite = "write" in perms
    val children = remember { mutableStateMapOf<String, List<FileEntry>>() }
    val expanded = remember { mutableStateListOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<Dlg?>(null) }
    var installDlg by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchContent by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<FileEntry>?>(null) }
    // Info Git: hanya terisi bila proyek repo Git dengan remote origin ke GitHub (hasil clone).
    var git by remember { mutableStateOf<GitStatus?>(null) }
    var gitReload by remember { mutableStateOf(0) }
    var gitSheet by remember { mutableStateOf(false) }
    // Folder tempat pengguna sedang bekerja (terakhir dibuka) = tujuan bawaan tombol +.
    var current by remember(project?.id) { mutableStateOf("") }
    var addSheet by remember { mutableStateOf(false) }
    var actions by remember { mutableStateOf<FileEntry?>(null) }
    var binary by remember { mutableStateOf<FileEntry?>(null) }
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val p = project
    val c = client

    if (p == null || c == null) {
        Text("Pilih proyek dulu di menu Proyek.", Modifier.padding(16.dp)); return
    }

    suspend fun load(path: String) {
        apiCall { c.api.tree(p.id, path, 1) }
            .onSuccess { children[path] = it.children ?: emptyList(); error = null }
            .onFailure { error = it.message }
    }

    val upload = rememberUploadPicker(vm, p.id, p.name)
    val download = rememberDownloader(vm)
    fun downloadEntry(e: FileEntry, share: Boolean = false) =
        download(DownloadRequest(p.id, p.name, e.path, zip = e.isFolder, size = if (e.isFolder) -1 else e.size, share = share))
    // File gambar/arsip tidak ada gunanya di editor teks: tawarkan unduh.
    fun openEntry(e: FileEntry) { if (TransferNames.looksBinary(e.name, e.mime)) binary = e else onOpenFile(e) }

    fun refreshAll() = scope.launch { expanded.toList().forEach { load(it) }; gitReload++ }

    LaunchedEffect(p.id, gitReload) {
        // Gagal (bukan repo / tanpa remote) = ikon Git tidak ditampilkan; proyek lokal biasa tetap bersih.
        git = apiCall { c.api.gitStatus(p.id) }.getOrNull()?.takeIf { it.github }
    }

    LaunchedEffect(p.id) { children.clear(); expanded.clear(); expanded.add(""); load("") }

    // Unggahan ke proyek ini selesai → muat ulang foldernya (sekali per kelompok, bukan per file).
    LaunchedEffect(p.id) {
        vm.transfers.manager.finished.collect { t ->
            val more = vm.transfers.manager.items.value.any {
                it.batchId == t.batchId && (it.status == TransferStatus.QUEUED || it.status == TransferStatus.RUNNING)
            }
            if (t.direction == TransferDirection.UPLOAD && t.projectId == p.id && !more) {
                if (t.folder !in expanded) expanded.add(t.folder)
                load(t.folder)
            }
        }
    }

    // flatten pohon menjadi daftar baris (dengan kedalaman)
    val rows = remember(children.toMap(), expanded.toList()) {
        val out = mutableListOf<Pair<FileEntry, Int>>()
        fun walk(path: String, depth: Int) {
            children[path]?.forEach { e ->
                out += e to depth
                if (e.isFolder && e.path in expanded) {
                    if (children[e.path]?.isEmpty() == true) out += FileEntry("", "${e.path}/", EMPTY_ROW) to depth + 1
                    walk(e.path, depth + 1)
                }
            }
        }
        walk("", 0)
        out
    }
    val target = current.takeIf { t -> rows.any { it.first.path == t } }.orEmpty()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = { searching = !searching; results = null }) { Icon(Icons.Default.Search, "Cari") }
            IconButton(onClick = { refreshAll() }) { Icon(Icons.Default.Refresh, "Muat ulang") }
            val g = git?.takeIf { canWrite }
            Box {
                IconButton(onClick = { menu = true }) {
                    BadgedBox(badge = { if ((g?.pending() ?: 0) > 0) Badge { Text("${g?.pending()}") } }) {
                        Icon(Icons.Default.MoreVert, "Menu proyek")
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun entry(icon: ImageVector, label: String, onClick: () -> Unit) =
                        DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { menu = false; onClick() })
                    if (g != null) entry(Icons.Default.Sync, if (g.pending() > 0) "Git (${g.pending()} perubahan)" else "Git") { gitSheet = true }
                    if ("terminal" in perms) entry(Icons.Default.Terminal, "Buka di terminal") { onOpenTerminal("") }
                    if ("execute" in perms) entry(Icons.Default.Extension, "Instal dependensi") { installDlg = true }
                    if ("read" in perms) entry(Icons.Default.Archive, "Unduh proyek (ZIP)") {
                        download(DownloadRequest(p.id, p.name, "", zip = true))
                    }
                }
            }
        }
        if (gitSheet) GitQuickSheet(vm, c, p, onDismiss = { gitSheet = false }, onChanged = { refreshAll() }, onOpenFullGit = onOpenGit)
        if (installDlg) InstallDepsDialog(c, p.id, onInstall = onInstall, onDismiss = { installDlg = false })
        if (searching) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text(if (searchContent) "Cari isi file" else "Cari nama (*.py)") },
                    modifier = Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Switch(searchContent, { searchContent = it })
                    Text("isi", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(enabled = query.isNotBlank(), onClick = {
                    scope.launch {
                        apiCall { c.api.search(p.id, query, searchContent) }.onSuccess { results = it }.onFailure { error = it.message }
                    }
                }) { Icon(Icons.Default.Search, "Cari") }
            }
        }
        error?.let { ErrorCard(it) { refreshAll() } }
        HorizontalDivider()
        val res = results
        Box(Modifier.weight(1f).fillMaxWidth()) {
        if (searching && res != null) {
            LazyColumn(Modifier.fillMaxSize()) {
                item { Text("${res.size} hasil", Modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium) }
                items(res) { e ->
                    Column(Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "Aksi", onLongClick = { actions = e },
                                                                     onClick = { if (e.isFolder) actions = e else openEntry(e) })
                        .heightIn(min = 48.dp).padding(8.dp), verticalArrangement = Arrangement.Center) {
                        Text(e.path + (e.line?.let { ":$it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                        e.text?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        } else {
            if (children[""]?.isEmpty() == true) EmptyProject(canWrite) { upload("") }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = if (canWrite) 88.dp else 8.dp)) {
                items(rows, key = { it.first.path }) { (e, depth) ->
                    if (e.type == EMPTY_ROW) EmptyFolderRow(depth, canWrite) { upload(e.path.trimEnd('/')) }
                    else FileRow(e, depth, e.path in expanded,
                        onClick = {
                            if (e.isFolder) {
                                if (e.path in expanded) { expanded.remove(e.path); current = parentOf(e.path) } else {
                                    expanded.add(e.path); current = e.path; scope.launch { load(e.path) }
                                }
                            } else { current = parentOf(e.path); openEntry(e) }
                        },
                        onMenu = { current = if (e.isFolder) current else parentOf(e.path); actions = e })
                }
            }
        }
        if (canWrite && !(searching && res != null)) FloatingActionButton(
            onClick = { addSheet = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Default.Add, "Tambah: unggah dari HP, file atau folder baru") }
        }
        TransferCard(vm, Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }

    if (addSheet) AddSheet(target, onDismiss = { addSheet = false }, onUpload = { upload(it) },
        onNewFile = { dialog = Dlg.NewFile(it) }, onNewFolder = { dialog = Dlg.NewFolder(it) })
    actions?.let { e ->
        FileActionSheet(e, perms, onDismiss = { actions = null }) { action ->
            when (action) {
                FileAction.OPEN -> openEntry(e)
                FileAction.RUN -> onRun(e)
                FileAction.DOWNLOAD -> downloadEntry(e)
                FileAction.SHARE -> downloadEntry(e, share = true)
                FileAction.UPLOAD -> upload(e.path)
                FileAction.TERMINAL -> onOpenTerminal(if (e.isFolder) e.path else parentOf(e.path))
                FileAction.NEW_FILE -> dialog = Dlg.NewFile(e.path)
                FileAction.NEW_FOLDER -> dialog = Dlg.NewFolder(e.path)
                FileAction.RENAME -> dialog = Dlg.Rename(e)
                FileAction.COPY -> dialog = Dlg.Copy(e)
                FileAction.MOVE -> dialog = Dlg.Move(e)
                FileAction.DELETE -> dialog = Dlg.Delete(e)
                FileAction.FAVORITE -> scope.launch {
                    apiCall { c.api.addFavorite(FavoriteRequest(p.id, e.path)) }.onSuccess { vm.toast("Ditambahkan ke favorit") }
                        .onFailure { vm.toast(it.message ?: "Gagal") }
                }
            }
        }
    }
    binary?.let { e ->
        AlertDialog(
            onDismissRequest = { binary = null },
            title = { Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text("File ini (${formatBytes(e.size)}) bukan teks, jadi tidak bisa disunting di editor. Unduh untuk membukanya di HP.") },
            confirmButton = { TextButton(onClick = { binary = null; downloadEntry(e) }) { Text("Unduh ke HP") } },
            dismissButton = { TextButton(onClick = { binary = null; onOpenFile(e) }) { Text("Buka di editor") } },
        )
    }

    fun done(path: String) = scope.launch { load(path) }

    when (val d = dialog) {
        is Dlg.NewFile -> InputDialog("File baru di /${d.parent}", "Nama file (mis. main.py)", onConfirm = { name ->
            scope.launch {
                apiCall { c.api.create(FileCreate(p.id, join(d.parent, name), "file")) }
                    .onSuccess { done(d.parent); onOpenFile(FileEntry(it.name, it.path, "file")) }
                    .onFailure { vm.toast(it.message ?: "Gagal") }
            }
        }, onDismiss = { dialog = null })
        is Dlg.NewFolder -> InputDialog("Folder baru di /${d.parent}", "Nama folder", onConfirm = { name ->
            scope.launch {
                apiCall { c.api.create(FileCreate(p.id, join(d.parent, name), "folder")) }
                    .onSuccess { done(d.parent) }.onFailure { vm.toast(it.message ?: "Gagal") }
            }
        }, onDismiss = { dialog = null })
        is Dlg.Rename -> InputDialog("Ganti nama", "Nama baru", initial = d.e.name, onConfirm = { name ->
            scope.launch {
                apiCall { c.api.rename(FileRename(p.id, d.e.path, name)) }.onSuccess {
                    vm.renameTabs(p.id, d.e.path, it.path); done(parentOf(d.e.path))
                }.onFailure { vm.toast(it.message ?: "Gagal") }
            }
        }, onDismiss = { dialog = null })
        is Dlg.Copy -> InputDialog("Salin ke", "Path tujuan (folder atau nama baru)", initial = d.e.path + "_salinan", onConfirm = { dest ->
            scope.launch {
                apiCall { c.api.copy(FileMove(p.id, d.e.path, dest)) }.onSuccess { refreshAll() }.onFailure { vm.toast(it.message ?: "Gagal") }
            }
        }, onDismiss = { dialog = null })
        is Dlg.Move -> InputDialog("Pindahkan ke", "Path tujuan (folder atau nama baru)", initial = d.e.path, onConfirm = { dest ->
            scope.launch {
                apiCall { c.api.move(FileMove(p.id, d.e.path, dest)) }.onSuccess {
                    vm.renameTabs(p.id, d.e.path, it.path); refreshAll()
                }.onFailure { vm.toast(it.message ?: "Gagal") }
            }
        }, onDismiss = { dialog = null })
        is Dlg.Delete -> ConfirmDialog("Hapus", "Hapus ${if (d.e.isFolder) "folder" else "file"} \"${d.e.path}\"?" +
            if (d.e.isFolder) " Semua isinya ikut terhapus." else " (Versi lama tetap tersimpan di riwayat.)", "Hapus",
            onConfirm = {
                scope.launch {
                    apiCall { c.api.delete(p.id, d.e.path, recursive = d.e.isFolder) }
                        .onSuccess { vm.closeTab("${p.id}:${d.e.path}"); done(parentOf(d.e.path)) }
                        .onFailure { vm.toast(it.message ?: "Gagal") }
                }
            }, onDismiss = { dialog = null })
        null -> {}
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(e: FileEntry, depth: Int, isExpanded: Boolean, onClick: () -> Unit, onMenu: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClickLabel = "Aksi", onLongClick = onMenu)
            .heightIn(min = 52.dp).padding(start = (12 + depth * 16).dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when { e.isFolder && isExpanded -> Icons.Default.FolderOpen; e.isFolder -> Icons.Default.Folder
                   else -> Icons.AutoMirrored.Filled.InsertDriveFile },
            if (e.isFolder) (if (isExpanded) "Folder terbuka" else "Folder") else null, Modifier.size(22.dp),
            tint = if (e.isFolder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!e.isFolder) Text(listOf(formatBytes(e.size), e.language).filter { it.isNotBlank() && it != "text" }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onMenu) { Icon(Icons.Default.MoreVert, "Aksi untuk ${e.name}") }
    }
}

@Composable
private fun EmptyFolderRow(depth: Int, canWrite: Boolean, onUpload: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = (12 + depth * 16).dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Folder kosong", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (canWrite) TextButton(onClick = onUpload) { Text("Unggah dari HP") }
    }
}

@Composable
private fun EmptyProject(canWrite: Boolean, onUpload: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.FolderOpen, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Proyek ini masih kosong", style = MaterialTheme.typography.titleMedium)
        if (canWrite) {
            Text("Unggah file dari HP, atau tekan + untuk membuat file baru.", textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onUpload, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Default.Upload, null)
                Text("Unggah dari HP", Modifier.padding(start = 8.dp))
            }
        }
    }
}
