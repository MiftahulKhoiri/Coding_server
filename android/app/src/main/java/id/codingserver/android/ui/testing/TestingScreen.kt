package id.codingserver.android.ui.testing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.DetectedTest
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.data.api.TestCase
import id.codingserver.android.data.api.TestResults
import id.codingserver.android.data.api.TestRun
import id.codingserver.android.data.api.TestRunRequest
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.ErrorCard
import id.codingserver.android.ui.common.formatTime
import id.codingserver.android.ui.theme.ErrRed
import id.codingserver.android.ui.theme.Mono
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val RUNNING = setOf("QUEUED", "STARTING", "RUNNING")

/** Penyaring "ulangi yang gagal" sesuai framework (null = framework tidak mendukung beberapa nama sekaligus). */
fun failedFilter(framework: String, failed: List<String>): String? {
    if (failed.isEmpty()) return null
    return when (framework) {
        "pytest" -> failed.map { it.substringAfterLast("::").substringBefore("[") }.distinct().joinToString(" or ")
        "go" -> "^(" + failed.map { it.substringBefore("/") }.distinct().joinToString("|") + ")$"
        "unittest", "cargo" -> failed.singleOrNull()?.substringAfterLast(if (framework == "cargo") "::" else ".")
        else -> null
    }
}

@Composable
private fun statusColor(s: String): Color = when (s) {
    "passed" -> OkGreen
    "failed", "error", "timeout" -> ErrRed
    "skipped", "cancelled" -> WarnAmber
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun statusMark(s: String) = when (s) {
    "passed" -> "✓"; "failed" -> "✗"; "error" -> "‼"; "skipped" -> "○"; else -> "•"
}

/**
 * Testing Center: perintah uji yang terdeteksi server (pytest, unittest, go test, cargo test, zig build test,
 * prove, npm test, make test), jalankan dengan penyaring nama tes, hasil per kasus, dan riwayat.
 */
@Composable
fun TestingScreen(vm: AppViewModel, onOpenOutput: () -> Unit, onOpenFile: (FileEntry) -> Unit) {
    val client by vm.client.collectAsState()
    val project by vm.project.collectAsState()
    var tests by remember { mutableStateOf<List<DetectedTest>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<TestResults?>(null) }
    var history by remember { mutableStateOf<List<TestRun>>(emptyList()) }
    var running by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var onlyFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(client, project?.id, reload) {
        val c = client ?: return@LaunchedEffect
        val pid = project?.id ?: return@LaunchedEffect
        apiCall { c.api.detectTests(pid) }
            .onSuccess { tests = it.tests; error = null; if (selected !in it.tests.map { t -> t.id }) selected = it.tests.firstOrNull()?.id }
            .onFailure { error = it.message }
        apiCall { c.api.testHistory(pid) }.onSuccess { h ->
            history = h.runs
            if (results == null) h.runs.firstOrNull()?.let { r ->
                apiCall { c.api.testResults(r.process_id) }.onSuccess { results = it }
            }
        }
    }
    // Selama uji berjalan: ambil hasil tiap 2 detik sampai selesai.
    LaunchedEffect(client, running) {
        val c = client ?: return@LaunchedEffect
        val id = running ?: return@LaunchedEffect
        while (true) {
            delay(2000)
            val r = apiCall { c.api.testResults(id) }.getOrNull() ?: continue
            results = r
            if (r.status !in RUNNING) { running = null; reload++; break }
        }
    }

    fun start(flt: String?) {
        val c = client ?: return
        val pid = project?.id ?: return
        val id = selected ?: return
        scope.launch {
            apiCall { c.api.runTests(TestRunRequest(pid, id, flt?.takeIf { it.isNotBlank() })) }
                .onSuccess { job -> vm.attach(job); running = job.process_id; error = null; expanded = null
                    results = TestResults(job.process_id, framework = id, status = job.status) }
                .onFailure { error = it.message }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
           verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (project == null) { Text("Buka proyek dulu (menu Proyek)."); return@Column }
        Text("Testing Center · ${project?.name}", style = MaterialTheme.typography.titleMedium)
        val list = tests
        when {
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            list.isEmpty() -> Text("Tidak ada perintah uji terdeteksi. Didukung: pytest/unittest (test_*.py), go test (go.mod), " +
                "cargo test (Cargo.toml), zig build test (build.zig), prove (folder t/), npm test, make test.",
                style = MaterialTheme.typography.bodySmall)
            else -> {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    list.forEach { t -> FilterChip(selected == t.id, { selected = t.id }, label = { Text(t.framework) }) }
                }
                list.firstOrNull { it.id == selected }?.let { t ->
                    Text(t.command, style = Mono, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (t.note.isNotBlank()) Text(t.note, style = MaterialTheme.typography.bodySmall)
                    if (t.filter) OutlinedTextField(filter, { filter = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Penyaring nama tes (opsional)") },
                        placeholder = { Text(if (t.id == "go") "^TestLogin$" else "test_login") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(enabled = running == null && selected != null, onClick = { start(filter) }) {
                        Text(if (running != null) "Berjalan…" else "Jalankan uji")
                    }
                    val r = results
                    val failedNames = r?.cases?.filter { it.status == "failed" || it.status == "error" }?.map { it.name }.orEmpty()
                    val refilter = r?.let { failedFilter(it.framework, failedNames) }
                    if (r != null && refilter != null && r.framework == selected) OutlinedButton(enabled = running == null,
                        onClick = { filter = refilter; start(refilter) }) { Text("Ulangi yang gagal") }
                    TextButton(onClick = onOpenOutput) { Text("Output") }
                }
            }
        }
        if (running != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { ErrorCard(it) }

        results?.let { r -> ResultsCard(r, onlyFailed, { onlyFailed = it }, expanded, { expanded = if (expanded == it) null else it },
            onOpenFile = { path -> onOpenFile(FileEntry(path.substringAfterLast('/'), path, "file")) }) }

        if (history.isNotEmpty()) {
            HorizontalDivider()
            Text("Riwayat", style = MaterialTheme.typography.titleSmall)
            history.forEach { h ->
                Row(Modifier.fillMaxWidth().clickable {
                    val c = client ?: return@clickable
                    scope.launch { apiCall { c.api.testResults(h.process_id) }.onSuccess { results = it; expanded = null } }
                }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val st = when { h.status in RUNNING -> "running"; h.status == "COMPLETED" && h.exit_code == 0 -> "passed"
                                    h.status == "CANCELLED" -> "cancelled"; else -> "failed" }
                    Text(statusMark(st), color = statusColor(st))
                    Spacer(Modifier.width(8.dp))
                    Text(h.framework, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(buildString {
                        h.started_at?.let { append(formatTime(it)) }
                        h.duration?.let { append(" · %.1f dtk".format(it)) }
                    }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ResultsCard(
    r: TestResults, onlyFailed: Boolean, setOnlyFailed: (Boolean) -> Unit, expanded: String?, toggle: (String) -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val s = r.summary
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val res = if (r.status in RUNNING) "running" else s.result
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when (res) {
                    "passed" -> "LULUS"; "failed" -> "GAGAL"; "running" -> "BERJALAN"; "timeout" -> "WAKTU HABIS"
                    "cancelled" -> "DIBATALKAN"; else -> res.uppercase()
                }, color = statusColor(if (res == "running") "" else res), style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                Text("${r.framework}" + (r.duration?.let { " · %.1f dtk".format(it) } ?: ""),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                if (s.failed + s.error > 0) TextButton(onClick = { setOnlyFailed(!onlyFailed) }) {
                    Text(if (onlyFailed) "Semua" else "Hanya gagal")
                }
            }
            if (s.total > 0) Text("✓ ${s.passed}  ✗ ${s.failed}  ‼ ${s.error}  ○ ${s.skipped}  dari ${s.total}",
                style = MaterialTheme.typography.bodyMedium)
            else if (res != "running") Text("Tidak ada rincian per tes untuk framework ini — lihat layar Output.",
                style = MaterialTheme.typography.bodySmall)
            r.cases.filter { !onlyFailed || it.status == "failed" || it.status == "error" }.take(500).forEach { c ->
                CaseRow(c, expanded == c.name, { toggle(c.name) }, onOpenFile)
            }
        }
    }
}

@Composable
private fun CaseRow(c: TestCase, open: Boolean, onToggle: () -> Unit, onOpenFile: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(statusMark(c.status), color = statusColor(c.status))
            Spacer(Modifier.width(6.dp))
            Text(c.name, style = MaterialTheme.typography.bodySmall, maxLines = if (open) 4 else 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            c.duration?.let { Text("%.2fs".format(it), style = MaterialTheme.typography.labelSmall) }
        }
        if (open) {
            c.message?.let { SelectionContainer { Text(it, style = Mono, color = statusColor(c.status),
                modifier = Modifier.horizontalScroll(rememberScrollState())) } }
            c.file?.let { f -> TextButton(onClick = { onOpenFile(f) }) { Text("Buka $f") } }
        }
    }
}
