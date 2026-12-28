package id.codingserver.android.ui.agent

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import id.codingserver.android.agent.AgentMonitorService
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.AIDecisionIn
import id.codingserver.android.data.api.AIProposalItem
import id.codingserver.android.data.api.AgentEvent
import id.codingserver.android.data.api.AgentStreamEvent
import id.codingserver.android.data.api.agentStream
import id.codingserver.android.data.api.AgentTask
import id.codingserver.android.data.api.AgentTaskCreate
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.apiCall
import androidx.compose.foundation.layout.Box
import id.codingserver.android.ui.ai.LiveModelPanel
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.ai.EditCard
import id.codingserver.android.ui.common.ConfirmDialog
import id.codingserver.android.ui.common.ErrorCard
import id.codingserver.android.ui.common.InfoButton
import id.codingserver.android.ui.common.formatDuration
import id.codingserver.android.ui.common.formatTime
import id.codingserver.android.ui.theme.ErrRed
import id.codingserver.android.ui.theme.Mono
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val ACTIVE = setOf("PENDING", "PLANNING", "INSPECTING", "EXECUTING", "BUILDING", "TESTING", "REVIEWING", "FIXING")
private val TERMINAL = setOf("COMPLETED", "FAILED", "CANCELLED")

private fun statusLabel(s: String): Pair<String, Color> = when (s) {
    "PENDING" -> "Antre" to Color.Gray
    "PLANNING" -> "Merencanakan" to WarnAmber
    "INSPECTING" -> "Memeriksa" to WarnAmber
    "EXECUTING" -> "Mengerjakan" to WarnAmber
    "WAITING_APPROVAL" -> "Menunggu persetujuan" to Color(0xFF1E88E5)
    "BUILDING" -> "Build" to WarnAmber
    "TESTING" -> "Menguji" to WarnAmber
    "REVIEWING" -> "Meninjau" to WarnAmber
    "FIXING" -> "Memperbaiki" to WarnAmber
    "COMPLETED" -> "Selesai" to OkGreen
    "FAILED" -> "Gagal" to ErrRed
    "CANCELLED" -> "Dibatalkan" to Color.Gray
    "PAUSED" -> "Dijeda" to Color.Gray
    else -> s to Color.Gray
}

/** Agent Tasks: AI mengerjakan tugas di proyek (rencana → ubah file → uji → laporan) dengan persetujuan pengguna. */
@Composable
fun AgentScreen(vm: AppViewModel, onOpenModels: () -> Unit) {
    val client by vm.client.collectAsState()
    val project by vm.project.collectAsState()
    val target by vm.agentTarget.collectAsState()
    // Task yang sedang dilihat tetap terbuka saat pindah tujuan lalu kembali.
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    // Izin notifikasi (Android 13+) agar pemantau latar belakang bisa memberi kabar task selesai/butuh persetujuan.
    val ctx = LocalContext.current
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // Dibuka dari notifikasi → langsung tampilkan detail task tersebut.
    LaunchedEffect(target) {
        target?.let { selected = it; vm.consumeAgentTarget() }
    }

    val c = client
    val p = project
    if (c == null) { Text("Hubungkan ke server dulu untuk memakai AI Agent.", Modifier.padding(16.dp)); return }
    val sel = selected
    // Detail task tetap bisa dibuka (mis. dari notifikasi) walau proyeknya belum/berbeda dibuka.
    if (sel != null) { TaskDetail(vm, c, p?.id ?: "", sel, onBack = { selected = null }); return }
    if (p == null) { id.codingserver.android.ui.common.kit.NoProjectState(); return }
    TaskList(vm, c, p.id, p.name, onOpen = { selected = it }, onOpenModels = onOpenModels)
}

@Composable
private fun TaskList(vm: AppViewModel, c: ApiClient, projectId: String, projectName: String,
                     onOpen: (String) -> Unit, onOpenModels: () -> Unit) {
    var tasks by remember { mutableStateOf<List<AgentTask>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showNew by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    LaunchedEffect(projectId, reload) {
        while (true) {
            apiCall { c.api.agentTasks(projectId) }.onSuccess { tasks = it.tasks; error = null }
                .onFailure { error = it.message }
            // Ada task aktif → pemantau latar belakang menyala (tetap jalan walau aplikasi ditutup).
            if (tasks.orEmpty().any { it.status in ACTIVE }) AgentMonitorService.start(ctx)
            // Polling hanya selama ada task aktif; selain itu cukup sekali.
            if (tasks.orEmpty().none { it.status in ACTIVE }) break
            delay(3000)
        }
    }

    Scaffold(floatingActionButton = {
        FloatingActionButton(onClick = { showNew = true }) { Icon(Icons.Default.Add, "Task baru") }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Proyek: $projectName", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = onOpenModels) { Icon(Icons.Default.Psychology, "Pengaturan AI Agent") }
                IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, "Muat ulang") }
            }
            error?.let { ErrorCard(it) { reload++ } }
            val list = tasks
            when {
                list == null && error == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp))
                list.isNullOrEmpty() -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Belum ada task. Tekan + untuk memberi tugas ke agen.", style = MaterialTheme.typography.bodyMedium,
                         modifier = Modifier.weight(1f))
                    InfoButton("Cara kerja AI Agent",
                        "Tulis tugasnya, mis. \"perbaiki error di main.py dan pastikan test lulus\".\n\n" +
                            "Agen akan memeriksa proyek, membuat rencana, mengusulkan perubahan (perlu persetujuanmu), " +
                            "menjalankan build/test di sandbox, lalu memberi laporan.\n\nAgen berjalan di server: aplikasi " +
                            "boleh ditutup, notifikasi muncul saat selesai / butuh persetujuan.\n\nPastikan model sudah " +
                            "diterapkan di menu AI Pengaturan (atau atur peran di AI Pengaturan → AI Agent).")
                }
                else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list.orEmpty(), key = { it.id }) { t -> TaskRow(t) { onOpen(t.id) } }
                    item { androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 72.dp)) }
                }
            }
        }
    }

    // Bawaan "Terapkan otomatis" mengikuti Izin agent di Model AI → AI Agent.
    var approvalMode by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(showNew) { if (showNew) apiCall { c.api.agentModels() }.onSuccess { approvalMode = it.approval_mode } }
    if (showNew) NewTaskDialog(approvalMode, onDismiss = { showNew = false }) { desc, auto ->
        showNew = false
        scope.launch {
            apiCall { c.api.agentCreate(AgentTaskCreate(projectId, desc, auto_apply = auto)) }
                .onSuccess { AgentMonitorService.start(ctx); onOpen(it.id) }
                .onFailure {
                    vm.toast(it.message ?: "Gagal membuat task")
                    if (it.message?.contains("AI Pengaturan") == true || it.message?.contains("model", true) == true) onOpenModels()
                }
        }
    }
}

@Composable
private fun TaskRow(t: AgentTask, onClick: () -> Unit) {
    val (label, color) = statusLabel(t.status)
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentAnimation(agentPhase(t.status), 36.dp)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp))
                Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2,
                     overflow = TextOverflow.Ellipsis)
                Text(label, color = color, style = MaterialTheme.typography.labelMedium)
            }
            if (t.status in ACTIVE || t.status == "WAITING_APPROVAL")
                LinearProgressIndicator(progress = { t.progress.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            if (t.current_op.isNotBlank()) Text(t.current_op, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                                overflow = TextOverflow.Ellipsis)
            Text(
                "${formatTime(t.created_at)} · langkah ${t.steps_used}/${t.max_steps}" +
                    (t.duration?.let { " · ${formatDuration(it.toLong())}" } ?: "") +
                    (if (t.pending_proposals > 0) " · ${t.pending_proposals} proposal menunggu" else ""),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun NewTaskDialog(approvalMode: String?, onDismiss: () -> Unit, onCreate: (String, Boolean) -> Unit) {
    var desc by remember { mutableStateOf("") }
    var auto by remember(approvalMode) { mutableStateOf(approvalMode != null && approvalMode != "manual") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Task agen baru") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(desc, { desc = it }, label = { Text("Apa yang harus dikerjakan?") },
                                  modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp), maxLines = 10)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(auto, { auto = it })
                    Text("Terapkan otomatis", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    InfoButton("Terapkan otomatis", "Perubahan file berisiko rendah/sedang langsung diterapkan tanpa menunggu " +
                        "persetujuanmu (tetap tercatat & bisa dibatalkan). Perubahan berisiko TINGGI tetap minta persetujuan, " +
                        "kecuali Izin agent diatur \"Penuh\".\n\nTanpa ini, agent berhenti sebelum menjalankan/menguji kode " +
                        "sampai kamu menyetujui perubahannya di Approval Center.\n\nBawaannya diatur di AI Pengaturan → AI Agent → Izin agent.")
                }
                if (auto && approvalMode == "penuh") Text("Mode penuh: agent jalan terus tanpa berhenti, termasuk perubahan berisiko tinggi.",
                                                          style = MaterialTheme.typography.labelSmall)
                if (!auto) Text("Agent akan berhenti menunggu persetujuanmu sebelum menjalankan kode.",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(desc.trim(), auto) }, enabled = desc.isNotBlank()) { Text("Mulai") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskDetail(vm: AppViewModel, c: ApiClient, projectId: String, taskId: String, onBack: () -> Unit) {
    var task by remember(taskId) { mutableStateOf<AgentTask?>(null) }
    var proposals by remember(taskId) { mutableStateOf<List<AIProposalItem>>(emptyList()) }
    val events = remember(taskId) { mutableStateListOf<AgentEvent>() }
    var error by remember(taskId) { mutableStateOf<String?>(null) }
    var busy by remember(taskId) { mutableStateOf(false) }
    var tab by remember(taskId) { mutableIntStateOf(0) }
    var confirmCancel by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showLive by remember(taskId) { mutableStateOf(false) }
    var tick by remember(taskId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    // Proyek milik task (task bisa dibuka dari notifikasi saat proyek lain sedang terbuka).
    val pid = task?.project_id?.takeIf { it.isNotBlank() } ?: projectId

    suspend fun refresh() {
        apiCall { c.api.agentTask(taskId) }.onSuccess { task = it; error = null }.onFailure { error = it.message }
        // Mis. setelah proposal disetujui agen lanjut lagi → nyalakan lagi pemantau latar belakang.
        if (task?.status in ACTIVE) AgentMonitorService.start(ctx)
        val after = events.lastOrNull()?.id ?: 0
        apiCall { c.api.agentEvents(taskId, after) }.onSuccess { events.addAll(it.events) }
        apiCall { c.api.agentProposals(taskId) }.onSuccess { proposals = it.proposals }
    }

    LaunchedEffect(taskId, tick) {
        refresh()
        // Task aktif: pantau lewat WebSocket (server mendorong perubahan); bila gagal, kembali ke polling.
        while (true) {
            val st = task?.status ?: break
            if (st in TERMINAL || st == "PAUSED") break
            var failed = false
            c.ensureFreshToken()
            agentStream(c, taskId, events.lastOrNull()?.id ?: 0).collect { ev ->
                when (ev) {
                    is AgentStreamEvent.TaskUpdate -> { task = ev.task; error = null
                        if (ev.task.status in ACTIVE) AgentMonitorService.start(ctx) }
                    is AgentStreamEvent.Events -> {
                        val known = events.mapTo(HashSet()) { it.id }
                        events.addAll(ev.events.filter { it.id !in known })
                    }
                    is AgentStreamEvent.Proposals -> proposals = ev.proposals
                    is AgentStreamEvent.End -> task = ev.task
                    is AgentStreamEvent.Failed -> failed = true
                }
            }
            delay(if (failed) (if (task?.status == "WAITING_APPROVAL") 4000L else 2000L) else 500L)
            refresh()
        }
    }

    fun act(call: suspend () -> Unit) {
        busy = true
        scope.launch {
            runCatching { call() }
            busy = false
            tick++
        }
    }

    fun decide(e: AIProposalItem, approve: Boolean) = act {
        apiCall { c.api.aiDecide(e.id, AIDecisionIn(pid, approve, confirm_high_risk = e.risk == "HIGH")) }
            .onFailure { vm.toast(it.message ?: "Gagal") }
    }

    // Satu daftar yang bisa digulir: kartu status & panel model ikut tergulir ke atas saat membaca
    // Log/Rencana/Perubahan, sedangkan baris tab tetap menempel di atas (stickyHeader).
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "title") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                Text(task?.title ?: "Task", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1,
                     overflow = TextOverflow.Ellipsis)
            }
        }
        error?.let { msg -> item(key = "error") { ErrorCard(msg) { tick++ } } }
        val t = task
        if (t == null) {
            item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(12.dp)) }
            return@LazyColumn
        }
        item(key = "hero") {
            // Kartu animasi status: berpikir, merencanakan, mengerjakan, menguji, selesai, gagal, …
            val lastKind = events.lastOrNull { it.kind != "plan" && it.kind != "report" }?.kind
            val lastThought = events.lastOrNull { it.kind == "thought" }?.let { str(it, "text") }
            val lastStage = events.lastOrNull { it.kind == "status" && str(it, "status") !in setOf("FAILED", "PAUSED", "CANCELLED") }
                ?.let { str(it, "status") }
            val lastThink = events.lastOrNull { it.kind == "thinking" }
            val worker = lastThink?.let { e ->
                listOf(roleName(str(e, "role")), str(e, "model")).filter { it.isNotBlank() }.joinToString(" · ")
            }?.takeIf { it.isNotBlank() }
            val escalated = events.lastOrNull { it.kind == "escalation" || it.kind == "escalation_end" }?.kind == "escalation"
            AgentStatusHero(t, lastKind, lastThought, lastStage, worker, escalated)
        }
        // Proses model secara langsung (seperti di Laboratorium): tahap, kecepatan, dan teks yang sedang ditulis.
        t.live?.takeIf { t.status in ACTIVE }?.let { l ->
            item(key = "live") {
                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Box(Modifier.padding(10.dp)) {
                        LiveModelPanel(l, header = listOf("🔴 Langsung", roleName(l.role.orEmpty()), l.model.orEmpty())
                            .filter { it.isNotBlank() }.joinToString(" · "), textMaxHeight = 140)
                    }
                }
            }
        }
        item(key = "actions") {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (t.status in ACTIVE) {
                    OutlinedButton(enabled = !busy, onClick = { act { apiCall { c.api.agentPause(taskId) }.onFailure { vm.toast(it.message ?: "") } } }) { Text("Jeda") }
                    OutlinedButton(enabled = !busy, onClick = { confirmCancel = true }) { Text("Batalkan") }
                    Button(onClick = { showLive = true }) { Text("🔴 Live") }
                }
                if (t.status == "PAUSED" || (t.status == "WAITING_APPROVAL" && t.pending_proposals == 0))
                    Button(enabled = !busy, onClick = { act { apiCall { c.api.agentResume(taskId) }.onFailure { vm.toast(it.message ?: "") } } }) { Text("Lanjutkan") }
                if (t.status == "WAITING_APPROVAL") OutlinedButton(enabled = !busy, onClick = { confirmCancel = true }) { Text("Batalkan") }
                if (t.status == "FAILED" || t.status == "CANCELLED")
                    Button(enabled = !busy, onClick = { act { apiCall { c.api.agentResume(taskId) }.onFailure { vm.toast(it.message ?: "") } } }) { Text("Ulangi") }
                if (t.status in TERMINAL || t.status == "PAUSED")
                    TextButton(enabled = !busy, onClick = { confirmDelete = true }) { Text("Hapus") }
            }
        }
        stickyHeader(key = "tabs") {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                HorizontalDivider(Modifier.padding(top = 6.dp))
                val tabs = listOf("Perubahan (${proposals.size})", "Rencana", "Log", "Laporan", "🔴 Live")
                // Tab Live langsung membuka layar penuh (editor/terminal langsung); tab lain tetap di daftar ini.
                androidx.compose.material3.ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                    tabs.forEachIndexed { i, s ->
                        Tab(selected = tab == i, onClick = { if (i == tabs.lastIndex) showLive = true else tab = i },
                            text = { Text(s, maxLines = 1) })
                    }
                }
            }
        }
        val pad = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        when (tab) {
            0 -> {
                if (t.status == "WAITING_APPROVAL") item(key = "wait") {
                    Row(pad, verticalAlignment = Alignment.CenterVertically) {
                        Text("⏸ Menunggu keputusanmu", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF1E88E5),
                             modifier = Modifier.weight(1f))
                        InfoButton("Menunggu persetujuan", "Agen menunggu keputusanmu (Terapkan / Tolak) atas perubahan di bawah " +
                            "sebelum menjalankan atau menguji kode. Setelah semua diputuskan, task lanjut otomatis.")
                    }
                }
                if (proposals.isEmpty()) item(key = "noprop") { Text("Belum ada perubahan file.", pad, style = MaterialTheme.typography.bodyMedium) }
                items(proposals, key = { "p${it.id}" }) { e ->
                    Box(pad) {
                        EditCard(e, busy = busy, onApply = { decide(e, true) }, onReject = { decide(e, false) }, onRevert = {
                            act { apiCall { c.api.aiRevert(e.id, AIDecisionIn(pid)) }.onFailure { vm.toast(it.message ?: "Gagal") } }
                        }, loadHunks = { apiCall { c.api.aiHunks(e.id, pid) }.getOrNull()?.hunks.orEmpty() },
                        onApplyHunks = { sel -> act {
                            apiCall { c.api.aiDecide(e.id, AIDecisionIn(pid, true, confirm_high_risk = e.risk == "HIGH", hunks = sel)) }
                                .onFailure { vm.toast(it.message ?: "Gagal") }
                        } })
                    }
                }
            }
            1 -> {
                item(key = "desc") { Text(t.description, pad, style = MaterialTheme.typography.bodyMedium) }
                if (t.plan.isEmpty()) item(key = "noplan") { Text("Rencana belum dibuat.", pad, style = MaterialTheme.typography.bodySmall) }
                items(t.plan) { s ->
                    val mark = when (s.status) { "done" -> "✓"; "in_progress" -> "▶"; "failed" -> "✗"; "skipped" -> "–"; else -> "○" }
                    Column(pad) {
                        Text("$mark ${s.id}. ${s.description}", style = MaterialTheme.typography.bodyMedium)
                        val extra = listOfNotNull(
                            s.files.takeIf { it.isNotEmpty() }?.joinToString(", "),
                            s.verification.takeIf { it.isNotBlank() }?.let { "cek: $it" },
                            "risiko ${s.risk}",
                        ).joinToString(" · ")
                        Text(extra, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            2 -> {
                if (events.isEmpty()) item(key = "nolog") { Text("Belum ada log.", pad, style = MaterialTheme.typography.bodySmall) }
                // Log terbaru di paling atas (tidak perlu menggeser ke bawah untuk melihat langkah terakhir).
                items(events.asReversed(), key = { "e${it.id}" }) { ev -> Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) { EventRow(ev) } }
            }
            else -> item(key = "report") { ReportView(t) }
        }
    }

    task?.let { lt ->
        if (showLive) AgentLiveScreen(c, lt, events, statusLabel(lt.status).first) { showLive = false }
    }
    if (confirmCancel) ConfirmDialog("Batalkan task?", "Proses yang sedang berjalan dihentikan. Perubahan yang sudah " +
        "diterapkan tetap ada (bisa dibatalkan per file).", "Batalkan task",
        onConfirm = { act { apiCall { c.api.agentCancel(taskId) }.onFailure { vm.toast(it.message ?: "") } } },
        onDismiss = { confirmCancel = false })
    if (confirmDelete) ConfirmDialog("Hapus task?", "Riwayat & log task dihapus. File proyek tidak berubah.", "Hapus",
        onConfirm = { act { apiCall { c.api.agentDelete(taskId) }.onSuccess { onBack() }.onFailure { vm.toast(it.message ?: "") } } },
        onDismiss = { confirmDelete = false })
}

fun roleName(role: String): String = when (role) {
    "planner" -> "Perencana"
    "executor" -> "Pelaksana"
    "reviewer" -> "Peninjau"
    "online" -> "Model online"
    else -> ""
}

private fun str(ev: AgentEvent, key: String): String =
    (ev.data[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

@Composable
private fun EventRow(ev: AgentEvent) {
    val time = formatTime(ev.ts)
    when (ev.kind) {
        "thought" -> Column {
            val who = listOf(roleName(str(ev, "role")), str(ev, "model")).filter { it.isNotBlank() }.joinToString(" · ")
            val speed = listOfNotNull(str(ev, "tps").takeIf { it.isNotBlank() }?.let { "$it tok/dtk" },
                                      str(ev, "seconds").takeIf { it.isNotBlank() }?.let { "${it} dtk" },
                                      contextUsageText(str(ev, "context_tokens").toDoubleOrNull()?.toInt(),
                                                       str(ev, "cache_tokens").toDoubleOrNull()?.toInt())).joinToString(" · ")
            if (who.isNotBlank()) Text("$who${if (speed.isNotBlank()) "  ($speed)" else ""}",
                                       style = MaterialTheme.typography.labelSmall, color = Color.Gray)
            Text("💭 ${str(ev, "text")}", style = MaterialTheme.typography.bodySmall)
        }
        "tool_call" -> Text("🔧 ${str(ev, "tool")} ${ev.data["args"] ?: ""}", style = Mono, maxLines = 4,
                            overflow = TextOverflow.Ellipsis)
        "observation" -> {
            var open by remember(ev.id) { mutableStateOf(false) }
            val ok = (ev.data["ok"] as? JsonPrimitive)?.contentOrNull != "false"
            Column(Modifier.fillMaxWidth().clickable { open = !open }) {
                Text((if (ok) "↳ " else "⚠ ") + str(ev, "tool") + if (open) "" else "  (ketuk untuk detail)",
                     color = if (ok) Color.Unspecified else ErrRed, style = MaterialTheme.typography.labelSmall)
                if (open) SelectionContainer { Text(str(ev, "text"), style = Mono) }
            }
        }
        "status" -> Text("[$time] ${statusLabel(str(ev, "status")).first}: ${str(ev, "message")}",
                         style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        "error" -> Text("⚠ ${str(ev, "message")}", color = ErrRed, style = MaterialTheme.typography.bodySmall)
        "approval" -> Text("⏸ Menunggu persetujuan", color = Color(0xFF1E88E5), style = MaterialTheme.typography.bodySmall)
        "plan" -> Text("🗺 Rencana diperbarui", style = MaterialTheme.typography.labelSmall)
        "thinking" -> Text("🧠 ${roleName(str(ev, "role")).ifBlank { "Model" }}" +
                               str(ev, "model").takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty() +
                               " berpikir — langkah ${str(ev, "step")}…",
                           style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        "escalation" -> Text("⬆️ Eskalasi ke ${roleName(str(ev, "to_role"))} (${str(ev, "to_model")}): ${str(ev, "reason")}",
                             style = MaterialTheme.typography.bodySmall, color = Color(0xFFF4511E))
        "model_switch" -> Text("🔁 Kuota ${str(ev, "from_model")} habis — dilanjutkan oleh ${str(ev, "to_model")}",
                               style = MaterialTheme.typography.bodySmall, color = Color(0xFFF4511E))
        "escalation_end" -> Text("↩️ Kembali ke peran normal setelah eskalasi", style = MaterialTheme.typography.labelSmall,
                                 color = Color.Gray)
        "review" -> Text(if (str(ev, "approved") == "true") "🔍 Peninjau (${str(ev, "model")}) menyetujui hasil ✓"
                         else "🔍 Peninjau (${str(ev, "model")}) meminta pemeriksaan/perbaikan lagi",
                         style = MaterialTheme.typography.bodySmall,
                         color = if (str(ev, "approved") == "true") OkGreen else Color(0xFF5E35B1))
        "diff_review" -> Text("🧐 Agen membaca ulang semua perubahannya (diff, putaran ${str(ev, "round")}) sebelum selesai",
                              style = MaterialTheme.typography.bodySmall, color = Color(0xFF5E35B1))
        "context_compact" -> Text("✂️ Konteks dipangkas: ${str(ev, "dropped")} pesan lama dibuang, ${str(ev, "shrunk")} " +
                                  "dipersingkat (±${tokenText(str(ev, "tokens_freed").toDoubleOrNull()?.toInt() ?: 0)} token)",
                                  style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        "context_trim" -> Text("✂️ Konteks melebihi kapasitas ${str(ev, "model")} — dipangkas lalu dikirim ulang",
                               style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        "report" -> Text("📄 Laporan dibuat", style = MaterialTheme.typography.labelSmall)
        else -> Text("${ev.kind}: ${ev.data}", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ReportView(t: AgentTask) {
    val r = t.report
    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (r == null) { Text("Laporan tersedia setelah task selesai."); return@Column }
        r.incomplete?.let { Text("Belum tuntas: $it", color = ErrRed) }
        Text("Fakta terverifikasi server", style = MaterialTheme.typography.titleSmall)
        Text("File diubah: ${r.verified.files_changed.joinToString(", ").ifBlank { "-" }}\n" +
             "Menunggu persetujuan: ${r.verified.files_pending.joinToString(", ").ifBlank { "-" }}\n" +
             "Tes lulus: ${r.verified.tests_passed} · tes gagal: ${r.verified.tests_failed} · langkah: ${r.verified.steps_used}",
             style = MaterialTheme.typography.bodySmall)
        r.verified.runs.forEach { run ->
            val ok = run.status == "COMPLETED" && run.exit_code == 0
            Text("${if (ok) "✓" else "✗"} ${run.kind} ${run.target}: ${run.status} (exit ${run.exit_code ?: "-"})",
                 color = if (ok) OkGreen else ErrRed, style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
        Text("Ringkasan dari AI (belum tentu akurat)", style = MaterialTheme.typography.titleSmall)
        SelectionContainer { Text(r.ai_generated.summary ?: "-", style = MaterialTheme.typography.bodyMedium) }
        r.ai_generated.limitations?.takeIf { it.isNotBlank() }?.let { Text("Keterbatasan: $it", style = MaterialTheme.typography.bodySmall) }
        r.ai_generated.remaining?.takeIf { it.isNotBlank() }?.let { Text("Sisa pekerjaan: $it", style = MaterialTheme.typography.bodySmall) }
    }
}
