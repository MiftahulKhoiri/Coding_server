package id.codingserver.android.ui.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import id.codingserver.android.ui.common.kit.ErrorState
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.KitSheet
import id.codingserver.android.ui.common.kit.KitTextButton
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.SecondaryButton
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.common.kit.dangerText
import id.codingserver.android.ui.theme.Mono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** "https://github.com/user/repo.git" -> "user/repo" (untuk judul panel). */
fun repoLabel(url: String): String =
    url.removeSuffix("/").removeSuffix(".git").substringAfter("github.com").trimStart('/', ':').ifBlank { url }

/** Ringkasan singkat untuk badge ikon Git di Explorer: jumlah file berubah + commit belum di-push. */
fun GitStatus.pending(): Int = files.size + ahead

/**
 * Panel Git cepat di Project Explorer — hanya untuk proyek hasil clone dari GitHub.
 * Tombol utama "Simpan & Push" = commit semua perubahan lalu push dalam satu ketukan.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GitQuickSheet(
    vm: AppViewModel, c: ApiClient, p: Project,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,          // dipanggil setelah pull/commit/push -> refresh pohon & badge
    onOpenFullGit: () -> Unit,
) {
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

    val st = status
    KitSheet(onDismiss, st?.let { repoLabel(it.remote_url) } ?: p.name, "Branch ${st?.branch_name?.ifBlank { "-" } ?: "…"}") { close ->
        Column(Modifier.fillMaxWidth().padding(horizontal = Kit.xl), verticalArrangement = Arrangement.spacedBy(Kit.m)) {
            val s = status
            if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (s != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Kit.s), verticalArrangement = Arrangement.spacedBy(Kit.xs)) {
                    StatusPill(if (s.files.isEmpty()) "Tidak ada perubahan" else "${s.files.size} file berubah",
                               if (s.files.isEmpty()) Tone.OK else Tone.ACCENT)
                    if (s.ahead > 0) StatusPill("${s.ahead} commit belum dikirim", Tone.ACCENT)
                    if (s.behind > 0) StatusPill("${s.behind} commit baru di GitHub, Pull dulu", Tone.WARN)
                }
                if (s.files.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(Kit.wellShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(Kit.m)) {
                    s.files.forEach { f ->
                        val tag = when {
                            f.index == "?" -> "baru"; f.index == "D" || f.worktree == "D" -> "hapus"
                            f.index == "A" -> "baru"; else -> "ubah"
                        }
                        Text("$tag  ${f.path}", style = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (unsaved.isNotEmpty()) Text(
                "Belum disimpan di editor: ${unsaved.joinToString { it.name }}. Simpan dulu supaya ikut terkirim.",
                color = dangerText(), style = MaterialTheme.typography.bodySmall,
            )

            OutlinedTextField(message, { message = it }, label = { Text("Pesan commit (boleh kosong)") },
                modifier = Modifier.fillMaxWidth(), singleLine = false, maxLines = 3, shape = Kit.controlShape)

            PrimaryButton("Simpan & Push ke GitHub", icon = Icons.Default.CloudUpload,
                enabled = busy == null && s != null && (s.files.isNotEmpty() || s.ahead > 0),
                onClick = {
                    val msg = commitMessage(); message = ""
                    if (s!!.files.isNotEmpty()) run("Simpan & Push",
                        "commit" to { c.api.gitCommit(GitCommit(p.id, msg, true)) },
                        "push" to { c.api.gitPush(GitRemoteOp(p.id)) })
                    else run("Push", "push" to { c.api.gitPush(GitRemoteOp(p.id)) })
                },
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SecondaryButton("Pull", icon = Icons.Default.CloudDownload, enabled = busy == null, onClick = {
                    run("Pull", "pull" to { c.api.gitPull(GitRemoteOp(p.id)) })
                })
                SecondaryButton("Commit saja", icon = Icons.Default.Save, enabled = busy == null && s?.files?.isNotEmpty() == true, onClick = {
                    val msg = commitMessage(); message = ""
                    run("Commit", "commit" to { c.api.gitCommit(GitCommit(p.id, msg, true)) })
                })
                SecondaryButton("Push saja", icon = Icons.Default.CloudUpload, enabled = busy == null, onClick = {
                    run("Push", "push" to { c.api.gitPush(GitRemoteOp(p.id)) })
                })
                SecondaryButton("Diff", icon = Icons.Default.Difference, enabled = busy == null, onClick = {
                    run("Diff", "diff" to { c.api.gitDiff(p.id) })
                })
                SecondaryButton("Riwayat", icon = Icons.Default.History, enabled = busy == null, onClick = {
                    scope.launch {
                        apiCall { c.api.gitLog(p.id, 15) }.onSuccess { l ->
                            output = l.commits.joinToString("\n") { "${it.hash.take(7)} ${it.message} — ${it.author}" }
                                .ifBlank { "Belum ada commit." }
                        }.onFailure { output = "Riwayat gagal: ${it.message}" }
                    }
                })
            }

            if (authHint) ErrorState("GitHub menolak login. Tautkan GitHub di Pengaturan, Profil & akun tertaut (centang Izinkan push), " +
                "atau isi Token Git di menu Git lengkap.")

            if (output.isNotBlank()) SelectionContainer {
                Text(output, Modifier.fillMaxWidth().clip(Kit.wellShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(Kit.m), style = Mono)
            }

            KitTextButton("Buka Git lengkap (branch, remote, token)", { close(onOpenFullGit) })
        }
    }
}
