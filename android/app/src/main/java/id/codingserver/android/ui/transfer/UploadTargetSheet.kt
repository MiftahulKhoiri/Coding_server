package id.codingserver.android.ui.transfer

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.Project
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.ErrorCard

/** File dibagikan dari aplikasi lain: pilih proyek, lalu foldernya, lalu unggah. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadTargetSheet(vm: AppViewModel, uris: List<Uri>, onDismiss: () -> Unit) {
    val client by vm.client.collectAsState()
    val me by vm.user.collectAsState()
    var project by remember { mutableStateOf(vm.project.value) }
    var folder by remember { mutableStateOf("") }
    var projects by remember { mutableStateOf<List<Project>?>(null) }
    var folders by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val c = client ?: return
    val p = project

    LaunchedEffect(c, p?.id, folder, reload) {
        error = null
        if (p == null) {
            projects = null
            apiCall { c.api.projects() }.onSuccess { projects = it }.onFailure { error = it.message }
        } else {
            folders = null
            apiCall { c.api.tree(p.id, folder, 1) }
                .onSuccess { t -> folders = t.children.orEmpty().filter { it.isFolder && it.name != ".git" }.map { it.path } }
                .onFailure { error = it.message }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text("Unggah ${uris.size} file ke server", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
            if (me != null && "write" !in me?.permissions.orEmpty()) {
                Text("Akunmu tidak punya izin menulis file di server ini.", Modifier.padding(16.dp))
                return@Column
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                if (p != null) IconButton(onClick = {
                    if (folder.isEmpty()) project = null else folder = folder.substringBeforeLast('/', "")
                }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, if (folder.isEmpty()) "Pilih proyek lain" else "Folder di atasnya") }
                Text(if (p == null) "Pilih proyek" else p.name + if (folder.isEmpty()) "" else "/$folder",
                    Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            error?.let { ErrorCard(it) { reload++ } }
            val loading = error == null && (if (p == null) projects == null else folders == null)
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp)) {
                if (loading) item { CircularProgressIndicator(Modifier.padding(24.dp)) }
                if (p == null) {
                    if (projects?.isEmpty() == true) item { Text("Belum ada proyek. Buat dulu di menu Proyek.", Modifier.padding(16.dp)) }
                    items(projects.orEmpty(), key = { it.id }) { pr -> PickRow(pr.name) { project = pr; folder = "" } }
                } else {
                    if (folders?.isEmpty() == true) item { Text("Tidak ada subfolder di sini", Modifier.padding(16.dp)) }
                    items(folders.orEmpty(), key = { it }) { f -> PickRow(f.substringAfterLast('/')) { folder = f } }
                }
            }
            if (p != null) Button(
                enabled = error == null,
                onClick = { vm.transfers.upload(p.id, p.name, folder, uris); onDismiss(); vm.openProject(p); vm.requestRoute("explorer") },
                modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 48.dp),
            ) {
                Icon(Icons.Default.Upload, null)
                Text("Unggah ke sini", Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun PickRow(name: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
        Text(name, Modifier.padding(start = 16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
