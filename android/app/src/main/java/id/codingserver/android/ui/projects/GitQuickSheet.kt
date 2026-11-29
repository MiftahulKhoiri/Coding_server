package id.codingserver.android.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.GitCommit
import id.codingserver.android.data.api.GitRemoteOp
import id.codingserver.android.data.api.GitResult
import id.codingserver.android.data.api.GitStatus
import id.codingserver.android.data.api.Project
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.theme.Mono
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "https://github.com/user/repo.git" -> "user/repo" (untuk judul panel). */
fun repoLabel(url: String): String =
    url.removeSuffix("/").removeSuffix(".git").substringAfter("github.com").trimStart('/', ':').ifBlank { url }

/** Ringkasan singkat untuk badge ikon Git di Explorer: jumlah file berubah + commit belum di-push. */
fun GitStatus.pending(): Int = files.size + ahead

/**
 * Panel Git cepat di Project Explorer — hanya untuk proyek hasil clone dari GitHub.
 * Tombol utama "Simpan & Push" = commit semua perubahan lalu push dalam satu ketukan.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GitQuickSheet(
    vm: AppViewModel, c: ApiClient, p: Project,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,          // dipanggil setelah pull/commit/push -> refresh pohon & badge
    onOpenFullGit: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val tabs by vm.tabs.collectAsState()
    var status by remember { mutableStateOf<GitStatus?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var authHint by remember { mutableStateOf(false) }

    LaunchedEffect(p.id, reload) {
        apiCall { c.api.gitStatus(p.id) }.onSuccess { status = it }.onFailure { output = "Status gagal: ${it.message}" }
    }

    val unsaved = tabs.filter { it.projectId == p.id && it.dirty }

    fun describe(label: String, r: GitResult): String =
        "$label: ${if (r.ok) "berhasil" else "GAGAL (exit ${r.exit_code})"}\n${r.stdout}\n${r.stderr}".trim()

    fun needsAuth(r: GitResult) = !r.ok && listOf("Authentication", "could not read Username", "403", "Permission")
        .any { r.stderr.contains(it, ignoreCase = true) }

    /** Jalankan serangkaian langkah git; berhenti di langkah pertama yang gagal. */
    fun run(label: String, vararg steps: Pair<String, suspend () -> GitResult>) {
        if (busy != null) return
        scope.launch {
            busy = label; authHint = false
            val log = StringBuilder()
            for ((name, step) in steps) {
                val res = apiCall { step() }
                val r = res.getOrNull()
                if (r == null) { log.appendLine("$name gagal: ${res.exceptionOrNull()?.message}"); break }
                log.appendLine(describe(name, r)).appendLine()
                if (needsAuth(r)) authHint = true
                if (!r.ok) break
            }
            output = log.toString().trim()
            busy = null; reload++; onChanged()
        }
    }

    fun commitMessage() = message.trim().ifBlank {
        "Update dari Coding Server " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val s = status
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Sync, null)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("Git · ${s?.let { repoLabel(it.remote_url) } ?: p.name}", style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Branch: ${s?.branch_name?.ifBlank { "-" } ?: "…"}", style = MaterialTheme.typography.labelMedium)
                }
                if (busy != null) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }

            if (s != null) {
                val parts = buildList {
                    add(if (s.files.isEmpty()) "Tidak ada perubahan" else "${s.files.size} file berubah")
                    if (s.ahead > 0) add("${s.ahead} commit belum di-push")
                    if (s.behind > 0) add("${s.behind} commit baru di GitHub (Pull dulu)")
                }
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                if (s.files.isNotEmpty()) Card(colors = CardDefaults.cardColors()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(8.dp)) {
                        s.files.forEach { f ->
                            val tag = when {
                                f.index == "?" -> "baru"; f.index == "D" || f.worktree == "D" -> "hapus"
                                f.index == "A" -> "baru"; else -> "ubah"
                            }
                            Text("[$tag] ${f.path}", style = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            if (unsaved.isNotEmpty()) Text(
                "⚠ ${unsaved.size} file di editor belum disimpan (${unsaved.joinToString { it.name }}). Simpan dulu supaya ikut ter-commit.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            )

            OutlinedTextField(message, { message = it }, label = { Text("Pesan commit (boleh kosong)") },
                modifier = Modifier.fillMaxWidth(), singleLine = false, maxLines = 3)

            Button(
                enabled = busy == null && s != null && (s.files.isNotEmpty() || s.ahead > 0),
                onClick = {
                    val msg = commitMessage(); message = ""
                    if (s!!.files.isNotEmpty()) run("Simpan & Push",
                        "commit" to { c.api.gitCommit(GitCommit(p.id, msg, true)) },
                        "push" to { c.api.gitPush(GitRemoteOp(p.id)) })
                    else run("Push", "push" to { c.api.gitPush(GitRemoteOp(p.id)) })
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Icon(Icons.Default.CloudUpload, null); Text("  Simpan & Push ke GitHub") }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SmallAction(Icons.Default.CloudDownload, "Pull", busy == null) {
                    run("Pull", "pull" to { c.api.gitPull(GitRemoteOp(p.id)) })
                }
                SmallAction(Icons.Default.Save, "Commit saja", busy == null && s?.files?.isNotEmpty() == true) {
                    val msg = commitMessage(); message = ""
                    run("Commit", "commit" to { c.api.gitCommit(GitCommit(p.id, msg, true)) })
                }
                SmallAction(Icons.Default.CloudUpload, "Push saja", busy == null) {
                    run("Push", "push" to { c.api.gitPush(GitRemoteOp(p.id)) })
                }
                SmallAction(Icons.Default.Difference, "Diff", busy == null) {
                    run("Diff", "diff" to { c.api.gitDiff(p.id) })
                }
                SmallAction(Icons.Default.History, "Riwayat", busy == null) {
                    scope.launch {
                        apiCall { c.api.gitLog(p.id, 15) }.onSuccess { l ->
                            output = l.commits.joinToString("\n") { "${it.hash.take(7)} ${it.message} — ${it.author}" }
                                .ifBlank { "Belum ada commit." }
                        }.onFailure { output = "Riwayat gagal: ${it.message}" }
                    }
                }
            }

            if (authHint) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(
                    "GitHub menolak login. Tautkan GitHub di Pengaturan → Akun tertaut (centang Izinkan push), atau isi Token Git di menu Git lengkap.",
                    Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall,
                )
            }

            if (output.isNotBlank()) Card {
                SelectionContainer {
                    Text(output, Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(8.dp),
                        style = Mono)
                }
            }

            TextButton(onClick = { onDismiss(); onOpenFullGit() }, modifier = Modifier.align(Alignment.End)) {
                Icon(Icons.Default.Key, null, Modifier.size(16.dp)); Text("  Git lengkap (branch, remote, token)")
            }
        }
    }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) { Icon(icon, null, Modifier.size(18.dp)); Text(" $label") }
}
