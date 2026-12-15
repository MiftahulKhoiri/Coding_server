package id.codingserver.android.ui.agent

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import id.codingserver.android.data.api.apiCall
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import id.codingserver.android.data.api.AgentEvent
import id.codingserver.android.data.api.AgentTask
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.JobEvent
import id.codingserver.android.data.api.JobStream
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// Palet gelap ala IDE (tetap gelap walau tema aplikasi terang: layar ini meniru editor & terminal).
private val Bg = Color(0xFF0F1117)
private val Panel = Color(0xFF161A22)
private val Gutter = Color(0xFF4B5263)
private val Fg = Color(0xFFD4D4D4)
private val Dim = Color(0xFF8B93A7)
private val Accent = Color(0xFF7AA2F7)
private val TermGreen = Color(0xFF9ECE6A)
private val TermErr = Color(0xFFF7768E)
private const val HOLD_MS = 6000L
private val AddBg = Color(0x3329B66A)
private val DelBg = Color(0x33F7768E)
private val MatchBg = Color(0x44E0AF68)
private val CodeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 17.sp, color = Fg)

/**
 * Layar penuh "Live": menampilkan langsung apa yang sedang dikerjakan agen —
 * editor kode saat menulis file, terminal saat menjalankan/menguji, isi pikiran saat merencanakan.
 * Berpindah otomatis mengikuti aktivitas agen.
 */
@Composable
fun AgentLiveScreen(c: ApiClient, task: AgentTask, events: List<AgentEvent>, statusText: String, onClose: () -> Unit) {
    val sheets = remember(task.description, events.size) { readingSheets(task.description, events) }
    val mode = liveMode(task.activity, statusText, task.current_op, sheets)
    val src = ContextSource(task.context_rev ?: task.live?.context_rev) { c.api.agentContext(task.id) }
    LiveScreen(c, task, mode, onClose, src) { LiveBottomBar(task, events) }
}

/**
 * Layar penuh Live bersama (AI Agent, AI Chat, AI Lab). [task] dipakai untuk judul, status, waktu & kemajuan;
 * [mode] menentukan adegan (editor, terminal, otak, kertas, RAM, …).
 */
@Composable
fun LiveScreen(c: ApiClient, task: AgentTask, rawMode: LiveMode, onClose: () -> Unit, context: ContextSource? = null,
               bottom: @Composable () -> Unit) {
    // Konteks ASLI yang dikirim ke model (diambil hanya saat revisinya berubah); tahap Membaca memakai isinya.
    val cs = rememberModelContext(context)
    val mode = if (rawMode is LiveMode.Reading) readingWithContext(rawMode, cs.ctx) else rawMode
    var viewer by remember { mutableStateOf<Int?>(null) }
    Dialog(onDismissRequest = onClose,
           properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Editor/terminal tetap tampil minimal beberapa detik: langkah tool sering selesai dalam sekejap dan
        // langsung tertimpa layar "memuat model", sehingga kode yang ditulis tidak sempat terlihat.
        var shown by remember { mutableStateOf(mode) }
        var shownAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(mode) {
            if (mode.key == shown.key) { shown = mode; return@LaunchedEffect }
            val sticky = shown is LiveMode.Editor || shown is LiveMode.Terminal
            val sticksNew = mode is LiveMode.Editor || mode is LiveMode.Terminal
            if (sticky && !sticksNew) {
                val wait = HOLD_MS - (System.currentTimeMillis() - shownAt)
                if (wait > 0) delay(wait)
            }
            shown = mode
            shownAt = System.currentTimeMillis()
        }
        val fc = liveFrameColors()
        // Bingkai (latar luar, header, bar bawah) ikut tema aplikasi; adegan tampil di "panggung" gelap.
        Column(Modifier.fillMaxSize().background(fc.background).statusBarsPadding().navigationBarsPadding()) {
            val canView = context?.rev != null || shown is LiveMode.Reading
            LiveTopBar(task, shown, onClose, fc, onContext = if (canView) ({ viewer = 0 }) else null)
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp)).background(fc.stage)) {
                AnimatedContent(
                    targetState = shown, contentKey = { it.key }, label = "liveMode",
                    transitionSpec = {
                        (slideInHorizontally(tween(320)) { it / 5 } + fadeIn(tween(320))) togetherWith
                            (slideOutHorizontally(tween(220)) { -it / 5 } + fadeOut(tween(220)))
                    },
                ) { m ->
                    when (m) {
                        is LiveMode.Editor -> LiveEditor(c, task.project_id, m)
                        is LiveMode.Terminal -> LiveTerminal(c, m)
                        is LiveMode.Thinking -> LiveBrain(task, m)
                        is LiveMode.StepNote -> LiveStepNote(task, m)
                        is LiveMode.Answer -> LiveAnswer(task, m)
                        is LiveMode.Waiting -> LiveWaiting(task, m)
                        is LiveMode.Reading -> LiveReading(task, m) { i -> viewer = i }
                        is LiveMode.Planning -> LivePlanning(task, m)
                        is LiveMode.Loading -> LiveLoading(task, m)
                    }
                }
            }
            bottom()
        }
        viewer?.let { start ->
            val ctx = cs.ctx
            val r = shown as? LiveMode.Reading
            when {
                ctx != null -> ContextViewer(contextSheets(ctx), contextMetaLine(ctx.meta), false, start) { viewer = null }
                r != null -> ContextViewer(r.sheets, r.meta, r.reconstructed, start) { viewer = null }
                else -> ContextViewer(emptyList(), if (cs.failed) "Gagal mengambil konteks dari server" else "Memuat…",
                                      false) { viewer = null }
            }
        }
    }
}

/**
 * Live AI Chat: jawaban yang sedang ditulis — berpikir, menulis teks, atau menulis/mengedit file.
 * [conversationId] & [turn] (jumlah jawaban AI) menggantikan id task & nomor langkah untuk rotasi gaya animasi berpikir.
 */
@Composable
fun ChatLiveScreen(c: ApiClient, projectId: String?, title: String, content: String, reasoning: String, model: String,
                   streaming: Boolean, loadingModel: String? = null, conversationId: Int? = null, turn: Int = 0,
                   phase: String = "", contextRev: Int? = null, onClose: () -> Unit) {
    val task = AgentTask(id = "chat:${conversationId ?: "baru"}", project_id = projectId.orEmpty(), title = title,
                         status = if (streaming) "EXECUTING" else "COMPLETED", steps_used = turn)
    val mode = if (streaming && content.isBlank() && reasoning.isBlank() && loadingModel != null)
        LiveMode.Loading(loadingModel, loadingModel) else chatLiveMode(content, reasoning, model, streaming, phase)
    val src = conversationId?.let { id -> ContextSource(contextRev) { c.api.aiChatContext(id) } }
    LiveScreen(c, task, mode, onClose, src) {
        val fc = liveFrameColors()
        Row(Modifier.fillMaxWidth().background(fc.bar).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Chat, null, tint = fc.accent, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("AI Chat" + if (model.isNotBlank()) " · $model" else "", color = fc.onBar, fontSize = 12.sp, maxLines = 1,
                 overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(if (streaming) "±${(content.length + reasoning.length) / 4} token" else "selesai", color = fc.dim, fontSize = 11.sp)
        }
    }
}

/** Live AI Lab (Uji Model): model yang sedang mengerjakan kasus uji. Data diperbarui tiap detik. */
@Composable
fun BenchLiveScreen(c: ApiClient, runId: String, onClose: () -> Unit) {
    var run by remember(runId) { mutableStateOf<id.codingserver.android.data.api.BenchRun?>(null) }
    LaunchedEffect(runId) {
        while (true) {
            apiCall { c.api.benchRun(runId) }.onSuccess { run = it }
            if (run?.status !in setOf(null, "PENDING", "RUNNING")) break
            delay(1000)
        }
    }
    val r = run
    val task = AgentTask(
        id = runId, title = "Uji ${r?.model.orEmpty()}" + (r?.live?.case?.let { " · $it" } ?: ""),
        status = if (r == null || r.status in setOf("PENDING", "RUNNING")) "EXECUTING" else "COMPLETED",
        progress = if (r != null && r.total_cases > 0) r.done_cases.toDouble() / r.total_cases else 0.0,
        current_op = r?.current.orEmpty(), steps_used = r?.done_cases ?: 0, max_steps = r?.total_cases ?: 0, live = r?.live,
    )
    val src = ContextSource(r?.live?.context_rev ?: r?.context_rev) { c.api.benchContext(runId) }
    LiveScreen(c, task, benchLiveMode(r?.live, r?.status ?: "PENDING"), onClose, src) {
        LiveBottomBar(task, emptyList(), unit = "kasus")
    }
}

@Composable
private fun Blink(content: @Composable (Float) -> Unit) {
    val tr = rememberInfiniteTransition(label = "blink")
    val a by tr.animateFloat(0.25f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "a")
    content(a)
}

@Composable
private fun LiveTopBar(task: AgentTask, mode: LiveMode, onClose: () -> Unit, fc: LiveFrameColors,
                       onContext: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().background(fc.bar).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val running = task.status !in setOf("COMPLETED", "FAILED", "CANCELLED", "PAUSED")
        Blink { a ->
            Box(Modifier.size(10.dp).alpha(if (running) a else 0.4f).clip(CircleShape)
                .background(if (running) fc.live else fc.dim))
        }
        Spacer(Modifier.width(6.dp))
        Text(if (running) "LIVE" else "OFF", color = if (running) fc.live else fc.dim, fontWeight = FontWeight.Bold,
             fontSize = 13.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.width(10.dp))
        val (icon, label) = LiveIcons.mode(mode)
        Row(Modifier.clip(RoundedCornerShape(50)).background(fc.chip).padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = fc.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = fc.onBar, fontSize = 13.sp)
        }
        Spacer(Modifier.width(8.dp))
        Text(task.title, color = fc.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
             modifier = Modifier.weight(1f))
        if (onContext != null) IconButton(onClick = onContext) { Icon(LiveIcons.Read, "Lihat konteks", tint = fc.onBar) }
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Tutup", tint = fc.onBar) }
    }
    val prog by animateFloatAsState(task.progress.toFloat().coerceIn(0f, 1f), tween(800), label = "prog")
    LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth().height(2.dp), color = fc.accent,
                            trackColor = fc.chip)
}

@Composable
private fun LiveBottomBar(task: AgentTask, events: List<AgentEvent>, unit: String = "langkah") {
    // Jejak singkat 4 aksi terakhir: memberi rasa "alur kerja" agen.
    val trail = events.asReversed().asSequence().filter { it.kind == "tool_call" }.take(4).toList().asReversed()
        .map { (it.data["tool"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
    val fc = liveFrameColors()
    Column(Modifier.fillMaxWidth().background(fc.bar).padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (trail.isNotEmpty()) {
            val icons = trail.distinct().associate { t -> "tool:$t" to inlineIcon(LiveIcons.tool(t), fc.dim) }
            Text(buildAnnotatedString {
                trail.forEachIndexed { i, t ->
                    if (i > 0) append("  ›  ")
                    appendInlineContent("tool:$t", t)
                    append(" $t")
                }
            }, inlineContent = icons, color = fc.dim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task.current_op.ifBlank { "—" }, color = fc.onBar, fontSize = 12.sp, maxLines = 1,
                 overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("  $unit ${task.steps_used}/${task.max_steps}", color = fc.dim, fontSize = 11.sp)
        }
    }
}

/** Ikon Material sebaris teks (pengganti emoji di dalam kalimat). */
internal fun inlineIcon(icon: ImageVector, tint: Color, size: androidx.compose.ui.unit.TextUnit = 13.sp) =
    InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.TextCenter)) {
        Icon(icon, null, tint = tint, modifier = Modifier.fillMaxSize())
    }

/** Model/peran yang sedang bekerja (ikon robot + nama). */
@Composable
internal fun WhoLabel(who: String, color: Color, fontSize: androidx.compose.ui.unit.TextUnit = 12.sp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(LiveIcons.Agent, null, tint = color, modifier = Modifier.size(with(androidx.compose.ui.platform.LocalDensity.current) { fontSize.toDp() } + 2.dp))
        Spacer(Modifier.width(4.dp))
        Text(who, color = color, fontSize = fontSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Teks status adegan; simbol di awal (✍ 🔍 💾 ⚠ ⏸ ✓ 📖 🧪) ditampilkan sebagai ikon Material. */
@Composable
internal fun StatusLabel(status: String, color: Color, fontSize: androidx.compose.ui.unit.TextUnit,
                         modifier: Modifier = Modifier, fontWeight: FontWeight? = null) {
    val (icon, text) = LiveIcons.splitStatus(status)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, tint = color, modifier = Modifier.size(with(androidx.compose.ui.platform.LocalDensity.current) { fontSize.toDp() } + 2.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------ editor

@Composable
private fun LiveEditor(c: ApiClient, projectId: String, m: LiveMode.Editor) {
    val lang = languageOf(m.path)
    // edit_file: muat isi file asli agar editan tampil di tempatnya (bagian lama merah, kode baru hijau).
    var fetched by remember(m.path) { mutableStateOf<String?>(null) }
    if (m.search != null && m.base == null) LaunchedEffect(m.path, projectId) {
        if (projectId.isNotBlank()) apiCall { c.api.read(projectId, m.path) }.onSuccess { fetched = it.content }
    }
    val base = m.base ?: fetched
    // Efek mesin ketik: teks yang tampil mengejar teks dari server huruf demi huruf (server mengirim
    // potongan ±1x/detik; tanpa ini kode muncul melompat). Edit yang sudah selesai ikut "diketik ulang".
    val target = if (m.search != null) m.replace.orEmpty() else m.code
    val typing = !m.readOnly
    var typed by remember(m.path, m.search) { mutableIntStateOf(if (typing) 0 else Int.MAX_VALUE) }
    var prev by remember(m.path, m.search) { mutableStateOf("") }
    LaunchedEffect(target, m.path, m.search) {
        if (!typing) return@LaunchedEffect
        if (!target.startsWith(prev.take(typed.coerceAtMost(prev.length)))) typed = target.commonPrefixWith(prev).length
        prev = target
        val remaining = target.length - typed.coerceAtMost(target.length)
        if (remaining <= 0) return@LaunchedEffect
        val frames = (if (m.writing) 1000 else 3200) / 28
        val step = maxOf(1, remaining / frames)
        while (typed < target.length) { typed = minOf(target.length, typed + step); delay(28) }
    }
    val shownLen = typed.coerceAtMost(target.length)
    val stillTyping = typing && shownLen < target.length
    val (lines, focus) = remember(m.code, m.search, m.replace, base, shownLen) {
        if (m.search != null) editLines(base, m.search, m.replace?.take(shownLen))
        else editLines(if (typing) m.code.take(shownLen) else m.code, null, m.replace)
    }
    Column(Modifier.fillMaxSize()) {
        // "Tab" file seperti di editor
        Row(Modifier.fillMaxWidth().background(Panel), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.background(Bg).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.path.substringAfterLast('/'), color = Fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (m.writing || stillTyping) {
                    Spacer(Modifier.width(6.dp))
                    Blink { a -> Box(Modifier.size(7.dp).alpha(a).clip(CircleShape).background(Accent)) }
                }
            }
            Text(m.path.substringBeforeLast('/', "").let { if (it.isBlank()) "" else "$it/" }, color = Dim,
                 fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                 modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            val statusColor = when (m.ok) { true -> TermGreen; false -> TermErr; else -> Accent }
            StatusLabel(m.status, statusColor, 11.sp, Modifier.padding(end = 10.dp))
        }
        Box(Modifier.weight(1f)) {
            val state = rememberLazyListState()
            val follow = rememberFollow(state, focus + 1, lines.size * 31 + (lines.getOrNull(focus)?.text?.length ?: 0), lead = 10)
            if (lines.isEmpty()) {
                Text(if (m.writing) "Menunggu baris pertama…" else "(file kosong)", color = Dim, style = CodeStyle,
                     modifier = Modifier.padding(16.dp))
            }
            LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(vertical = 4.dp)) {
                itemsIndexed(lines) { i, ln ->
                    val bg = when (ln.kind) { EdKind.ADD -> AddBg; EdKind.DEL -> DelBg; EdKind.MATCH -> MatchBg; else -> Color.Transparent }
                    val sign = when (ln.kind) { EdKind.ADD -> "+"; EdKind.DEL -> "−"; else -> " " }
                    Row(Modifier.fillMaxWidth().background(bg)) {
                        Text((ln.num?.toString() ?: "") + sign, style = CodeStyle.copy(color = when (ln.kind) {
                            EdKind.ADD -> TermGreen; EdKind.DEL -> TermErr; else -> Gutter }), maxLines = 1,
                             modifier = Modifier.widthIn(min = 46.dp).padding(end = 8.dp, start = 6.dp))
                        val hl = remember(ln.text, lang) { highlight(ln.text, lang) }
                        val txtStyle = if (ln.kind == EdKind.DEL)
                            CodeStyle.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough, color = Dim)
                            else CodeStyle
                        if (i == focus && (m.writing || stillTyping)) Blink { a ->
                            Text(buildAnnotatedString {
                                append(hl)
                                pushStyle(SpanStyle(color = Accent.copy(alpha = a))); append("▌"); pop()
                            }, style = txtStyle)
                        } else Text(if (ln.kind == EdKind.DEL) AnnotatedString(ln.text) else hl, style = txtStyle)
                    }
                }
            }
            FollowButton(follow, focus + 1, state)
        }
    }
}

/** Ikuti baris terbaru selama ditulis; berhenti bila pengguna menggulir ke atas, lanjut saat kembali ke bawah. */
@Composable
private fun rememberFollow(state: LazyListState, count: Int, version: Int, lead: Int = 0): androidx.compose.runtime.MutableState<Boolean> {
    val follow = remember { mutableStateOf(true) }
    val auto = remember { booleanArrayOf(false) } // gulir otomatis sedang berjalan: jangan dianggap gulir pengguna
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress to state.canScrollForward }.collect { (scrolling, canFwd) ->
            if (auto[0]) return@collect
            if (scrolling && canFwd) follow.value = false
            if (!canFwd && lead == 0) follow.value = true
        }
    }
    LaunchedEffect(count, version, follow.value) {
        if (follow.value && count > 0) {
            auto[0] = true
            try { state.scrollToItem((count - 1 - lead).coerceAtLeast(0)) } finally { auto[0] = false }
        }
    }
    return follow
}

@Composable
private fun FollowButton(follow: androidx.compose.runtime.MutableState<Boolean>, count: Int, state: LazyListState) {
    if (follow.value || count == 0) return
    val fc = liveFrameColors()
    Box(Modifier.fillMaxSize().padding(14.dp), contentAlignment = Alignment.BottomEnd) {
        SmallFloatingActionButton(onClick = { follow.value = true }, containerColor = fc.accent) {
            Icon(Icons.Default.KeyboardDoubleArrowDown, "Ikuti baris terbaru", tint = fc.onAccent)
        }
    }
}

// ------------------------------------------------------------------ terminal

@Composable
private fun LiveTerminal(c: ApiClient, m: LiveMode.Terminal) {
    var streamed by remember(m.processId) { mutableStateOf("") }
    var version by remember(m.processId) { mutableIntStateOf(0) }
    var exit by remember(m.processId) { mutableStateOf<String?>(null) }
    LaunchedEffect(m.processId) {
        val pid = m.processId ?: return@LaunchedEffect
        val sb = StringBuilder()
        runCatching {
            c.ensureFreshToken()
            JobStream(c).events(pid).collect { ev ->
                when (ev) {
                    is JobEvent.Output -> {
                        val txt = stripAnsi(ev.text)
                        sb.append(if (ev.stream == "stderr") txt.lines().joinToString("\n") { if (it.isEmpty()) it else "\u0001$it" } else txt)
                        if (sb.length > 80_000) sb.delete(0, sb.length - 60_000)
                        streamed = sb.toString(); version++
                    }
                    is JobEvent.Phase -> { sb.append("\u0002▸ ${ev.phase}\n"); streamed = sb.toString(); version++ }
                    is JobEvent.End -> exit = "${ev.job.status} · exit ${ev.job.exit_code ?: "-"}"
                    else -> {}
                }
            }
        }
    }
    // Tool tanpa proses (ls/grep/git…) atau stream gagal: pakai output hasil tool.
    val text = streamed.ifEmpty { if (m.running) "" else m.output }
    val lines = remember(text) { if (text.isEmpty()) emptyList() else text.trimEnd('\n').split('\n') }
    Column(Modifier.fillMaxSize().background(Color(0xFF0A0C10))) {
        Row(Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(Color(0xFFFF5F56), Color(0xFFFFBD2E), Color(0xFF27C93F)).forEach {
                Box(Modifier.padding(end = 5.dp).size(9.dp).clip(CircleShape).background(it))
            }
            Text("  sandbox — agent", color = Dim, fontSize = 12.sp, modifier = Modifier.weight(1f))
            val st = exit ?: when (m.ok) { null -> if (m.running) "berjalan…" else ""; true -> "selesai ✓"; false -> "gagal ✗" }
            val e = exit
            val col = when {
                e != null -> if (e.contains("exit 0") && e.startsWith("COMPLETED")) TermGreen else TermErr
                m.ok == true -> TermGreen
                m.ok == false -> TermErr
                else -> Accent
            }
            Text(st, color = col, fontSize = 11.sp)
        }
        Box(Modifier.weight(1f)) {
            val state = rememberLazyListState()
            val follow = rememberFollow(state, lines.size + 2, version + text.length)
            LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
                item {
                    Text(buildAnnotatedString {
                        pushStyle(SpanStyle(color = TermGreen, fontWeight = FontWeight.Bold)); append("agent@pi"); pop()
                        pushStyle(SpanStyle(color = Dim)); append(":~/proyek$ "); pop()
                        append(m.command)
                    }, style = CodeStyle)
                }
                itemsIndexed(lines) { _, l ->
                    when {
                        l.startsWith("\u0001") -> Text(l.drop(1), style = CodeStyle.copy(color = TermErr))
                        l.startsWith("\u0002") -> Text(l.drop(1), style = CodeStyle.copy(color = Accent))
                        else -> Text(l, style = CodeStyle)
                    }
                }
                item {
                    if (m.running) Blink { a -> Text("▌", style = CodeStyle.copy(color = TermGreen.copy(alpha = a))) }
                    else if (lines.isEmpty()) Text("(tanpa output)", style = CodeStyle.copy(color = Dim))
                }
            }
            FollowButton(follow, lines.size + 2, state)
        }
    }
}

// ------------------------------------------------------------------ berpikir / menunggu

@Composable
private fun LiveThinking(task: AgentTask, m: LiveMode.Thinking) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AgentAnimation(AgentPhase.THINKING, 56.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.note, color = Fg, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                if (m.who.isNotBlank()) WhoLabel(m.who, Dim)
                task.live?.let { l ->
                    val bits = listOfNotNull("${l.elapsed.toInt()} dtk", l.tps?.let { "$it tok/dtk" },
                                             (l.tokens + l.reasoning_tokens).takeIf { it > 0 }?.let { "$it token" })
                    Text(bits.joinToString(" · "), color = Dim, fontSize = 11.sp)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).padding(10.dp)) {
            val lines = remember(m.text) { m.text.trimEnd().split('\n').takeLast(400) }
            val state = rememberLazyListState()
            val follow = rememberFollow(state, lines.size, m.text.length)
            LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(lines) { i, l ->
                    if (i == lines.lastIndex) Blink { a ->
                        Text(buildAnnotatedString {
                            append(l); pushStyle(SpanStyle(color = Accent.copy(alpha = a))); append("▌"); pop()
                        }, style = CodeStyle.copy(color = Color(0xFFB8C0D6), fontStyle = FontStyle.Italic))
                    } else Text(l, style = CodeStyle.copy(color = Color(0xFFB8C0D6), fontStyle = FontStyle.Italic))
                }
            }
            FollowButton(follow, lines.size, state)
        }
    }
}

@Composable
private fun LiveWaiting(task: AgentTask, m: LiveMode.Waiting) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
           horizontalAlignment = Alignment.CenterHorizontally) {
        AgentAnimation(agentPhase(task.status), 96.dp)
        Spacer(Modifier.height(16.dp))
        StatusLabel(m.title, Fg, 18.sp, fontWeight = FontWeight.SemiBold)
        if (m.detail.isNotBlank()) Text(m.detail, color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        Text("Layar ini otomatis berpindah ke editor saat agen menulis kode, dan ke terminal saat menjalankan/menguji.",
             color = Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 18.dp))
    }
}

// ------------------------------------------------------------------ pewarnaan sintaks sederhana

private val KW = mapOf(
    "python" to "def class return if elif else for while in not and or import from as with try except finally raise pass break continue lambda yield None True False self async await global",
    "kotlin" to "fun val var class object interface return if else when for while in is as import package private public internal override data sealed enum null true false suspend try catch finally throw this",
    "java" to "class public private protected static final void return if else for while new import package try catch finally throw throws this null true false int long double boolean String",
    "javascript" to "function const let var return if else for while new import export from class this null undefined true false async await try catch throw of in typeof",
    "typescript" to "function const let var return if else for while new import export from class this null undefined true false async await try catch throw interface type implements of in",
    "c" to "int char void return if else for while struct typedef static const unsigned long short double float include define sizeof switch case break NULL",
    "cpp" to "int char void return if else for while struct class public private protected static const auto namespace using std template typename new delete include define nullptr true false switch case break",
    "go" to "func package import return if else for range var const type struct interface map chan go defer nil true false switch case break",
    "rust" to "fn let mut pub struct enum impl trait use mod return if else for while loop match in self Self true false None Some Ok Err",
    "shell" to "if then else fi for do done while case esac function return echo export local in",
    "php" to "function return if else foreach for while echo class public private new use namespace null true false",
    "ruby" to "def end class module return if elsif else unless while do yield nil true false require self",
    "lua" to "function local return if then else elseif end for while do in nil true false and or not",
    "dart" to "void class return if else for while var final const import new this null true false async await",
    "zig" to "fn pub const var return if else for while struct try comptime defer null true false",
    "perl" to "sub my our use return if elsif else foreach for while print",
    "sql" to "select from where insert into update delete create table values and or not null join on group by order",
).mapValues { it.value.split(' ').toHashSet() }

private val KwColor = Color(0xFFBB9AF7)
private val StrColor = Color(0xFF9ECE6A)
private val NumColor = Color(0xFFFF9E64)
private val ComColor = Color(0xFF565F89)
private val FnColor = Color(0xFF7AA2F7)
private val TOKEN = Regex("\"(?:[^\"\\\\]|\\\\.)*\"?|'(?:[^'\\\\]|\\\\.)*'?|\\b\\d+(?:\\.\\d+)?\\b|[A-Za-z_][A-Za-z0-9_]*")

fun highlight(line: String, lang: String): AnnotatedString {
    if (lang == "text" || lang == "markdown") return AnnotatedString(line)
    val kws = KW[lang].orEmpty()
    val comment = when (lang) {
        "python", "shell", "ruby", "perl" -> "#"
        "lua", "sql" -> "--"
        "html", "css", "json" -> null
        "php" -> "//"
        else -> "//"
    }
    // Komentar sederhana: mulai penanda komentar di luar string.
    var cut = -1
    if (comment != null) {
        var inS: Char? = null
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inS != null) { if (ch == '\\') i++ else if (ch == inS) inS = null }
            else if (ch == '"' || ch == '\'') inS = ch
            else if (line.startsWith(comment, i)) { cut = i; break }
            i++
        }
    }
    val code = if (cut >= 0) line.substring(0, cut) else line
    return buildAnnotatedString {
        var pos = 0
        for (m in TOKEN.findAll(code)) {
            append(code.substring(pos, m.range.first))
            val t = m.value
            val color = when {
                t.startsWith("\"") || t.startsWith("'") -> StrColor
                t[0].isDigit() -> NumColor
                t in kws || t.lowercase() in kws && lang == "sql" -> KwColor
                code.getOrNull(m.range.last + 1) == '(' -> FnColor
                else -> null
            }
            if (color != null) { pushStyle(SpanStyle(color = color)); append(t); pop() } else append(t)
            pos = m.range.last + 1
        }
        append(code.substring(pos))
        if (cut >= 0) { pushStyle(SpanStyle(color = ComColor, fontStyle = FontStyle.Italic)); append(line.substring(cut)); pop() }
    }
}
