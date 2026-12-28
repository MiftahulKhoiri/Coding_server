package id.codingserver.android.ui.projects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.ui.common.formatBytes

enum class FileAction {
    OPEN, RUN, DOWNLOAD, SHARE, UPLOAD, NEW_FILE, NEW_FOLDER, RENAME, COPY, MOVE, FAVORITE, TERMINAL, DELETE
}

/** Aksi yang boleh tampil untuk [e]; yang tidak diizinkan peran pengguna disembunyikan (server tetap memeriksa). */
fun fileActions(e: FileEntry, perms: Set<String>): List<FileAction> = buildList {
    val write = "write" in perms
    if (!e.isFolder) add(FileAction.OPEN)
    if (!e.isFolder && "execute" in perms) add(FileAction.RUN)
    if ("read" in perms) {
        add(FileAction.DOWNLOAD)
        if (!e.isFolder) add(FileAction.SHARE)
    }
    // Server menolak unggahan ke dalam .git (bisa merusak repo).
    if (write && e.isFolder && ".git" !in e.path.split('/')) add(FileAction.UPLOAD)
    if (write && e.isFolder) { add(FileAction.NEW_FILE); add(FileAction.NEW_FOLDER) }
    if (write) { add(FileAction.RENAME); add(FileAction.COPY); add(FileAction.MOVE) }
    if (!e.isFolder) add(FileAction.FAVORITE)
    if ("terminal" in perms) add(FileAction.TERMINAL)
    if ("delete" in perms) add(FileAction.DELETE)
}

private fun look(a: FileAction, folder: Boolean): Pair<ImageVector, String> = when (a) {
    FileAction.OPEN -> Icons.Default.EditNote to "Buka"
    FileAction.RUN -> Icons.Default.PlayArrow to "Jalankan"
    FileAction.DOWNLOAD -> if (folder) Icons.Default.Archive to "Unduh ke HP (ZIP)" else Icons.Default.Download to "Unduh ke HP"
    FileAction.SHARE -> Icons.Default.Share to "Bagikan"
    FileAction.UPLOAD -> Icons.Default.Upload to "Unggah ke folder ini"
    FileAction.NEW_FILE -> Icons.AutoMirrored.Filled.NoteAdd to "File baru di sini"
    FileAction.NEW_FOLDER -> Icons.Default.CreateNewFolder to "Folder baru di sini"
    FileAction.RENAME -> Icons.Default.Edit to "Ganti nama"
    FileAction.COPY -> Icons.Default.ContentCopy to "Salin"
    FileAction.MOVE -> Icons.AutoMirrored.Filled.DriveFileMove to "Pindahkan"
    FileAction.FAVORITE -> Icons.Default.StarBorder to "Tambah ke favorit"
    FileAction.TERMINAL -> Icons.Default.Terminal to if (folder) "Buka di terminal" else "Buka foldernya di terminal"
    FileAction.DELETE -> Icons.Default.Delete to "Hapus"
}

/** Menu aksi satu file/folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileActionSheet(e: FileEntry, perms: Set<String>, onDismiss: () -> Unit, onAction: (FileAction) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text((if (e.isFolder) "Folder" else formatBytes(e.size)) + " · /${e.path}", maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            fileActions(e, perms).forEach { a ->
                val (icon, label) = look(a, e.isFolder)
                SheetRow(icon, label, danger = a == FileAction.DELETE) { onDismiss(); onAction(a) }
            }
        }
    }
}

/** Tombol +: unggah dari HP, file baru, folder baru. [current] = folder yang terakhir dibuka ("" = akar). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(current: String, onDismiss: () -> Unit, onUpload: (String) -> Unit, onNewFile: (String) -> Unit, onNewFolder: (String) -> Unit) {
    var target by remember { mutableStateOf(current) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text("Tambah ke proyek", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleMedium)
            if (current.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(current, "").forEach { f ->
                    FilterChip(selected = target == f, onClick = { target = f }, label = { Text(if (f.isEmpty()) "Akar proyek" else "/$f") })
                }
            }
            SheetRow(Icons.Default.Upload, "Unggah dari HP", "Foto, dokumen, atau file apa pun; bisa banyak sekaligus") { onDismiss(); onUpload(target) }
            SheetRow(Icons.AutoMirrored.Filled.NoteAdd, "File baru") { onDismiss(); onNewFile(target) }
            SheetRow(Icons.Default.CreateNewFolder, "Folder baru") { onDismiss(); onNewFolder(target) }
        }
    }
}

@Composable
private fun SheetRow(icon: ImageVector, label: String, detail: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) color else MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(start = 20.dp)) {
            Text(label, color = color)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
