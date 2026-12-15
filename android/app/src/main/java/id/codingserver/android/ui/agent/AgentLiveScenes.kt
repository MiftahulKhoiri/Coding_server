package id.codingserver.android.ui.agent

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.codingserver.android.data.api.AgentTask
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

private val SceneFg = Color(0xFFD4D4D4)
private val SceneDim = Color(0xFF8B93A7)
private val Paper = Color(0xFFF7F3E8)
private val PaperShade = Color(0xFFE9E2CF)
private val Ink = Color(0xFF1F3A93)
private val InkDone = Color(0xFF2E7D32)
private val RuleBlue = Color(0xFFB7CCE8)
private val MarginRed = Color(0xFFE57373)
private val Highlight = Color(0x66FFE066)

/** Detik berjalan (dimulai dari nilai server, lalu dihitung lokal tiap detik agar angka selalu bergerak). */
@Composable
private fun rememberElapsed(task: AgentTask, key: String): Int {
    val base = remember(key) { task.live?.elapsed?.toInt() ?: 0 }
    var extra by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key) { while (true) { delay(1000); extra++ } }
    return base + extra
}

@Composable
private fun SceneHeader(icon: ImageVector?, title: String, who: String, sub: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, tint = SceneFg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(title, color = SceneFg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        if (who.isNotBlank()) WhoLabel(who, SceneDim)
        if (sub.isNotBlank()) Text(sub, color = SceneDim, fontSize = 11.sp)
    }
}

private val PenInk = Color(0xFF5D4037)

/** Tulisan tangan di kertas; [pen] = ikon pena di ujung (dulu emoji ✍️) selama masih ditulis. */
@Composable
private fun PenText(text: String, pen: Boolean, color: Color, fontSize: androidx.compose.ui.unit.TextUnit,
                    lineHeight: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier,
                    fontWeight: FontWeight? = null, penFirst: Boolean = false) {
    if (!pen) {
        Text(text, color = color, fontSize = fontSize, fontFamily = LiveFont, fontWeight = fontWeight, lineHeight = lineHeight,
             modifier = modifier)
        return
    }
    androidx.compose.material3.Text(
        buildAnnotatedString {
            if (penFirst) { appendInlineContent("pen", "✍"); append(" $text") }
            else { append("$text "); appendInlineContent("pen", "✍") }
        },
        modifier, color = color, fontSize = fontSize, fontFamily = LiveFont, fontWeight = fontWeight, lineHeight = lineHeight,
        inlineContent = mapOf("pen" to inlineIcon(Icons.Default.Edit, PenInk, 1.em)),
    )
}

// =====================================================================================
// 1. Membaca konteks: tumpukan lembar catatan, sorotan menyapu baris demi baris, lalu lembar dibalik.
// =====================================================================================

@Composable
fun LiveReading(task: AgentTask, m: LiveMode.Reading, onOpen: (Int) -> Unit = {}) {
    val secs = rememberElapsed(task, "read")
    val sheets = m.sheets.ifEmpty { listOf(LiveSheet("Tugas", task.description)) }
    val pageMs = 3200

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val density = LocalDensity.current
            val lineH = 16.sp
            // Berapa baris muat di satu lembar → isi tiap lembar dipotong per halaman dan dibaca halaman demi halaman
            // (animasi). Isi UTUH tiap lembar dibuka lewat "Lihat konteks utuh" / ketuk lembar.
            val perPage = with(density) { ((maxHeight * 0.92f - 150.dp).toPx() / lineH.toPx()).toInt() }.coerceIn(6, 60)
            val pages = remember(sheets, perPage) {
                sheets.flatMapIndexed { si, sh ->
                    val lines = sh.text.trimEnd().split('\n').asSequence().take(perPage * 4).map { it.take(160) }.toList()
                    lines.chunked(perPage).take(4).mapIndexed { i, ch -> Triple(si, i, ch) }
                        .ifEmpty { listOf(Triple(si, 0, listOf(if (sh.dropped) "(tidak dikirim ke model)" else ""))) }
                }
            }
            var page by remember(pages) { mutableIntStateOf(0) }
            LaunchedEffect(pages) { while (true) { delay(pageMs.toLong()); page++ } }
            val cur = pages[page % pages.size]
            val curSheet = sheets[cur.first]
            Column(Modifier.fillMaxSize()) {
                SceneHeader(LiveIcons.Read, "Membaca konteks…", m.who,
                            "$secs dtk · ${cur.first + 1}/${sheets.size} ${curSheet.title}" +
                                (if (cur.second > 0) " (hal. ${cur.second + 1})" else ""))
                val metaText = if (m.reconstructed) "Rekonstruksi dari log (konteks asli tidak tersedia)" else m.meta
                if (metaText.isNotBlank()) Text(metaText, color = if (m.reconstructed) Color(0xFFE0AF68) else SceneDim,
                    fontSize = 11.sp, modifier = Modifier.padding(horizontal = 18.dp))
                // Kemajuan nyata dari llama-server: menunggu lama tidak lagi terlihat seperti hang.
                val live = task.live?.takeIf { it.phase == "prompt" }?.prompt_progress
                promptProgressText(live)?.let { label ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp)) {
                        Text(label, color = SceneFg, fontSize = 12.sp)
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { (live?.percent ?: 0).coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(4.dp),
                            color = Color(0xFF7AA2F7), trackColor = Color(0xFF2A3350))
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)
                        .clickable { onOpen(cur.first) }, contentAlignment = Alignment.Center) {
                    listOf(-3f to 10.dp, 2.5f to 5.dp).forEach { (rot, off) ->
                        Box(Modifier.fillMaxSize(0.96f).offset(x = off, y = off).graphicsLayer { rotationZ = rot }
                            .shadow(4.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp)).background(PaperShade))
                    }
                    AnimatedContent(
                        targetState = page, label = "sheet",
                        transitionSpec = {
                            (slideInHorizontally(tween(450)) { it / 3 } + fadeIn(tween(450))) togetherWith
                                (slideOutHorizontally(tween(420)) { -it } + fadeOut(tween(420)))
                        },
                    ) { p ->
                        val (si, part, lines) = pages[p % pages.size]
                        val sh = sheets[si]
                        val paper = when { sh.dropped -> Color(0xFFFFCDD2); sh.compacted -> Color(0xFFFFE9C7); else -> Paper }
                        Box(Modifier.fillMaxSize(0.96f).shadow(8.dp, RoundedCornerShape(6.dp))
                            .clip(RoundedCornerShape(6.dp)).background(paper)) {
                            ReadingSheet(sh.title + if (part > 0) "  · hal. ${part + 1}" else "", sheetCaption(sh), lines,
                                         pageMs, lineH)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sheets.size) { i ->
                            val sh = sheets[i]
                            val on = i == cur.first
                            val col = if (on) SceneFg else SceneDim
                            Row(Modifier.clip(RoundedCornerShape(50))
                                    .background(if (on) Color(0xFF2A3350) else Color(0xFF1B202B))
                                    .clickable { onOpen(i) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Description, null, tint = if (sh.dropped || sh.compacted) Color(0xFFE0AF68) else col,
                                     modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(3.dp))
                                Text(sh.title, color = col, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp).clip(RoundedCornerShape(50))
                        .background(Color(0xFF2A3350)).clickable { onOpen(cur.first) }.padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(LiveIcons.Read, null, tint = SceneFg, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Lihat konteks utuh", color = SceneFg, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ReadingSheet(title: String, caption: String, lines: List<String>, pageMs: Int,
                         lineH: androidx.compose.ui.unit.TextUnit) {
    val tr = rememberInfiniteTransition(label = "scan")
    val scan by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(pageMs, easing = LinearEasing)), label = "scan")
    val cur = (scan * lines.size).toInt().coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    val lineHdp = with(LocalDensity.current) { lineH.toDp() }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(title, color = Color(0xFF3B3B3B), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
             overflow = TextOverflow.Ellipsis)
        if (caption.isNotBlank()) Text(caption, color = Color(0xFF6D6656), fontSize = 10.sp, maxLines = 1,
                                       overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth()) {
                lines.forEachIndexed { i, l ->
                    val read = i < cur
                    Text(l.ifEmpty { " " }, fontSize = 11.sp, lineHeight = lineH, fontFamily = FontFamily.Monospace, maxLines = 1,
                         overflow = TextOverflow.Ellipsis,
                         color = when { i == cur -> Color(0xFF111111); read -> Color(0xFF4A4A4A); else -> Color(0xFF9A927E) },
                         modifier = Modifier.fillMaxWidth().height(lineHdp)
                            .background(if (i == cur) Highlight else Color.Transparent, RoundedCornerShape(3.dp)))
                }
            }
            // Kaca pembesar mengikuti baris yang sedang dibaca
            Canvas(Modifier.fillMaxSize()) {
                val lh = lineH.toPx()
                val gy = (cur + 0.5f) * lh
                val gx = size.width * (0.55f + 0.35f * ((scan * lines.size) % 1f))
                val rr = 15.dp.toPx()
                drawCircle(Color(0x22FFFFFF), rr, Offset(gx, gy))
                drawCircle(Color(0xFF5D4037), rr, Offset(gx, gy), style = Stroke(3.5f.dp.toPx()))
                drawLine(Color(0xFF5D4037), Offset(gx + rr * 0.7f, gy + rr * 0.7f), Offset(gx + rr * 1.7f, gy + rr * 1.7f),
                         strokeWidth = 5.dp.toPx())
            }
        }
    }
}

// =====================================================================================
// 2. Menulis rencana: selembar kertas bergaris, langkah ditulis tangan satu per satu.
// =====================================================================================

/** Selembar kertas buku tulis: garis biru, margin merah, lubang binder, sedikit miring. */
fun Modifier.notebookPaper(lineHPx: Float): Modifier = this
    .padding(horizontal = 16.dp, vertical = 6.dp)
    .graphicsLayer { rotationZ = -0.8f }.shadow(10.dp, RoundedCornerShape(4.dp))
    .clip(RoundedCornerShape(4.dp)).background(Paper)
    .drawBehind {
        var y = 86.dp.toPx()
        while (y < size.height) { drawLine(RuleBlue, Offset(0f, y), Offset(size.width, y), 1.5f); y += lineHPx }
        drawLine(MarginRed, Offset(44.dp.toPx(), 0f), Offset(44.dp.toPx(), size.height), 2.5f)
        for (k in 0 until 6) drawCircle(Color(0xFF0F1117), 7.dp.toPx(), Offset(18.dp.toPx(), size.height * (k + 0.5f) / 6))
    }

// =====================================================================================
// 2a. Jawaban/penjelasan AI Chat: ditulis di kertas catatan.
// =====================================================================================

/** Satu baris catatan yang sudah dirapikan dari markdown. kind: h = judul, li = butir, p = paragraf, gap = kosong. */
data class NoteLine(val text: String, val kind: String, val indent: Int = 0)

private val MD_INLINE = Regex("\\*\\*|__|`")
private val MD_BULLET = Regex("^(\\s*)([*\\-+•]|\\d+[.)])\\s+(.*)$")

/** Rapikan markdown sederhana untuk ditulis tangan: judul, butir (• / 1.), tebal & kode inline dibuang tandanya. */
fun noteLines(text: String): List<NoteLine> {
    val out = mutableListOf<NoteLine>()
    for (raw in text.replace("\r", "").split('\n')) {
        val line = raw.trimEnd()
        if (line.isBlank()) { if (out.isNotEmpty() && out.last().kind != "gap") out += NoteLine("", "gap"); continue }
        val t = line.trimStart()
        when {
            t.startsWith("#") -> out += NoteLine(MD_INLINE.replace(t.trimStart('#').trim(), ""), "h")
            MD_BULLET.matches(line) -> {
                val m = MD_BULLET.find(line)!!
                val mark = m.groupValues[2].let { if (it.first().isDigit()) it else "•" }
                out += NoteLine("$mark ${MD_INLINE.replace(m.groupValues[3], "")}", "li", (m.groupValues[1].length / 2).coerceAtMost(3))
            }
            else -> out += NoteLine(MD_INLINE.replace(t, ""), "p")
        }
    }
    while (out.isNotEmpty() && out.last().kind == "gap") out.removeAt(out.lastIndex)
    return out
}

@Composable
fun LiveAnswer(task: AgentTask, m: LiveMode.Answer) {
    val secs = rememberElapsed(task, "answer")
    val lineH = 30.sp
    val lineHPx = with(LocalDensity.current) { lineH.toPx() }
    val tr = rememberInfiniteTransition(label = "pen")
    val bob by tr.animateFloat(-3f, 3f, infiniteRepeatable(tween(220), RepeatMode.Reverse), label = "bob")
    val lines = remember(m.text) { noteLines(m.text) }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size, lines.lastOrNull()?.text?.length) {
        if (m.writing && lines.isNotEmpty()) list.animateScrollToItem(lines.size)
    }
    Column(Modifier.fillMaxSize()) {
        SceneHeader(LiveIcons.Note, if (m.writing) "Menulis penjelasan…" else "Penjelasan", m.who,
                    if (m.writing) "$secs dtk" else "selesai ditulis")
        Box(Modifier.weight(1f).fillMaxWidth().notebookPaper(lineHPx)) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(start = 56.dp, end = 14.dp, top = 22.dp)) {
                itemsIndexed(lines) { i, ln ->
                    val last = i == lines.lastIndex
                    val pen = last && m.writing
                    when (ln.kind) {
                        "gap" -> Spacer(Modifier.height(with(LocalDensity.current) { lineH.toDp() }))
                        "h" -> PenText(ln.text, pen, Color(0xFFB23B3B), 19.sp, lineH, fontWeight = FontWeight.Bold,
                                       modifier = Modifier.offset(y = if (last && m.writing) bob.dp / 3 else 0.dp))
                        else -> PenText(ln.text, pen, Ink, 16.sp, lineH,
                                        fontWeight = if (ln.kind == "li") FontWeight.Medium else FontWeight.Normal,
                                        modifier = Modifier.padding(start = (ln.indent * 16).dp)
                                            .offset(y = if (last && m.writing) bob.dp / 3 else 0.dp))
                    }
                }
                if (lines.isEmpty()) item {
                    PenText("…", true, Ink, 18.sp, lineH, penFirst = true, modifier = Modifier.offset(y = bob.dp / 3))
                }
                item { Spacer(Modifier.height(40.dp)) }
            }
        }
    }
}

// =====================================================================================
// 2b. Menyusun langkah berikutnya: langkah ditulis tangan di selembar kertas.
// =====================================================================================

@Composable
fun LiveStepNote(task: AgentTask, m: LiveMode.StepNote) {
    val secs = rememberElapsed(task, "step")
    val lineH = 34.sp
    val lineHPx = with(LocalDensity.current) { lineH.toPx() }
    val tr = rememberInfiniteTransition(label = "pen")
    val bob by tr.animateFloat(-3f, 3f, infiniteRepeatable(tween(220), RepeatMode.Reverse), label = "bob")
    // Baris yang ditulis: pikiran → alat → argumen (berurutan seperti yang di-stream model).
    // kind: "thought" (ikon bohlam), "tool" (ikon kunci pas, merah), "arg" (butir •)
    val rows = buildList {
        if (m.thought.isNotBlank()) add("thought" to m.thought)
        add("tool" to "Alat: ${m.tool}")
        m.args.forEach { (k, v) -> add("arg" to "$k: $v") }
    }
    val list = rememberLazyListState()
    LaunchedEffect(rows.size, rows.lastOrNull()?.second?.length) { list.animateScrollToItem(rows.size) }
    Column(Modifier.fillMaxSize()) {
        SceneHeader(LiveIcons.Editor, "Menyusun langkah berikutnya…", m.who, "$secs dtk")
        Box(Modifier.weight(1f).fillMaxWidth().notebookPaper(lineHPx)) {
            Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 14.dp, top = 16.dp)) {
                Text("Langkah ${task.steps_used + 1}", color = Color(0xFFB23B3B), fontFamily = LiveFont,
                     fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(rows) { i, (kind, text) ->
                        val last = i == rows.lastIndex
                        val col = if (kind == "tool") Color(0xFFB23B3B) else Ink
                        Row(verticalAlignment = Alignment.Top) {
                            Box(Modifier.width(30.dp).height(with(LocalDensity.current) { lineH.toDp() }),
                                contentAlignment = Alignment.CenterStart) {
                                when (kind) {
                                    "thought" -> Icon(Icons.Default.Lightbulb, null, tint = Ink, modifier = Modifier.size(20.dp))
                                    "tool" -> Icon(Icons.Default.Build, null, tint = col, modifier = Modifier.size(20.dp))
                                    else -> Text("•", color = Ink, fontSize = 18.sp, lineHeight = lineH)
                                }
                            }
                            PenText(text, last, col, 21.sp, lineH,
                                    modifier = Modifier.weight(1f).offset(y = if (last) bob.dp / 3 else 0.dp))
                        }
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }
}

// =====================================================================================
// 4. Berpikir: jaringan saraf berbentuk otak — sinyal merambat antar-neuron — dan aliran isi pikiran.
// =====================================================================================

/** Font yang mudah dibaca untuk layar Live (Nunito, dibundel di res/font). */
val LiveFont = FontFamily(
    androidx.compose.ui.text.font.Font(id.codingserver.android.R.font.nunito_regular, FontWeight.Normal),
    androidx.compose.ui.text.font.Font(id.codingserver.android.R.font.nunito_medium, FontWeight.Medium),
    androidx.compose.ui.text.font.Font(id.codingserver.android.R.font.nunito_bold, FontWeight.Bold),
)

private val NeuroA = Color(0xFFB388FF) // ungu
private val NeuroB = Color(0xFF64FFDA) // cyan
private val NeuroW = Color(0xFFFFFFFF) // putih
private val NeuroR = Color(0xFFFF5370) // merah
// Warna neuron & sinyal: cyan & ungu dominan, putih & merah sebagai aksen cahaya.
private val NEURON_COLORS = listOf(NeuroB, NeuroA, NeuroB, NeuroW, NeuroA, NeuroR)

private fun neuronColor(i: Int): Color = NEURON_COLORS[(i * 7) % NEURON_COLORS.size]

private val LIST_MARK = Regex("^(\\d+[.)]|[-*•])$")
private val SENTENCE_SPLIT = Regex("(?<=[.!?])\\s+(?=[A-Z\u00C0-\u024F`\"'(\\[])")

/**
 * Pecah isi pikiran menjadi kalimat/baris; penanda daftar ("1.", "-") digabung dengan teks sesudahnya.
 * Kalimat terakhir boleh belum selesai (masih di-stream).
 */
fun thoughtNotes(text: String): List<String> {
    val raw = text.replace("\r", "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        .flatMap { line -> line.split(SENTENCE_SPLIT).map { it.trim() }.filter { it.isNotEmpty() } }
    val out = mutableListOf<String>()
    var carry: String? = null
    for (r in raw) {
        val cur = if (carry != null) "$carry $r" else r
        carry = null
        if (LIST_MARK.matches(cur)) carry = cur else out += cur
    }
    carry?.let { out += it }
    return out
}

internal const val START_NEURONS = 5      // jumlah neuron saat mulai berpikir
internal const val MAX_NEURONS = 150      // jaringan penuh
private const val GROW_TAU = 70f         // detik: ±63% penuh di 70 dtk, ±88% di 150 dtk (makin lama makin lambat)
private const val POP_SECS = 0.7f        // durasi neuron baru "muncul" + sinapsnya memanjang

internal data class Neuron(val x: Float, val y: Float)

/** Waktu (dtk sejak mulai berpikir) saat neuron ke-i tumbuh. */
internal fun birthTime(i: Int): Float {
    if (i < START_NEURONS) return 0f
    val f = (i - START_NEURONS + 1).toFloat() / (MAX_NEURONS - START_NEURONS + 1)
    return -GROW_TAU * kotlin.math.ln(1f - f.coerceAtMost(0.999f))
}

/** Jumlah neuron yang sudah tumbuh setelah [t] detik berpikir. */
internal fun grownCount(t: Float): Int {
    val n = START_NEURONS + ((MAX_NEURONS - START_NEURONS + 1) * (1f - kotlin.math.exp(-t / GROW_TAU))).toInt()
    return n.coerceIn(START_NEURONS, MAX_NEURONS)
}

/** Jaringan saraf satu sesi berpikir: neuron (urut menurut pertumbuhan) + sinaps (induk → anak). */
internal class NeuralNet(val neurons: List<Neuron>, val synapses: List<Pair<Int, Int>>)

/**
 * Bangun jaringan untuk satu sesi berpikir. [seed] berbeda tiap sesi → bentuk otak, titik awal tumbuh, dan arah
 * cabang selalu berbeda. Neuron diurutkan menurut pertumbuhan: mulai dari beberapa inti, lalu titik berikutnya
 * selalu yang terdekat dengan jaringan yang sudah ada → tumbuh menyebar ke luar seperti bercabang.
 */
internal fun buildNeuralNet(seed: Int): NeuralNet {
    val rnd = kotlin.random.Random(seed)
    fun r(a: Float, b: Float) = a + (b - a) * rnd.nextFloat()
    // bentuk tiap belahan sedikit berbeda tiap sesi
    val lcx = r(-0.55f, -0.40f); val rcx = r(0.40f, 0.55f)
    val lrx = r(0.42f, 0.56f); val rrx = r(0.42f, 0.56f)
    val lry = r(0.70f, 0.90f); val rry = r(0.70f, 0.90f)
    val lcy = r(-0.08f, 0.08f); val rcy = r(-0.08f, 0.08f)
    val pool = mutableListOf<Neuron>()
    while (pool.size < MAX_NEURONS) {
        val x = rnd.nextFloat() * 2f - 1f
        val y = rnd.nextFloat() * 2f - 1f
        val left = x < 0
        val dx = (x - if (left) lcx else rcx) / (if (left) lrx else rrx)
        val dy = (y - if (left) lcy else rcy) / (if (left) lry else rry)
        if (abs(x) > 0.05f && dx * dx + dy * dy <= 1f) pool += Neuron(x, y)
    }
    fun d2(a: Neuron, b: Neuron) = (a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)
    val order = mutableListOf<Neuron>()
    // inti: titik acak di dalam tiap belahan (jumlah & letak berbeda tiap sesi)
    repeat(START_NEURONS) { k ->
        val left = k % 2 == 0
        val target = Neuron((if (left) lcx else rcx) + r(-0.25f, 0.25f), (if (left) lcy else rcy) + r(-0.4f, 0.4f))
        pool.minByOrNull { d2(it, target) }?.let { order += it; pool.remove(it) }
    }
    val best = MutableList(pool.size) { i -> order.minOf { d2(pool[i], it) } }
    val jitter = r(0.3f, 0.8f)  // seberapa "liar" cabangnya
    while (pool.isNotEmpty()) {
        var bi = 0
        var bv = Float.MAX_VALUE
        for (i in pool.indices) {
            val v = best[i] * (1f - jitter / 2 + jitter * rnd.nextFloat())
            if (v < bv) { bv = v; bi = i }
        }
        val pick = pool.removeAt(bi)
        best.removeAt(bi)
        order += pick
        for (i in pool.indices) best[i] = minOf(best[i], d2(pool[i], pick))
    }
    val syn = mutableListOf<Pair<Int, Int>>()
    for (i in 1 until order.size) {
        val a = order[i]
        val near = (0 until i).sortedBy { j -> d2(a, order[j]) }
        near.take(if (rnd.nextFloat() < 0.35f) 3 else 2).forEach { j -> syn += j to i }
    }
    return NeuralNet(order, syn)
}

/** Panjang ekor cahaya (jumlah titik jejak) tiap sinyal. */
private const val TRAIL = 9

/** Satu impuls saraf yang mengalir di sepanjang sinaps; [big] = gelembung cahaya (putih/merah), sisanya percikan. */
internal class Spark(var from: Int, var to: Int, val color: Color, val big: Boolean) {
    var p = 0f                     // posisi di sinaps saat ini (0 = neuron asal, 1 = tujuan)
    var life = 0f                  // muncul perlahan (0→1)
    var dying = -1f                // >=0: sedang memudar sebelum dihapus
    val tx = FloatArray(TRAIL)     // jejak (koordinat jaringan), terbaru di indeks head
    val ty = FloatArray(TRAIL)
    var head = -1
    var count = 0
    var sampleAcc = 0f
}

/**
 * Simulasi impuls saraf: tiap sinyal bergerak dengan kecepatan tetap di sepanjang sinaps, setibanya di neuron
 * melanjutkan ke sinaps tetangga (tidak melompat), meninggalkan ekor cahaya; neuron yang dilewati menyala lalu
 * meredup perlahan. Dijalankan per frame dari LiveBrain.
 */
internal class NeuroSim(private val net: NeuralNet, seed: Int) {
    private val rnd = kotlin.random.Random(seed)
    val sparks = ArrayList<Spark>()
    val glow = FloatArray(net.neurons.size)
    private val adj: Array<MutableList<Int>> = Array(net.neurons.size) { mutableListOf() }
    private var spawnAcc = 0f
    private var made = 0

    init {
        net.synapses.forEach { (a, b) -> adj[a] += b; adj[b] += a }
    }

    private fun ready(i: Int, visible: Int, time: Float) = i < visible && time - birthTime(i) >= POP_SECS

    private fun pickNext(at: Int, prev: Int, visible: Int, time: Float): Int {
        val opts = adj[at].filter { it != prev && ready(it, visible, time) }
        if (opts.isNotEmpty()) return opts[rnd.nextInt(opts.size)]
        return if (ready(prev, visible, time)) prev else -1  // ujung cabang: berbalik
    }

    private fun spawn(visible: Int, time: Float) {
        repeat(6) {
            val a = rnd.nextInt(visible)
            if (!ready(a, visible, time)) return@repeat
            val b = pickNext(a, -1, visible, time)
            if (b < 0) return@repeat
            val big = made % 3 == 2
            val col = if (big) (if (rnd.nextBoolean()) NeuroW else NeuroR) else (if (rnd.nextBoolean()) NeuroB else NeuroA)
            sparks += Spark(a, b, col, big)
            made++
            return
        }
    }

    fun step(dt: Float, visible: Int, time: Float) {
        val decay = kotlin.math.exp(-dt * 2.2f)
        for (i in glow.indices) glow[i] *= decay
        val target = (3 + visible / 4).coerceAtMost(30)
        spawnAcc += dt
        if (sparks.size < target && spawnAcc >= 0.18f) { spawnAcc = 0f; spawn(visible, time) }
        val it = sparks.iterator()
        while (it.hasNext()) {
            val s = it.next()
            if (s.dying >= 0f) {
                s.dying += dt * 2.5f
                if (s.dying >= 1f) it.remove()
                continue
            }
            s.life = minOf(1f, s.life + dt * 2.5f)
            val a = net.neurons[s.from]; val b = net.neurons[s.to]
            val len = kotlin.math.hypot(b.x - a.x, b.y - a.y).coerceAtLeast(0.03f)
            val speed = if (s.big) 0.42f else 0.75f  // satuan jaringan per detik: cepat tapi tetap terbaca
            s.p += dt * speed / len
            s.sampleAcc += dt
            if (s.sampleAcc >= 0.022f || s.count == 0) {
                s.sampleAcc = 0f
                val q = s.p.coerceAtMost(1f)
                s.head = (s.head + 1) % TRAIL
                s.tx[s.head] = a.x + (b.x - a.x) * q
                s.ty[s.head] = a.y + (b.y - a.y) * q
                s.count = minOf(TRAIL, s.count + 1)
            }
            if (s.p >= 1f) {
                glow[s.to] = minOf(1f, glow[s.to] + if (s.big) 0.9f else 0.55f)
                val next = pickNext(s.to, s.from, visible, time)
                if (next < 0 || rnd.nextFloat() < 0.05f) { s.dying = 0f; continue }  // sesekali padam alami
                s.from = s.to
                s.to = next
                s.p = (s.p - 1f).coerceIn(0f, 0.5f)
            }
        }
        // terlalu banyak (mis. jaringan baru saja penuh)? padamkan yang tertua perlahan
        if (sparks.count { it.dying < 0f } > target + 3) sparks.firstOrNull { it.dying < 0f }?.dying = 0f
    }
}

@Composable
fun LiveBrain(task: AgentTask, m: LiveMode.Thinking) {
    val secs = rememberElapsed(task, "brain")
    val notes = thoughtNotes(m.text)
    // Gaya animasi (Pengaturan › Tampilan › Animasi berpikir): tetap / berganti otomatis per tugas, langkah, atau 10 dtk.
    val style = rememberThinkStyle(id.codingserver.android.ui.theme.LocalThinkPrefs.current, task.id, task.steps_used)
    Column(Modifier.fillMaxSize()) {
        SceneHeader(LiveIcons.Think, m.note, m.who, "$secs dtk" + (task.live?.tps?.let { " · $it tok/dtk" } ?: ""))
        ThinkAnimation(style, m.text, notes.size, task.id, Modifier.fillMaxWidth().height(250.dp))
        ThoughtPanel(notes, Modifier.weight(1f))
    }
}

/** Gaya "Jaringan neuron" (perilaku sama seperti sebelum 1.27.0): jaringan tumbuh + impuls saraf. */
@Composable
internal fun NeuralScene(modifier: Modifier) {
    // Bentuk jaringan baru tiap sesi berpikir (adegan masuk-ulang → seed baru).
    val seed = remember { kotlin.random.Random.nextInt() }
    val net = remember(seed) { buildNeuralNet(seed) }
    val sim = remember(net) { NeuroSim(net, seed) }
    // Waktu berjalan terus per frame; simulasi impuls ikut maju dengan selisih waktu antar-frame.
    val time by androidx.compose.runtime.produceState(0f) {
        val start = androidx.compose.runtime.withFrameMillis { it }
        var last = start
        while (true) androidx.compose.runtime.withFrameMillis { now ->
            val dt = ((now - last) / 1000f).coerceIn(0f, 0.05f)
            last = now
            value = (now - start) / 1000f
            sim.step(dt, grownCount(value), value)
        }
    }
    val NEURONS = net.neurons
    val SYNAPSES = net.synapses
    // Jaringan tumbuh: mulai sedikit neuron, makin lama berpikir makin banyak (sampai berpikir selesai).
    // Tiap sesi berpikir baru, adegan masuk-ulang → time mulai 0 lagi → kembali dari sedikit.
    val visible = grownCount(time)
    Canvas(modifier) {
        val cx = size.width / 2
        val cy = size.height / 2
        val sx = size.width * 0.40f
        val sy = size.height * 0.42f
        fun pos(n: Neuron) = Offset(cx + n.x * sx, cy + n.y * sy)
        fun pop(i: Int) = ((time - birthTime(i)) / POP_SECS).coerceIn(0f, 1f)
        val breathe = 0.5f + 0.5f * sin(time * 1.6f)
        val fullness = visible.toFloat() / MAX_NEURONS
        // aura ikut membesar & menguat seiring jaringan bertambah
        val auraR = sx * (0.55f + 0.75f * fullness)
        drawCircle(Brush.radialGradient(listOf(NeuroA.copy(alpha = 0.16f + 0.14f * fullness + 0.06f * breathe), Color.Transparent),
                                        Offset(cx, cy), auraR), auraR, Offset(cx, cy))
        // sinaps: garis memanjang dari induk ke neuron baru saat neuron itu tumbuh
        SYNAPSES.forEach { (a, b) ->
            if (b < visible) {
                val g = pop(b)
                val pa = pos(NEURONS[a]); val pb = pos(NEURONS[b])
                val end = Offset(pa.x + (pb.x - pa.x) * g, pa.y + (pb.y - pa.y) * g)
                drawLine(Brush.linearGradient(listOf(neuronColor(a).copy(alpha = 0.32f), neuronColor(b).copy(alpha = 0.22f)), pa, pb),
                         pa, end, strokeWidth = 1.1.dp.toPx())
            }
        }
        // neuron: yang baru tumbuh berkilat (pop-in); yang dilewati impuls menyala lalu meredup perlahan
        for (i in 0 until visible) {
            val p = pos(NEURONS[i])
            val g = pop(i)
            val glow = maxOf(sim.glow[i], if (g < 1f) 1f - g else 0f)
            val base = neuronColor(i)
            if (glow > 0.02f) drawCircle(Brush.radialGradient(listOf(base.copy(alpha = 0.45f * glow), base.copy(alpha = 0f)), p,
                                                              12.dp.toPx() * (0.6f + 0.5f * glow)),
                                         12.dp.toPx() * (0.6f + 0.5f * glow), p)
            drawCircle(base.copy(alpha = (0.55f + 0.45f * glow) * g), (2.0f + 1.4f * glow).dp.toPx() * (0.4f + 0.6f * g), p)
        }
        // impuls saraf: ekor cahaya seperti komet + kepala bercahaya; gelembung putih/merah lebih besar
        sim.sparks.forEach { sp ->
            val fade = sp.life * (if (sp.dying >= 0f) 1f - sp.dying else 1f)
            if (fade <= 0f || sp.count == 0) return@forEach
            val r = (if (sp.big) 3.4f else 2.1f).dp.toPx()
            for (j in 0 until sp.count) {  // j = 0 terlama … count-1 terbaru
                val idx = (sp.head - (sp.count - 1 - j) + TRAIL) % TRAIL
                val t = (j + 1f) / sp.count
                drawCircle(sp.color.copy(alpha = 0.32f * t * t * fade),
                           r * (0.35f + 0.55f * t), Offset(cx + sp.tx[idx] * sx, cy + sp.ty[idx] * sy))
            }
            val hp = Offset(cx + sp.tx[sp.head] * sx, cy + sp.ty[sp.head] * sy)
            drawCircle(Brush.radialGradient(listOf(sp.color.copy(alpha = 0.55f * fade), sp.color.copy(alpha = 0f)), hp, r * 3.2f),
                       r * 3.2f, hp)
            drawCircle(sp.color.copy(alpha = 0.95f * fade), r * 0.8f, hp)
            if (sp.big) drawCircle(Color.White.copy(alpha = 0.85f * fade), r * 0.38f, Offset(hp.x - r * 0.18f, hp.y - r * 0.18f))
        }
    }
}

/** Panel kaca "ISI PIKIRAN" (sama untuk semua gaya animasi): aliran isi pikiran, terbaru di bawah sambil diketik. */
@Composable
private fun ThoughtPanel(notes: List<String>, modifier: Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(notes.size, notes.lastOrNull()?.length) { if (notes.isNotEmpty()) list.animateScrollToItem(notes.lastIndex) }
    val blink = rememberInfiniteTransition(label = "cursor")
    val cursor by blink.animateFloat(0f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "c")
    Box(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF1C2133), Color(0xFF151927))))
        .drawBehind {
            drawRoundRect(Brush.linearGradient(listOf(NeuroA.copy(alpha = 0.6f), NeuroB.copy(alpha = 0.5f))),
                          cornerRadius = CornerRadius(18.dp.toPx()), style = Stroke(1.2.dp.toPx()))
        }.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Column(Modifier.fillMaxSize()) {
            Text("ISI PIKIRAN", color = NeuroB.copy(alpha = 0.8f), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                 fontFamily = LiveFont)
            Spacer(Modifier.height(8.dp))
            LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (notes.isEmpty()) item {
                    Text("Sedang berpikir…", color = SceneDim, fontSize = 16.sp, fontFamily = LiveFont)
                }
                itemsIndexed(notes, key = { i, _ -> i }) { i, note ->
                    val newest = i == notes.lastIndex
                    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(Unit) { appear.animateTo(1f, tween(450)) }
                    Row(Modifier.graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 40f }) {
                        Box(Modifier.width(3.dp).height(if (newest) 22.dp else 16.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (newest) NeuroB else NeuroA.copy(alpha = 0.45f)))
                        Spacer(Modifier.width(10.dp))
                        androidx.compose.material3.Text(
                            androidx.compose.ui.text.buildAnnotatedString {
                                append(note)
                                if (newest) {
                                    pushStyle(androidx.compose.ui.text.SpanStyle(color = NeuroB.copy(alpha = cursor)))
                                    append(" ▍"); pop()
                                }
                            },
                            color = if (newest) Color(0xFFF1F3F9) else Color(0xFF9AA3B8),
                            fontSize = if (newest) 17.sp else 14.sp, lineHeight = if (newest) 24.sp else 20.sp,
                            fontFamily = LiveFont, fontWeight = if (newest) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LivePlanning(task: AgentTask, m: LiveMode.Planning) {
    val secs = rememberElapsed(task, "plan")
    // Saat tool update_plan sudah jalan, pakai rencana tersimpan (lengkap dengan status) bila ada.
    val steps = when {
        !m.writing && task.plan.isNotEmpty() -> task.plan.map { PlanLine(it.description, it.status) }
        m.delta != null -> m.delta.applyTo(task.plan)
        else -> m.steps
    }
    // Delta tanpa langkah baru hanya mengubah tanda status: tidak ada baris yang sedang ditulis pena.
    val pen = m.writing && (m.delta == null || m.delta.add.isNotEmpty())
    val lineH = 34.sp
    val lineHPx = with(LocalDensity.current) { lineH.toPx() }
    val tr = rememberInfiniteTransition(label = "pen")
    val bob by tr.animateFloat(-3f, 3f, infiniteRepeatable(tween(220), RepeatMode.Reverse), label = "bob")
    val list = rememberLazyListState()
    LaunchedEffect(steps.size, steps.lastOrNull()?.text?.length) { if (steps.isNotEmpty()) list.animateScrollToItem(steps.size) }

    Column(Modifier.fillMaxSize()) {
        SceneHeader(LiveIcons.Note, if (m.writing) (if (m.delta != null) "Memperbarui rencana…" else "Menulis rencana…") else "Rencana tersimpan", m.who,
                    "$secs dtk · ${steps.size} langkah")
        Box(Modifier.weight(1f).fillMaxWidth().notebookPaper(lineHPx)) {
            Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 14.dp, top = 16.dp)) {
                Text("Rencana: ${task.title}", color = Color(0xFFB23B3B), fontFamily = LiveFont, fontSize = 22.sp,
                     fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (m.thought.isNotBlank()) Text(m.thought, color = Color(0xFF7A7461), fontSize = 12.sp, maxLines = 2,
                                                 overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(10.dp))
                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(steps) { i, s ->
                        val last = i == steps.lastIndex
                        val mark = when (s.status) { "done" -> "✓"; "in_progress" -> "▶"; "failed" -> "✗"; "skipped" -> "–"; else -> "${i + 1}." }
                        Row(verticalAlignment = Alignment.Top) {
                            Text(mark, color = if (s.status == "done") InkDone else Ink, fontFamily = LiveFont,
                                 fontSize = 22.sp, lineHeight = lineH, modifier = Modifier.width(30.dp))
                            PenText(s.text, last && pen, Ink, 21.sp, lineH,
                                    modifier = Modifier.weight(1f).offset(y = if (last && pen) bob.dp / 3 else 0.dp))
                        }
                    }
                    if (steps.isEmpty()) item {
                        PenText(if (m.writing) "…" else "(rencana kosong)", m.writing, Ink, 22.sp, lineH, penFirst = true,
                                modifier = Modifier.offset(y = bob.dp / 3))
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }
}

// =====================================================================================
// 3. Memuat model ke RAM: berkas model mengalirkan data ke chip-chip modul RAM.
// =====================================================================================

@Composable
fun LiveLoading(task: AgentTask, m: LiveMode.Loading) {
    val secs = rememberElapsed(task, "load:${m.model}")
    val tr = rememberInfiniteTransition(label = "ram")
    val t by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(1700, easing = LinearEasing)), label = "t")
    val glow by tr.animateFloat(0.4f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "glow")
    // Kemajuan perkiraan (server tidak tahu persen): mendekati 95% seiring waktu.
    val fill = (0.95f * (1f - exp(-secs / 35f))).coerceIn(0.03f, 0.95f)

    Column(Modifier.fillMaxSize()) {
        SceneHeader(LiveIcons.Ram, "Memuat model ke RAM…", m.who, "$secs dtk · ±${(fill * 100).toInt()}%")
        Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val W = size.width
                val H = size.height
                // --- berkas model (atas) ---
                val fileW = W * 0.42f
                val fileH = H * 0.16f
                val fileX = (W - fileW) / 2
                val fileY = H * 0.04f
                drawRoundRect(Color(0xFF2A3350), Offset(fileX, fileY), Size(fileW, fileH), CornerRadius(14f))
                drawRoundRect(Color(0xFF7AA2F7), Offset(fileX, fileY), Size(fileW, fileH), CornerRadius(14f), style = Stroke(3f))
                for (k in 0 until 4) { // garis "isi berkas"
                    val ly = fileY + fileH * (0.25f + k * 0.17f)
                    drawLine(Color(0xFF7AA2F7).copy(alpha = 0.5f), Offset(fileX + 18, ly), Offset(fileX + fileW * (0.5f + 0.1f * k), ly), 5f)
                }
                // --- modul RAM (bawah) ---
                val ramW = W * 0.94f
                val ramH = H * 0.30f
                val ramX = (W - ramW) / 2
                val ramY = H * 0.60f
                drawRoundRect(Color(0xFF1B5E20), Offset(ramX, ramY), Size(ramW, ramH), CornerRadius(10f))
                drawRoundRect(Color(0xFF2E7D32), Offset(ramX + 6, ramY + 6), Size(ramW - 12, ramH * 0.18f), CornerRadius(6f))
                // takik di tengah kaki
                val pinsY = ramY + ramH * 0.80f
                val pinH = ramH * 0.20f
                val pins = 34
                val pinW = ramW / (pins * 1.6f)
                for (k in 0 until pins) {
                    val px = ramX + 10 + k * (ramW - 20) / pins
                    if (abs(k - pins * 0.42f) < 1f) continue
                    drawRect(Color(0xFFFFC107), Offset(px, pinsY), Size(pinW, pinH))
                }
                // chip: menyala bergiliran + terisi sesuai kemajuan
                val chips = 8
                val chipW = ramW / (chips + 2.2f)
                val chipH = ramH * 0.46f
                val gap = (ramW - chips * chipW) / (chips + 1)
                val chipY = ramY + ramH * 0.26f
                val filledChips = fill * chips
                for (k in 0 until chips) {
                    val cx = ramX + gap + k * (chipW + gap)
                    drawRoundRect(Color(0xFF111111), Offset(cx, chipY), Size(chipW, chipH), CornerRadius(5f))
                    val f = (filledChips - k).coerceIn(0f, 1f)
                    if (f > 0f) drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF00E5FF), Color(0xFF2979FF))),
                                              Offset(cx + 4, chipY + chipH - 4 - (chipH - 8) * f), Size(chipW - 8, (chipH - 8) * f),
                                              CornerRadius(3f), alpha = 0.35f + 0.45f * glow)
                    // titik aktif bergiliran
                    val hot = abs(((t * chips) % chips) - k) < 0.6f
                    drawCircle(if (hot) Color(0xFF69F0AE) else Color(0xFF33691E), 5f, Offset(cx + chipW / 2, chipY - 9))
                }
                // --- aliran data: blok-blok kecil jatuh dari berkas ke chip ---
                val particles = 26
                for (i in 0 until particles) {
                    val ph = (t + i.toFloat() / particles) % 1f
                    val target = i % chips
                    val sx = fileX + fileW * (0.2f + 0.6f * ((i * 37) % 100) / 100f)
                    val tx = ramX + gap + target * (chipW + gap) + chipW / 2
                    val sy = fileY + fileH
                    val ty = chipY
                    val x = sx + (tx - sx) * ph + sin((ph + i) * 6.28f) * 6f
                    val y = sy + (ty - sy) * ph
                    val a = (1f - abs(ph - 0.5f) * 2f).coerceIn(0f, 1f) * 0.9f + 0.1f
                    val sz = 7f + (i % 3) * 3f
                    drawRoundRect(if (i % 2 == 0) Color(0xFF00E5FF) else Color(0xFFB388FF), Offset(x - sz / 2, y - sz / 2),
                                  Size(sz, sz), CornerRadius(2f), alpha = a)
                }
                // --- bar kemajuan di bawah RAM ---
                val barY = ramY + ramH + 22f
                drawRoundRect(Color(0xFF1B202B), Offset(ramX, barY), Size(ramW, 14f), CornerRadius(7f))
                drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF00E5FF), Color(0xFF69F0AE))), Offset(ramX, barY),
                              Size(ramW * fill, 14f), CornerRadius(7f))
            }
            Row(Modifier.align(Alignment.TopCenter).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(LiveIcons.Model, null, tint = SceneFg, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(m.model.ifBlank { "model" }, color = SceneFg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("RAM", color = Color(0xFFC8E6C9), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                 modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 4.dp))
        }
    }
}

@Composable
private fun Text(text: String, color: Color, fontSize: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier,
                 fontWeight: FontWeight? = null, fontFamily: FontFamily? = null, maxLines: Int = Int.MAX_VALUE,
                 overflow: TextOverflow = TextOverflow.Clip, lineHeight: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified) =
    androidx.compose.material3.Text(text, modifier, color = color, fontSize = fontSize, fontWeight = fontWeight,
                                    fontFamily = fontFamily, maxLines = maxLines, overflow = overflow, lineHeight = lineHeight)
