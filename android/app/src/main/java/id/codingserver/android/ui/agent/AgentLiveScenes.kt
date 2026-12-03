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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
private fun SceneHeader(title: String, who: String, sub: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Text(title, color = SceneFg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        if (who.isNotBlank()) Text("🤖 $who", color = SceneDim, fontSize = 12.sp)
        if (sub.isNotBlank()) Text(sub, color = SceneDim, fontSize = 11.sp)
    }
}

// =====================================================================================
// 1. Membaca konteks: tumpukan lembar catatan, sorotan menyapu baris demi baris, lalu lembar dibalik.
// =====================================================================================

@Composable
fun LiveReading(task: AgentTask, m: LiveMode.Reading) {
    val secs = rememberElapsed(task, "read")
    val sheets = m.sheets.ifEmpty { listOf(LiveSheet("Tugas", task.description)) }
    val pageMs = 3200

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val density = LocalDensity.current
            val lineH = 16.sp
            // Berapa baris muat di satu lembar → isi tiap lembar dipotong per halaman dan dibaca halaman demi halaman.
            val perPage = with(density) { ((maxHeight * 0.92f - 120.dp).toPx() / lineH.toPx()).toInt() }.coerceIn(6, 60)
            val pages = remember(sheets, perPage) {
                sheets.flatMap { sh ->
                    val lines = sh.text.trimEnd().split('\n').map { it.take(160) }
                    lines.chunked(perPage).take(4).mapIndexed { i, ch -> Triple(sh.title, i, ch) }.ifEmpty { listOf(Triple(sh.title, 0, listOf(""))) }
                }
            }
            var page by remember(pages) { mutableIntStateOf(0) }
            LaunchedEffect(pages) { while (true) { delay(pageMs.toLong()); page++ } }
            val cur = pages[page % pages.size]
            Column(Modifier.fillMaxSize()) {
                SceneHeader("📖 Membaca konteks proyek…", m.who,
                            "$secs dtk · ${cur.first}" + if (cur.second > 0) " (hal. ${cur.second + 1})" else "")
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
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
                        val (title, part, lines) = pages[p % pages.size]
                        Box(Modifier.fillMaxSize(0.96f).shadow(8.dp, RoundedCornerShape(6.dp))
                            .clip(RoundedCornerShape(6.dp)).background(Paper)) {
                            ReadingSheet(title + if (part > 0) "  · hal. ${part + 1}" else "", lines, pageMs, lineH)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    sheets.take(5).forEach { sh ->
                        val on = sh.title == cur.first
                        Text("📄 ${sh.title}", color = if (on) SceneFg else SceneDim, fontSize = 11.sp, maxLines = 1,
                             overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                                .clip(RoundedCornerShape(50)).background(if (on) Color(0xFF2A3350) else Color(0xFF1B202B))
                                .padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingSheet(title: String, lines: List<String>, pageMs: Int, lineH: androidx.compose.ui.unit.TextUnit) {
    val tr = rememberInfiniteTransition(label = "scan")
    val scan by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(pageMs, easing = LinearEasing)), label = "scan")
    val cur = (scan * lines.size).toInt().coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    val lineHdp = with(LocalDensity.current) { lineH.toDp() }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(title, color = Color(0xFF3B3B3B), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1,
             overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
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
    val rows = buildList {
        if (m.thought.isNotBlank()) add("💭" to m.thought)
        add("🔧" to "Alat: ${m.tool}")
        m.args.forEach { (k, v) -> add("•" to "$k: $v") }
    }
    val list = rememberLazyListState()
    LaunchedEffect(rows.size, rows.lastOrNull()?.second?.length) { list.animateScrollToItem(rows.size) }
    Column(Modifier.fillMaxSize()) {
        SceneHeader("✍️ Menyusun langkah berikutnya…", m.who, "$secs dtk")
        Box(Modifier.weight(1f).fillMaxWidth().notebookPaper(lineHPx)) {
            Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 14.dp, top = 16.dp)) {
                Text("Langkah ${task.steps_used + 1}", color = Color(0xFFB23B3B), fontFamily = FontFamily.Cursive,
                     fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(rows) { i, (mark, text) ->
                        val last = i == rows.lastIndex
                        Row(verticalAlignment = Alignment.Top) {
                            Text(mark, color = Ink, fontSize = 18.sp, lineHeight = lineH, modifier = Modifier.width(30.dp))
                            Text(text + if (last) " ✍️" else "", color = if (mark == "🔧") Color(0xFFB23B3B) else Ink,
                                 fontFamily = FontFamily.Cursive, fontSize = 21.sp, lineHeight = lineH,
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
// 4. Berpikir: otak berdenyut yang "mengeluarkan" isi pikirannya sebagai catatan tempel.
// =====================================================================================

private val NoteColors = listOf(Color(0xFFFFF59D), Color(0xFFFFE0B2), Color(0xFFC8E6C9), Color(0xFFB3E5FC))

/** Pecah isi pikiran menjadi catatan-catatan (per kalimat/baris); catatan terakhir boleh belum selesai. */
fun thoughtNotes(text: String): List<String> =
    text.replace("\r", "").split(Regex("(?<=[.!?])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }

@Composable
fun LiveBrain(task: AgentTask, m: LiveMode.Thinking) {
    val secs = rememberElapsed(task, "brain")
    val notes = thoughtNotes(m.text).takeLast(4)
    val total = thoughtNotes(m.text).size
    val tr = rememberInfiniteTransition(label = "brain")
    val pulse by tr.animateFloat(0.94f, 1.04f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    val spin by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "spin")

    Column(Modifier.fillMaxSize()) {
        SceneHeader("🧠 ${m.note}", m.who, "$secs dtk" + (task.live?.tps?.let { " · $it tok/dtk" } ?: ""))
        // Otak
        Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2, size.height * 0.48f)
                val r = size.height * 0.34f * pulse
                // aura
                drawCircle(Brush.radialGradient(listOf(Color(0x55BA68C8), Color.Transparent), c, r * 1.9f), r * 1.9f, c)
                // dua belahan otak
                val pink = Color(0xFFF48FB1)
                val dark = Color(0xFFC2185B)
                drawOval(pink, Offset(c.x - r * 1.15f, c.y - r * 0.85f), Size(r * 1.2f, r * 1.6f))
                drawOval(pink, Offset(c.x - r * 0.05f, c.y - r * 0.85f), Size(r * 1.2f, r * 1.6f))
                drawOval(Color(0xFFEC6F9A), Offset(c.x - r * 0.35f, c.y + r * 0.45f), Size(r * 0.7f, r * 0.45f)) // batang otak/serebelum
                // lipatan (gyri)
                val st = Stroke(3.dp.toPx())
                for (k in 0 until 3) {
                    val yy = c.y - r * 0.5f + k * r * 0.42f
                    drawArc(dark, 200f, 140f, false, Offset(c.x - r * 1.0f, yy - r * 0.2f), Size(r * 0.8f, r * 0.45f), style = st)
                    drawArc(dark, 200f, 140f, false, Offset(c.x + r * 0.15f, yy - r * 0.2f), Size(r * 0.8f, r * 0.45f), style = st)
                }
                drawLine(dark, Offset(c.x, c.y - r * 0.8f), Offset(c.x, c.y + r * 0.5f), 3.dp.toPx())
                // percikan neuron mengorbit
                for (k in 0 until 6) {
                    val a = (spin + k / 6f) * 6.2832f
                    val p = Offset(c.x + kotlin.math.cos(a) * r * 1.45f, c.y + sin(a) * r * 0.95f)
                    drawCircle(if (k % 2 == 0) Color(0xFF80DEEA) else Color(0xFFFFF59D), 4.dp.toPx() * (0.6f + 0.4f * pulse), p)
                }
                // gelembung pikiran menuju catatan
                for (k in 0 until 3) {
                    val ph = (spin * 3 + k / 3f) % 1f
                    drawCircle(Color(0xCCFFFFFF), (3 + k * 2).dp.toPx(), Offset(c.x + r * 0.6f, c.y + r + ph * size.height * 0.18f))
                }
            }
        }
        // Catatan-catatan pikiran: yang terbaru keluar dari otak di paling atas, yang lama turun & memudar.
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val ordered = notes.asReversed()
            itemsIndexed(ordered, key = { i, _ -> total - i }) { i, note ->
                val idx = total - i // nomor catatan (stabil) agar animasi muncul hanya untuk catatan baru
                ThoughtNote(note, idx, newest = i == 0, fade = 1f - i * 0.18f)
            }
            if (notes.isEmpty()) item { ThoughtNote("…", 0, newest = true, fade = 1f) }
        }
    }
}

@Composable
private fun ThoughtNote(text: String, idx: Int, newest: Boolean, fade: Float) {
    val appear = remember(idx) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(idx) { appear.animateTo(1f, tween(650)) }
    val tr = rememberInfiniteTransition(label = "cur")
    val blink by tr.animateFloat(0.2f, 1f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "blink")
    val tilt = if (idx % 2 == 0) -1.6f else 1.4f
    Box(Modifier.fillMaxWidth().graphicsLayer {
        val a = appear.value
        alpha = a * fade
        scaleX = 0.4f + 0.6f * a
        scaleY = 0.4f + 0.6f * a
        translationY = (1f - a) * -160f
        rotationZ = tilt * a
    }.shadow(6.dp, RoundedCornerShape(3.dp)).clip(RoundedCornerShape(3.dp)).background(NoteColors[idx.mod(NoteColors.size)])
        .padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(text + if (newest) " ▌" else "", color = Color(0xFF3E2723).copy(alpha = if (newest) 1f else 0.85f),
             fontFamily = FontFamily.Cursive, fontSize = 19.sp, lineHeight = 24.sp)
        if (newest) Box(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-8).dp)
            .graphicsLayer { alpha = blink }) { Text("💭", color = Color.Unspecified, fontSize = 16.sp) }
    }
}

@Composable
fun LivePlanning(task: AgentTask, m: LiveMode.Planning) {
    val secs = rememberElapsed(task, "plan")
    // Saat tool update_plan sudah jalan, pakai rencana tersimpan (lengkap dengan status) bila ada.
    val steps = if (!m.writing && task.plan.isNotEmpty()) task.plan.map { PlanLine(it.description, it.status) } else m.steps
    val lineH = 34.sp
    val lineHPx = with(LocalDensity.current) { lineH.toPx() }
    val tr = rememberInfiniteTransition(label = "pen")
    val bob by tr.animateFloat(-3f, 3f, infiniteRepeatable(tween(220), RepeatMode.Reverse), label = "bob")
    val list = rememberLazyListState()
    LaunchedEffect(steps.size, steps.lastOrNull()?.text?.length) { if (steps.isNotEmpty()) list.animateScrollToItem(steps.size) }

    Column(Modifier.fillMaxSize()) {
        SceneHeader(if (m.writing) "📝 Menulis rencana…" else "📝 Rencana tersimpan", m.who,
                    "$secs dtk · ${steps.size} langkah")
        Box(Modifier.weight(1f).fillMaxWidth().notebookPaper(lineHPx)) {
            Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 14.dp, top = 16.dp)) {
                Text("Rencana: ${task.title}", color = Color(0xFFB23B3B), fontFamily = FontFamily.Cursive, fontSize = 22.sp,
                     fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (m.thought.isNotBlank()) Text(m.thought, color = Color(0xFF7A7461), fontSize = 12.sp, maxLines = 2,
                                                 overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(10.dp))
                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(steps) { i, s ->
                        val last = i == steps.lastIndex
                        val mark = when (s.status) { "done" -> "✓"; "in_progress" -> "▶"; "failed" -> "✗"; "skipped" -> "–"; else -> "${i + 1}." }
                        Row(verticalAlignment = Alignment.Top) {
                            Text(mark, color = if (s.status == "done") InkDone else Ink, fontFamily = FontFamily.Cursive,
                                 fontSize = 22.sp, lineHeight = lineH, modifier = Modifier.width(30.dp))
                            Text(s.text + if (last && m.writing) " ✍️" else "", color = Ink, fontFamily = FontFamily.Cursive,
                                 fontSize = 21.sp, lineHeight = lineH,
                                 modifier = Modifier.weight(1f).offset(y = if (last && m.writing) bob.dp / 3 else 0.dp))
                        }
                    }
                    if (steps.isEmpty()) item {
                        Text(if (m.writing) "✍️ …" else "(rencana kosong)", color = Ink, fontFamily = FontFamily.Cursive,
                             fontSize = 22.sp, lineHeight = lineH, modifier = Modifier.offset(y = bob.dp / 3))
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
        SceneHeader("🧠 Memuat model ke RAM…", m.who, "$secs dtk · ±${(fill * 100).toInt()}%")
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
            Text("📦 ${m.model.ifBlank { "model" }}", color = SceneFg, fontSize = 12.sp, maxLines = 1,
                 overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp))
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
