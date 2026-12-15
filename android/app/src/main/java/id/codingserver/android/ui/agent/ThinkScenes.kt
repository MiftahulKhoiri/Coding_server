package id.codingserver.android.ui.agent

import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.codingserver.android.ui.home.MenuColors
import id.codingserver.android.ui.theme.LocalMenuIconStyle
import id.codingserver.android.ui.theme.MenuIconStyle
import id.codingserver.android.ui.theme.THINK_ROTATE_SECONDS
import id.codingserver.android.ui.theme.ThinkPrefs
import id.codingserver.android.ui.theme.ThinkRotate
import id.codingserver.android.ui.theme.ThinkStyle
import id.codingserver.android.ui.theme.pickThinkStyle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

// =====================================================================================
// Gaya animasi berpikir (1.27.0): Orbit, Gelombang, Konstelasi, Kata kunci mengalir, Gelembung pikiran
// (1.28.2: awan lebar berisi kalimat pikiran yang bergulir otomatis).
// "Jaringan neuron" ada di AgentLiveScenes.kt (NeuralScene). Semua di panggung gelap LiveFrameColors.STAGE.
// =====================================================================================

/** Ungu utama adegan (= aksen kelompok AI beranda); ikut aksen tema bila Warna ikon menu = Ikut tema. */
internal val ThinkPurple = Color(0xFFC58AF9)
private val ThinkPurpleLight = Color(0xFFE9D5FF)
private val ThinkPurpleDeep = Color(0xFF6B2FB3)
private val ThinkBlue = Color(0xFF8AB4F8)
private val ThinkGreen = Color(0xFF81C995)
private val ThinkOrange = Color(0xFFFDB16E)
private val ThinkPink = Color(0xFFF28B82)
private val RingColor = Color(0xFF2E3340)
private val ChipBg = Color(0xFF161922)
private val ChipBorder = Color(0xFF2A2F3A)
private val ChipText = Color(0xFFC9D1E0)
private val BubbleBox = Color(0xFF2C2140)
private val CloudFill = Color(0xFF221C30)
private const val TAU = (2 * PI).toFloat()

// ------------------------------------------------------------------ logika murni (diuji) ---------------

/** Bintang maksimal di gaya Konstelasi. */
const val MAX_STARS = 14

/** Satu bintang per catatan pikiran (thoughtNotes), minimal 1, maksimal [MAX_STARS]. */
fun starCount(notes: Int): Int = notes.coerceIn(1, MAX_STARS)

/**
 * Tata letak rasi bintang deterministik dari [seed] (id task): [MAX_STARS] titik di [-1,1]², saling berjauhan.
 * Hasil = pasangan (x, y) berurutan; bintang ke-i tersambung ke bintang sebelumnya yang terdekat ([constellationLinks]).
 */
fun constellationLayout(seed: Int): FloatArray {
    val rnd = kotlin.random.Random(seed)
    val out = FloatArray(MAX_STARS * 2)
    for (i in 0 until MAX_STARS) {
        var x = 0f; var y = 0f
        for (attempt in 0 until 60) {
            x = rnd.nextFloat() * 2f - 1f
            y = rnd.nextFloat() * 2f - 1f
            var ok = true
            for (j in 0 until i) {
                val dx = out[j * 2] - x; val dy = out[j * 2 + 1] - y
                if (dx * dx + dy * dy < 0.36f * 0.36f) { ok = false; break }
            }
            if (ok) break
        }
        out[i * 2] = x; out[i * 2 + 1] = y
    }
    return out
}

/** Induk tiap bintang (bintang sebelumnya yang terdekat); indeks 0 = -1. */
fun constellationLinks(layout: FloatArray): IntArray {
    val n = layout.size / 2
    return IntArray(n) { i ->
        if (i == 0) -1 else (0 until i).minBy { j ->
            val dx = layout[j * 2] - layout[i * 2]; val dy = layout[j * 2 + 1] - layout[i * 2 + 1]
            dx * dx + dy * dy
        }
    }
}

private val STOPWORDS: Set<String> = (
    // Indonesia
    "yang dengan untuk dari pada akan juga saya kita kami mereka adalah atau dan ini itu ada bisa sudah belum harus " +
    "perlu lalu kemudian karena jadi agar supaya sehingga tetapi tapi namun jika kalau bila maka saat ketika sebelum " +
    "sesudah setelah masih sangat lebih kurang hanya saja semua setiap beberapa banyak sedikit begitu seperti oleh " +
    "dalam antara tanpa sambil hingga sampai apakah bagaimana mengapa kenapa dimana mana kapan siapa berapa sini situ " +
    "sana nanti sekarang tadi dulu baru sendiri tersebut yaitu yakni mungkin tentu memang tidak bukan jangan mari " +
    "coba cara sebuah suatu para kepada terhadap tentang bahwa walau meskipun walaupun sebagai menjadi membuat " +
    "melakukan terlebih dahulu lagi punya pertama kedua ketiga berikutnya selanjutnya sebaiknya tampaknya sepertinya " +
    "baiklah oke oleh-oleh hmm nah dong sih kan deh agak cukup secara bagian sana-sini begini demikian langsung " +
    "dapat dilakukan perlunya diri pengguna user " +
    // Inggris
    "the this that with from have will would should could then than there their they them what when where which " +
    "while about into also just like some more most need needs want wants make sure does done been being were your here " +
    "only very each other because maybe let's lets okay first next think thinking now check actually since these " +
    "those still again after before might must using well know look looks seems going gonna wait alright right " +
    "but and for not are can has had was its it's i'll i'm we're let's thing things something anything everything " +
    "probably already really should've don't doesn't can't won't isn't"
    ).split(' ').filter { it.isNotBlank() }.toSet()

/** Berkas (main.py, src/AgentLiveView.kt) atau kata/identifier (parse_config, fooBar, run()). */
private val KEYWORD_TOKEN = Regex("""[\p{L}\p{N}_\-/]*[\p{L}\p{N}_]\.[A-Za-z][A-Za-z0-9]{0,5}(?![\p{L}\p{N}_])|[\p{L}_][\p{L}\p{N}_]*(\(\))?""")
private val CAMEL = Regex("""\p{Ll}\p{Lu}""")
private const val KEYWORD_SCAN_CHARS = 4000
private const val KEYWORD_KEEP = 40

/**
 * Kata kunci dari isi pikiran ASLI untuk gaya "Kata kunci mengalir": nama file, identifier (snake_case, camelCase,
 * fungsi()), dan kata ≥ 4 huruf yang bukan stopword umum Indonesia/Inggris. Urut kemunculan terakhir (terbaru di
 * akhir), tanpa duplikat (abaikan huruf besar/kecil), maksimal 40. Teks kosong → daftar kosong (tidak mengarang).
 */
fun thinkKeywords(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    val src = if (text.length > KEYWORD_SCAN_CHARS) text.substring(text.length - KEYWORD_SCAN_CHARS) else text
    val seen = LinkedHashMap<String, String>()
    for (m in KEYWORD_TOKEN.findAll(src)) {
        var tok = m.value
        val word: String? = when {
            '.' in tok -> {  // nama file / path
                tok = tok.trim('/', '-')
                if (tok.length > 28 && '/' in tok) tok = tok.substringAfterLast('/')
                tok.takeIf { it.length >= 4 && it.substringBeforeLast('.').let { n -> n.length >= 2 && n.any { c -> c.isLetter() } } }
            }
            tok.endsWith("()") -> tok.takeIf { it.length >= 4 }
            '_' in tok.trim('_') || CAMEL.containsMatchIn(tok) -> tok.takeIf { it.length >= 3 }
            else -> {
                val low = tok.lowercase()
                if (low.length >= 4 && low !in STOPWORDS && low.any { it.isLetter() }) {
                    // Akronim (API, JSON) tetap kapital; kata biasa huruf kecil.
                    if (tok.length <= 6 && tok.all { it.isUpperCase() || it.isDigit() }) tok else low
                } else null
            }
        }
        if (word != null) {
            val k = word.lowercase()
            seen.remove(k)  // muncul lagi → pindah ke akhir (paling baru)
            seen[k] = word
        }
    }
    val all = seen.values.toList()
    return if (all.size > KEYWORD_KEEP) all.subList(all.size - KEYWORD_KEEP, all.size) else all
}

// ------------------------------------------------------------------ jam animasi -------------------------

/**
 * Jam bersama adegan berpikir. [t] = detik sejak tampil, [flow] = waktu yang dipercepat saat stream aktif,
 * [energy] 0..1 = seberapa aktif teks pikiran bertambah (1 = token baru < 1,5 dtk lalu). Nilai disimpan di field
 * biasa; [frame] (state) berubah tiap frame sehingga hanya fase GAMBAR Canvas yang diulang (tanpa recomposition).
 */
@Stable
internal class ThinkClock(var t: Float, var energy: Float) {
    var flow = t
    var lastGrowNanos = 0L
    val frame = mutableLongStateOf(0L)
}

@Composable
internal fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
    }
}

@Composable
internal fun rememberThinkClock(textLen: Int, reduce: Boolean): ThinkClock {
    // Statis (Hapus animasi): pose tetap yang enak dilihat, energi sedang.
    val c = remember(reduce) { if (reduce) ThinkClock(0.6f, 0.5f) else ThinkClock(0f, 0f) }
    LaunchedEffect(textLen) { if (textLen > 0) c.lastGrowNanos = System.nanoTime() }
    if (!reduce) LaunchedEffect(c) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
            c.t += dt
            val active = c.lastGrowNanos != 0L && System.nanoTime() - c.lastGrowNanos < 1_500_000_000L
            c.energy += ((if (active) 1f else 0f) - c.energy) * min(1f, dt * 3f)
            c.flow += dt * (1f + 0.6f * c.energy)
            c.frame.longValue = now
        }
    }
    return c
}

/** Warna ungu utama: aksen tema (dijaga terbaca di panggung gelap) bila Ikut tema, selain itu #C58AF9. */
@Composable
internal fun thinkAccent(): Color {
    val style = LocalMenuIconStyle.current
    val primary = MaterialTheme.colorScheme.primary
    return remember(style, primary) {
        if (style == MenuIconStyle.THEMED) MenuColors.ensureContrast(primary, LiveFrameColors.STAGE, 3.0) else ThinkPurple
    }
}

/**
 * Gaya yang tampil sekarang. Tiap tugas / tiap langkah: murni dari id + nomor langkah (stabil saat recomposition &
 * rotasi layar). Tiap 10 dtk: bergiliran berurutan mulai dari gaya hash id.
 */
@Composable
internal fun rememberThinkStyle(prefs: ThinkPrefs, key: String, step: Int): ThinkStyle {
    var tick by remember(key) { mutableIntStateOf(0) }
    if (prefs.style == ThinkStyle.AUTO && prefs.rotate == ThinkRotate.EVERY_10S) {
        LaunchedEffect(key) { while (true) { delay(THINK_ROTATE_SECONDS * 1000L); tick++ } }
    }
    return pickThinkStyle(prefs, key, step, tick)
}

/** Area animasi atas layar berpikir; berganti gaya dengan crossfade halus. */
@Composable
fun ThinkAnimation(style: ThinkStyle, text: String, notes: Int, key: String, modifier: Modifier) {
    val reduce = rememberReduceMotion()
    val accent = thinkAccent()
    val clock = rememberThinkClock(text.length, reduce)
    Crossfade(style, modifier, animationSpec = tween(if (reduce) 0 else 700), label = "thinkStyle") { s ->
        val m = Modifier.fillMaxSize()
        when (s) {
            ThinkStyle.AUTO, ThinkStyle.NEURAL -> NeuralScene(m)
            ThinkStyle.ORBIT -> OrbitScene(clock, accent, m)
            ThinkStyle.WAVE -> WaveScene(clock, accent, m)
            ThinkStyle.CONSTELLATION -> ConstellationScene(clock, accent, notes, key, reduce, m)
            ThinkStyle.KEYWORDS -> KeywordScene(clock, accent, text, reduce, m)
            ThinkStyle.BUBBLE -> BubbleScene(clock, accent, text, reduce, m)
        }
    }
}

// ------------------------------------------------------------------ 2. Orbit ---------------------------

private val RING_DIAM_DP = floatArrayOf(120f, 190f, 260f)
private val RING_PERIOD = floatArrayOf(6f, 10f, 16f)
private val RING_DIR = floatArrayOf(1f, -1f, 1f)
private val RING_PARTICLE = arrayOf(ThinkBlue, ThinkGreen, ThinkOrange)

@Composable
private fun OrbitScene(c: ThinkClock, accent: Color, modifier: Modifier) {
    val density = LocalDensity.current
    val dash = remember(density) {
        with(density) { Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))) }
    }
    val light = remember(accent) { if (accent == ThinkPurple) ThinkPurpleLight else MenuColors.mix(accent, Color.White, 0.6f) }
    val deep = remember(accent) { if (accent == ThinkPurple) ThinkPurpleDeep else MenuColors.mix(accent, Color.Black, 0.45f) }
    Canvas(modifier) {
        c.frame.longValue  // berlangganan frame (hanya menggambar ulang)
        val center = Offset(size.width / 2, size.height / 2)
        val scale = min(1f, (size.minDimension - 8.dp.toPx()) / 260.dp.toPx())
        val pulse = 0.975f + 0.125f * sin(TAU * c.t / 1.6f)  // 0.85 ↔ 1.1 tiap 1,6 dtk
        val coreR = 22.dp.toPx() * scale * pulse
        val glowR = coreR * (2.4f + 0.4f * c.energy)
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.38f + 0.2f * c.energy), Color.Transparent), center, glowR),
                   glowR, center)
        for (i in 0 until 3) {
            val r = RING_DIAM_DP[i] / 2f * density.density * scale
            val ang = RING_DIR[i] * c.flow / RING_PERIOD[i] * 360f
            rotate(ang, center) { drawCircle(RingColor, r, center, style = dash) }
            val a = (ang + i * 120f) / 180f * PI.toFloat()
            val p = Offset(center.x + cos(a) * r, center.y + sin(a) * r)
            val col = RING_PARTICLE[i]
            val pg = 9.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.6f), col.copy(alpha = 0f)), p, pg), pg, p)
            drawCircle(col, 3.2.dp.toPx(), p)
        }
        drawCircle(Brush.radialGradient(listOf(light, accent, deep), Offset(center.x - coreR * 0.35f, center.y - coreR * 0.35f),
                                        coreR * 1.5f), coreR, center)
    }
}

// ------------------------------------------------------------------ 3. Gelombang -----------------------

private const val WAVE_BARS = 26
private val WAVE_DUR = FloatArray(WAVE_BARS) { i -> 0.55f + 0.55f * ((i * 37) % 11) / 10f }
private val WAVE_PHASE = FloatArray(WAVE_BARS) { i -> (i * 1.37f) % TAU }

@Composable
private fun WaveScene(c: ThinkClock, accent: Color, modifier: Modifier) {
    Canvas(modifier) {
        c.frame.longValue
        val barW = 6.dp.toPx()
        val gap = ((size.width * 0.86f - WAVE_BARS * barW) / (WAVE_BARS - 1)).coerceIn(2.dp.toPx(), 8.dp.toPx())
        val total = WAVE_BARS * barW + (WAVE_BARS - 1) * gap
        val x0 = (size.width - total) / 2
        val cy = size.height / 2
        val maxH = size.height * 0.78f
        // Stream aktif → amplitudo besar; tanpa token baru > 1,5 dtk → tenang (0.15 ↔ ±0.3).
        val hi = 0.3f + 0.7f * c.energy
        for (i in 0 until WAVE_BARS) {
            val osc = 0.5f + 0.5f * sin(TAU * c.t / WAVE_DUR[i] + WAVE_PHASE[i])
            val envelope = 0.7f + 0.3f * sin(PI.toFloat() * (i + 0.5f) / WAVE_BARS)
            val h = maxH * (0.15f + (hi - 0.15f) * osc) * envelope
            drawRoundRect(if (i % 2 == 0) accent else ThinkBlue, Offset(x0 + i * (barW + gap), cy - h / 2), Size(barW, h),
                          CornerRadius(barW / 2))
        }
    }
}

// ------------------------------------------------------------------ 4. Konstelasi ----------------------

private val STAR_COLORS = arrayOf(ThinkBlue, ThinkGreen, ThinkOrange, ThinkPurple, ThinkPink)

@Composable
private fun ConstellationScene(c: ThinkClock, accent: Color, notes: Int, key: String, reduce: Boolean, modifier: Modifier) {
    val layout = remember(key) { constellationLayout(key.hashCode()) }
    val links = remember(layout) { constellationLinks(layout) }
    val births = remember(key) { FloatArray(MAX_STARS) { -1f } }
    val n = starCount(notes)
    SideEffect {
        // Bintang baru muncul bergiliran (jarak ≥ 0,35 dtk) saat catatan pikiran bertambah.
        var prev = -10f
        for (i in 0 until n) {
            if (births[i] < 0f) births[i] = if (reduce) -100f else maxOf(c.t, prev + 0.35f)
            prev = births[i]
        }
        for (i in n until MAX_STARS) births[i] = -1f  // isi pikiran baru lebih pendek → bintang lebih sedikit lagi
    }
    Canvas(modifier) {
        c.frame.longValue
        val cx = size.width / 2; val cy = size.height / 2
        val sx = size.width * 0.42f; val sy = size.height * 0.40f
        val lineW = 1.2.dp.toPx()
        for (i in 1 until n) {
            if (births[i] < 0f) continue
            val prog = ((c.t - births[i]) / 0.9f).coerceIn(0f, 1f)  // garis "digambar" bertahap
            if (prog <= 0f) continue
            val p = links[i]
            val a = Offset(cx + layout[p * 2] * sx, cy + layout[p * 2 + 1] * sy)
            val b = Offset(cx + layout[i * 2] * sx, cy + layout[i * 2 + 1] * sy)
            val end = Offset(a.x + (b.x - a.x) * prog, a.y + (b.y - a.y) * prog)
            drawLine(starColor(p, accent).copy(alpha = 0.45f), a, end, lineW)
            if (prog < 1f) drawCircle(Color.White.copy(alpha = 0.8f), 1.8.dp.toPx(), end)
        }
        for (i in 0 until n) {
            if (births[i] < 0f) continue
            val pop = ((c.t - births[i] - 0.6f) / 0.4f).coerceIn(0f, 1f).let { if (i == 0) ((c.t - births[i]) / 0.4f).coerceIn(0f, 1f) else it }
            if (pop <= 0f) continue
            val tw = 0.65f + 0.35f * sin(c.t * 2.3f + i * 1.9f)
            val p = Offset(cx + layout[i * 2] * sx, cy + layout[i * 2 + 1] * sy)
            val col = starColor(i, accent)
            val gr = 11.dp.toPx() * pop
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.4f * tw), col.copy(alpha = 0f)), p, gr), gr, p)
            drawCircle(col.copy(alpha = 0.6f + 0.4f * tw), 2.8.dp.toPx() * (0.7f + 0.3f * tw) * pop, p)
        }
    }
}

private fun starColor(i: Int, accent: Color): Color = STAR_COLORS[i % STAR_COLORS.size].let { if (it == ThinkPurple) accent else it }

// ------------------------------------------------------------------ 5. Kata kunci mengalir -------------

private const val KW_SLOTS = 6
private const val KW_LANES = 6
private const val KW_LIFE = 5f

@Composable
private fun KeywordScene(c: ThinkClock, accent: Color, text: String, reduce: Boolean, modifier: Modifier) {
    val kw = remember(text) { thinkKeywords(text) }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = remember { TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = ChipText) }
    val cache = remember { HashMap<String, TextLayoutResult>() }
    // Kata & jalur tiap slot dikunci per siklus (tidak berganti di tengah naik walau daftar kata bertambah).
    val slotCycle = remember { IntArray(KW_SLOTS) { -1 } }
    val slotWord = remember { arrayOfNulls<String>(KW_SLOTS) }
    val slotLane = remember { IntArray(KW_SLOTS) }
    val picked = remember { IntArray(1) }
    Canvas(modifier) {
        c.frame.longValue
        if (kw.isEmpty()) { // belum ada isi pikiran: titik berdenyut saja (tanpa kata karangan)
            pulsingDots(c.t, Offset(size.width / 2, size.height / 2), accent)
            return@Canvas
        }
        fun layoutOf(w: String): TextLayoutResult {
            cache[w]?.let { return it }
            if (cache.size > 64) cache.clear()
            return measurer.measure(w, style).also { cache[w] = it }
        }
        val padX = 8.dp.toPx(); val padY = 4.dp.toPx()
        val corner = CornerRadius(8.dp.toPx())
        val border = Stroke(1.dp.toPx())
        fun chip(word: String, lane: Int, ph: Float, alpha: Float) {
            val tl = layoutOf(word)
            val w = tl.size.width + padX * 2; val h = tl.size.height + padY * 2
            val laneX = size.width * (0.14f + 0.72f * lane / (KW_LANES - 1))
            val x = (laneX - w / 2).coerceIn(4.dp.toPx(), (size.width - w - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()))
            val y = size.height - h - ph * (size.height - h)
            drawRoundRect(ChipBg, Offset(x, y), Size(w, h), corner, alpha = alpha)
            drawRoundRect(ChipBorder, Offset(x, y), Size(w, h), corner, style = border, alpha = alpha)
            drawText(tl, topLeft = Offset(x + padX, y + padY), alpha = alpha)
        }
        if (reduce) { // statis: beberapa kata terbaru di ketinggian berbeda
            val k = min(kw.size, 5)
            for (j in 0 until k) chip(kw[kw.size - 1 - j], (j * 5) % KW_LANES, 0.1f + 0.17f * j, 1f)
            return@Canvas
        }
        val recent = min(kw.size, 12)
        for (s in 0 until KW_SLOTS) {
            val u = c.t - s * KW_LIFE / KW_SLOTS
            if (u < 0f) continue
            val cycle = floor(u / KW_LIFE).toInt()
            val ph = u / KW_LIFE - cycle
            if (slotCycle[s] != cycle) {
                slotCycle[s] = cycle
                val n = picked[0]++
                slotWord[s] = kw[kw.size - 1 - (n % recent)]
                slotLane[s] = (n * 5) % KW_LANES  // langkah 5 (koprima dgn 6) → chip berurutan tidak sejalur
            }
            val word = slotWord[s] ?: continue
            val alpha = min(1f, ph / 0.1f) * min(1f, (1f - ph) / 0.3f)
            chip(word, slotLane[s], ph, alpha.coerceIn(0f, 1f))
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.pulsingDots(t: Float, center: Offset, accent: Color) {
    val cols = arrayOf(accent, ThinkBlue, ThinkGreen)
    val gap = 18.dp.toPx()
    for (k in 0 until 3) {
        val v = 0.5f + 0.5f * sin(TAU * (t / 1.2f - k / 3f))
        drawCircle(cols[k].copy(alpha = 0.4f + 0.6f * v), 5.dp.toPx() * (0.7f + 0.5f * v),
                   Offset(center.x + (k - 1) * gap, center.y))
    }
}

// ------------------------------------------------------------------ 6. Gelembung pikiran ---------------

/** Panjang maksimal "kalimat yang sedang dipikirkan" di dalam awan (karakter, setelah dibersihkan). */
const val BUBBLE_MAX_CHARS = 300
private const val BUBBLE_SCAN_CHARS = 2000   // hanya ekor teks ini yang dibersihkan (hemat untuk pikiran panjang)
private const val BUBBLE_SCAN_STEP = 500     // awal jendela pindai digeser per 500 karakter → potongan stabil
private const val BUBBLE_CUT_STEP = 60       // potongan tanpa batas kalimat bergeser per 60 karakter → jarang reflow
private val MD_FENCE = Regex("""^\s*(```|~~~).*$""")
private val MD_LINE_PREFIX = Regex("""^\s*(?:#{1,6}(?:\s+|$)|>\s*|[-*+•]\s+|\d{1,3}[.)]\s+|\[[ xX]]\s+)+""")
private val MD_LINK = Regex("""\[([^\]\n]+)]\([^)\s]*\)""")
private val MD_EMPH = Regex("""\*\*|`+|(?<=\S)\*|\*(?=\S)""")
private val MULTI_SPACE = Regex("""\s+""")
private val SENTENCE_GAP = Regex("""(?<=[.!?…:;])\s+(?=\S)""")

/**
 * Bersihkan isi pikiran untuk gelembung: buang pagar kode, heading/kutipan/penanda daftar (`-`, `1.`, `[ ]`),
 * tebal/miring/backtick, link markdown → teksnya; baris digabung jadi satu aliran kalimat (". " bila baris tidak
 * berakhir tanda baca), spasi berlebih dirapatkan.
 */
fun cleanThought(text: String): String {
    val sb = StringBuilder()
    for (line in text.split('\n')) {
        if (MD_FENCE.matches(line)) continue
        var l = MD_LINE_PREFIX.replaceFirst(line, "")
        l = MD_LINK.replace(l, "$1")
        l = MD_EMPH.replace(l, "")
        l = MULTI_SPACE.replace(l, " ").trim()
        if (l.isEmpty()) continue
        if (sb.isNotEmpty()) sb.append(if (sb.last() in ".!?…:;,") " " else ". ")
        sb.append(l)
    }
    return sb.toString()
}

/**
 * "Kalimat yang sedang dipikirkan" untuk gaya Gelembung pikiran: ekor isi pikiran ASLI yang sudah dibersihkan
 * ([cleanThought]), maksimal [maxChars]. Dipotong di awal kalimat bila bisa; bila tidak (satu kalimat sangat panjang)
 * dipotong di awal kata dengan awalan "…". Titik potong sengaja "melompat" (awal kalimat / kelipatan 60 karakter)
 * agar teks di awan tidak di-reflow tiap token. Teks kosong → "" (awan menampilkan titik berdenyut).
 */
fun bubbleThought(text: String, maxChars: Int = BUBBLE_MAX_CHARS): String {
    if (text.isBlank()) return ""
    val from = if (text.length > BUBBLE_SCAN_CHARS) (text.length - BUBBLE_SCAN_CHARS) / BUBBLE_SCAN_STEP * BUBBLE_SCAN_STEP else 0
    val clean = cleanThought(if (from > 0) text.substring(from) else text)
    if (clean.length <= maxChars) return clean
    val minStart = clean.length - maxChars
    var m = SENTENCE_GAP.find(clean, (minStart - 1).coerceAtLeast(0))
    while (m != null && m.range.last + 1 < minStart) m = m.next()
    if (m != null && clean.length - (m.range.last + 1) >= maxChars / 3) return clean.substring(m.range.last + 1)
    // Tanpa awal kalimat yang pas: potong di kelipatan BUBBLE_CUT_STEP lalu maju ke awal kata berikutnya.
    val cut = (minStart + BUBBLE_CUT_STEP - 1) / BUBBLE_CUT_STEP * BUBBLE_CUT_STEP
    val sp = clean.indexOf(' ', cut - 1)
    val start = if (sp in 0 until clean.length - 1) sp + 1 else cut
    return "…" + clean.substring(start.coerceAtMost(clean.length))
}

/** Status teleprompter awan: field biasa yang diperbarui di fase gambar (tanpa recomposition per frame). */
private class BubbleTele {
    var text: String? = null
    var width = -1
    var style: TextStyle? = null
    var layout: TextLayoutResult? = null
    var scroll = 0f
    var lastT = -1f
    var fadeKey = Float.NaN
    var fadeTop: Brush? = null
    var fadeBottom: Brush? = null
}

/**
 * Awan lebar (±90% panggung) berisi kalimat pikiran terkini yang bergulir sendiri seperti teleprompter: teks baru
 * muncul di bawah dan gulungan menyusul pelan; berhenti di akhir saat stream berhenti; pendek → diam di tengah.
 */
@Composable
private fun BubbleScene(c: ThinkClock, accent: Color, text: String, reduce: Boolean, modifier: Modifier) {
    val thought = remember(text) { bubbleThought(text) }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val fill = remember(accent) { MenuColors.mix(CloudFill, accent, 0.10f) }
    val ink = remember(accent, fill) { MenuColors.ensureContrast(MenuColors.mix(accent, Color.White, 0.82f), fill, 4.5) }
    val tele = remember { BubbleTele() }
    BoxWithConstraints(modifier) {
        val compact = maxHeight < 200.dp  // pratinjau Pengaturan (150 dp)
        val robot = if (compact) 30.dp else 40.dp
        val robotPad = if (compact) 8.dp else 12.dp
        val style = remember(compact, ink) {
            TextStyle(fontFamily = LiveFont, fontSize = if (compact) 12.sp else 15.sp,
                      lineHeight = if (compact) 16.sp else 21.sp, color = ink)
        }
        Canvas(Modifier.fillMaxSize()) {
            c.frame.longValue  // berlangganan frame (hanya menggambar ulang)
            val sw = size.width; val sh = size.height
            val sc = (sh / 250.dp.toPx()).coerceIn(0.55f, 1.2f)
            fun bob(phase: Float) = sin(TAU * (c.t / 3.2f + phase)) * 3.dp.toPx() * sc
            val robotPx = robot.toPx(); val padPx = robotPad.toPx()
            // --- geometri awan (tanpa ayunan; ayunan lewat translate agar kuas fade bisa di-cache)
            val left = sw * 0.05f; val w = sw * 0.90f
            val bodyTop = sh * 0.14f; val bodyH = sh * 0.46f; val bodyBottom = bodyTop + bodyH
            val r = bodyH * 0.34f; val r2 = r * 0.6f
            // --- dua gelembung kecil dari robot (kiri bawah) ke awan
            val ox = padPx + robotPx * 0.9f; val oy = sh - padPx - robotPx
            val tx0 = left + w * 0.14f; val ty0 = bodyBottom + r2 * 0.3f
            drawCircle(fill, 4.dp.toPx() * sc, Offset(ox + (tx0 - ox) * 0.3f, oy + (ty0 - oy) * 0.3f + bob(0f)))
            drawCircle(fill, 7.dp.toPx() * sc, Offset(ox + (tx0 - ox) * 0.68f, oy + (ty0 - oy) * 0.68f + bob(0.15f)))
            // --- teks: ukur ulang hanya saat potongan kalimat / lebar / gaya berubah
            val padX = w * 0.08f
            val tx = left + padX; val tw = w - padX * 2
            val ty = bodyTop + bodyH * 0.10f; val th = bodyH * 0.80f
            val twI = tw.toInt().coerceAtLeast(1)
            if (thought.isEmpty()) {
                tele.text = null; tele.layout = null
            } else if (tele.text != thought || tele.width != twI || tele.style !== style) {
                val old = tele.layout; val oldText = tele.text
                val nl = measurer.measure(thought, style, constraints = Constraints(maxWidth = twI))
                if (old != null && oldText != null && tele.width == twI && tele.style === style && !reduce) {
                    // Awal potongan maju (kalimat lama dibuang): geser gulungan agar teks yang terlihat tidak melompat.
                    val k = oldText.indexOf(thought.removePrefix("…").take(24))
                    if (k > 0) tele.scroll -= old.getLineTop(old.getLineForOffset(k))
                } else {
                    tele.scroll = maxOf(0f, nl.size.height - th)  // tampil pertama: langsung di akhir
                }
                tele.layout = nl; tele.text = thought; tele.width = twI; tele.style = style
            }
            val dt = if (tele.lastT < 0f) 0f else (c.t - tele.lastT).coerceIn(0f, 0.1f)
            tele.lastT = c.t
            val lay = tele.layout
            val content = lay?.size?.height?.toFloat() ?: 0f
            val target = maxOf(0f, content - th)
            if (lay == null || content <= th) tele.scroll = 0f
            else if (reduce) tele.scroll = target
            else {
                val diff = target - tele.scroll
                val step = (abs(diff) * 1.8f).coerceIn(14.dp.toPx() * sc, 160.dp.toPx()) * dt
                tele.scroll = if (abs(diff) <= step) target else tele.scroll + sign(diff) * step
            }
            translate(0f, bob(0.3f)) {
                // badan awan: pil lebar + tonjolan di atas & bawah
                for (k in 0 until 4) {
                    val rad = r * (if (k % 2 == 0) 1f else 0.82f)
                    drawCircle(fill, rad, Offset(left + w * (0.16f + 0.22f * k), bodyTop + rad * 0.45f))
                }
                for (k in 0 until 3) drawCircle(fill, r2, Offset(left + w * (0.3f + 0.25f * k), bodyBottom - r2 * 0.45f))
                drawRoundRect(fill, Offset(left, bodyTop), Size(w, bodyH), CornerRadius(bodyH * 0.45f))
                if (lay == null) {
                    pulsingDots(c.t, Offset(left + w / 2, bodyTop + bodyH / 2), accent)
                    return@translate
                }
                val fits = content <= th
                val x = if (lay.lineCount == 1) tx + (tw - lay.getLineRight(0)) / 2 else tx
                val y = if (fits) ty + (th - content) / 2 else ty - tele.scroll
                clipRect(tx - 2f, ty, tx + tw + 2f, ty + th) {
                    drawText(lay, topLeft = Offset(x, y))
                    if (!reduce && c.energy > 0.15f) { // titik "masih menulis" di ujung kalimat
                        val last = lay.lineCount - 1
                        val cy = y + (lay.getLineTop(last) + lay.getLineBottom(last)) / 2
                        val cx = x + lay.getLineRight(last) + 5.dp.toPx() * sc
                        val blink = 0.5f + 0.5f * sin(TAU * c.t / 0.9f)
                        drawCircle(accent.copy(alpha = c.energy * (0.35f + 0.65f * blink)), 2.6.dp.toPx() * sc,
                                   Offset(cx.coerceAtMost(tx + tw), cy))
                    }
                }
                if (!fits) {
                    // tepi atas/bawah memudar ke warna awan (kuas di-cache per geometri)
                    val fadeH = style.lineHeight.toPx() * 0.9f
                    val key = ty * 31f + th * 7f + fadeH + fill.hashCode()
                    if (tele.fadeKey != key) {
                        tele.fadeKey = key
                        tele.fadeTop = Brush.verticalGradient(listOf(fill, fill.copy(alpha = 0f)), ty, ty + fadeH)
                        tele.fadeBottom = Brush.verticalGradient(listOf(fill.copy(alpha = 0f), fill), ty + th - fadeH, ty + th)
                    }
                    if (tele.scroll > 1f) drawRect(tele.fadeTop!!, Offset(tx - 2f, ty), Size(tw + 4f, fadeH))
                    if (tele.scroll < target - 1f) drawRect(tele.fadeBottom!!, Offset(tx - 2f, ty + th - fadeH), Size(tw + 4f, fadeH))
                }
            }
        }
        Box(Modifier.align(Alignment.BottomStart).padding(robotPad).size(robot).clip(RoundedCornerShape(robot * 0.3f))
            .background(BubbleBox), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.SmartToy, null, tint = accent, modifier = Modifier.size(robot * 0.6f))
        }
    }
}
