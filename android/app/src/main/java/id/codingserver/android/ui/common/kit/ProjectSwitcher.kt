package id.codingserver.android.ui.common.kit

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.Project
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.formatTime

/** Urutan & pencarian daftar proyek (fungsi murni; diuji di KitTest). Proyek yang sedang dibuka selalu di atas. */
object ProjectList {
    fun arrange(all: List<Project>, currentId: String?, query: String = ""): List<Project> {
        val q = query.trim()
        return all.filter { q.isEmpty() || it.name.contains(q, true) || it.language.contains(q, true) || it.description.contains(q, true) }
            .sortedWith(compareByDescending<Project> { it.id == currentId }.thenByDescending { it.updated_at })
    }

    /** "Python, 29 Des 01:57" (bahasa, terakhir diubah). */
    fun describe(p: Project): String =
        listOf(langName(p.language), formatTime(p.updated_at)).joinToString(", ")
}

/** Panel pilih proyek; dibuka lewat `LocalAppShell.current.pickProject()`. */
@Composable
fun ProjectSwitcher(vm: AppViewModel, onDismiss: () -> Unit, onAllProjects: () -> Unit) {
    val client by vm.client.collectAsState()
    val current by vm.project.collectAsState()
    var projects by remember { mutableStateOf<List<Project>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(client, reload) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.projects() }.onSuccess { projects = it; error = null }.onFailure { error = it.message ?: "Gagal memuat proyek" }
    }
    KitSheet(onDismiss, "Pilih proyek", scroll = false) { close ->
        val all = projects
        error?.let { ErrorState(it, Modifier.padding(Kit.l)) { reload++ } }
        when {
            all == null -> if (error == null) LoadingState(rows = 3)
            all.isEmpty() -> EmptyState(Icons.Default.FolderOpen, "Belum ada proyek di server ini.", actionLabel = "Buat proyek",
                                        onAction = { close(onAllProjects) })
            else -> {
                if (all.size > 6) SearchField(query, { query = it }, "Cari proyek", Modifier.padding(horizontal = Kit.l, vertical = Kit.s))
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 460.dp)) {
                    items(ProjectList.arrange(all, current?.id, query), key = { it.id }) { p ->
                        val on = p.id == current?.id
                        ListRow(p.name, Modifier.padding(horizontal = Kit.s), supporting = ProjectList.describe(p), titleLines = 1,
                                leading = { LangTile(p.language, Icons.Default.Folder) },
                                trailing = if (on) ({ Icon(Icons.Default.Check, "Sedang dibuka", tint = accentText(),
                                                          modifier = Modifier.padding(end = Kit.s)) }) else null,
                                onClick = { close { if (!on) vm.openProject(p) } })
                    }
                }
                KitTextButton("Kelola semua proyek", { close(onAllProjects) }, Modifier.padding(horizontal = Kit.l, vertical = Kit.xs))
            }
        }
    }
}
