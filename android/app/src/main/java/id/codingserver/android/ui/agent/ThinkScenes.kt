package id.codingserver.android.ui.agent

import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

// =====================================================================================
// Gaya animasi berpikir (1.27.0): Orbit, Gelombang, Konstelasi, Kata kunci mengalir, Gelembung pikiran.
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
            ThinkStyle.BUBBLE -> BubbleScene(clock, accent, m)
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

@Composable
private fun BubbleScene(c: ThinkClock, accent: Color, modifier: Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            c.frame.longValue
            val boxS = 52.dp.toPx(); val m = 18.dp.toPx()
            val robotTop = size.height - m - boxS
            val robotRight = m + boxS
            fun bob(phase: Float) = sin(TAU * (c.t / 3f + phase)) * 4.dp.toPx()
            drawCircle(BubbleBox, 5.dp.toPx(), Offset(robotRight + 8.dp.toPx(), robotTop - 4.dp.toPx() + bob(0f)))
            drawCircle(BubbleBox, 9.dp.toPx(), Offset(robotRight + 26.dp.toPx(), robotTop - 24.dp.toPx() + bob(0.15f)))
            // awan besar
            val left = robotRight + 36.dp.toPx()
            val w = min(210.dp.toPx(), size.width - left - 16.dp.toPx()).coerceAtLeast(90.dp.toPx())
            val h = 74.dp.toPx()
            val top = (robotTop - 34.dp.toPx() - h).coerceAtLeast(26.dp.toPx()) + bob(0.3f)
            drawRoundRect(CloudFill, Offset(left, top), Size(w, h), CornerRadius(h / 2))
            for (k in 0 until 3) {
                val r = h * (0.36f + 0.06f * (k % 2))
                drawCircle(CloudFill, r, Offset(left + w * (0.28f + 0.22f * k), top + h * 0.22f))
            }
            pulsingDots(c.t, Offset(left + w / 2, top + h * 0.55f), accent)
        }
        Box(Modifier.align(Alignment.BottomStart).padding(18.dp).size(52.dp).clip(RoundedCornerShape(14.dp))
            .background(BubbleBox), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.SmartToy, null, tint = accent, modifier = Modifier.size(30.dp))
        }
    }
}
