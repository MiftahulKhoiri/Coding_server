package id.codingserver.android.ui.agent

import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

// =====================================================================================
// Gaya animasi berpikir: Orbit, Gelombang, Konstelasi, Kata kunci mengalir, Gelembung pikiran. "Karakter hidup" ada
// di ThinkCharacter.kt, "Jaringan neuron" di AgentLiveScenes.kt. Semua digerakkan ThinkLife (impuls dari teks nyata,
// napas, derau) dan tampil di panggung gelap LiveFrameColors.STAGE.
// =====================================================================================

/** Ungu utama adegan (= aksen kelompok AI beranda); ikut aksen tema bila Warna ikon menu = Ikut tema. */
internal val ThinkPurple = Color(0xFFC58AF9)
private val ThinkPurpleLight = Color(0xFFE9D5FF)
private val ThinkPurpleDeep = Color(0xFF6B2FB3)
private val ThinkBlue = Color(0xFF8AB4F8)
private val ThinkGreen = Color(0xFF81C995)
private val ThinkOrange = Color(0xFFFDB16E)
private val ThinkPink = Color(0xFFF28B82)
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

/**
 * Isi pikiran tanpa kata terakhir yang mungkin masih setengah jadi ("memba…"), agar hanya kata utuh yang tampil
 * di panggung. Tanpa spasi sama sekali → "".
 */
fun completeWords(text: String): String {
    var i = text.length
    while (i > 0 && !text[i - 1].isWhitespace()) i--
    return text.substring(0, i)
}

// ------------------------------------------------------------------ jam animasi -------------------------

/**
 * Jam bersama adegan berpikir; keadaan "hidup" (napas, impuls, lirikan, kantuk) ada di [life]. Nilai disimpan di
 * field biasa; [frame] (state) berubah tiap frame sehingga hanya fase GAMBAR Canvas yang diulang (tanpa recomposition).
 */
@Stable
internal class ThinkClock(val life: ThinkLife) {
    val t: Float get() = life.t
    val energy: Float get() = life.energy
    val frame = mutableLongStateOf(0L)
    /** false saat adegan tergulung keluar layar (pratinjau Pengaturan): jam berhenti. */
    var visible by mutableStateOf(true)
}

@Composable
internal fun rememberReduceMotion(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
            .getOrDefault(false)
    }
}

/** Majukan [c] tiap frame selama terlihat. */
@Composable
internal fun RunThinkClock(c: ThinkClock, reduce: Boolean) {
    if (reduce || !c.visible) return
    LaunchedEffect(c) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            c.life.advance(((now - last) / 1e9f).coerceIn(0f, 0.1f))
            last = now
            c.frame.longValue = now
        }
    }
}

/** Jam yang bereaksi pada [text]: hanya bagian yang benar-benar baru yang memicu impuls (lihat [thoughtDelta]). */
@Composable
internal fun rememberThinkClock(text: String, key: String, reduce: Boolean): ThinkClock {
    // Statis (Hapus animasi): pose tetap yang enak dilihat, energi sedang.
    val c = remember(key, reduce) { ThinkClock(ThinkLife(key.hashCode()).also { if (reduce) it.settle() }) }
    val seen = remember(c) { arrayOf("") }
    if (!reduce) LaunchedEffect(c, text) {
        val prev = seen[0]
        seen[0] = text
        val fresh = isNewThought(prev, text)
        if (fresh) c.life.newThought()
        val delta = thoughtDelta(prev, text)
        c.life.feed(delta.count { !it.isWhitespace() }, sentenceEnds(if (fresh) "" else prev, delta))
    }
    RunThinkClock(c, reduce)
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
    val clock = rememberThinkClock(text, key, reduce)
    val area = modifier.clipToBounds().onGloballyPositioned { clock.visible = !it.boundsInWindow().isEmpty }
    Crossfade(style, area, animationSpec = tween(if (reduce) 0 else 700), label = "thinkStyle") { s ->
        val m = Modifier.fillMaxSize()
        when (s) {
            ThinkStyle.AUTO, ThinkStyle.CHARACTER -> CharacterScene(clock, accent, text, reduce, m)
            ThinkStyle.NEURAL -> NeuralScene(clock, reduce, m)
            ThinkStyle.ORBIT -> OrbitScene(clock, accent, m)
            ThinkStyle.WAVE -> WaveScene(clock, accent, m)
            ThinkStyle.CONSTELLATION -> ConstellationScene(clock, accent, notes, key, reduce, m)
            ThinkStyle.KEYWORDS -> KeywordScene(clock, accent, text, reduce, m)
            ThinkStyle.BUBBLE -> BubbleScene(clock, accent, text, reduce, m)
        }
    }
}

// ------------------------------------------------------------------ alat gambar bersama ------------------

private const val GLOW_R = 64f

/** Cahaya lembut satu warna: kuas gradien dibuat sekali lalu digeser/diskalakan (tanpa alokasi kuas per frame). */
internal class Glow(color: Color) {
    val brush = Brush.radialGradient(0f to color, 0.22f to color.copy(alpha = 0.48f), 0.5f to color.copy(alpha = 0.15f),
                                     0.78f to color.copy(alpha = 0.035f), 1f to color.copy(alpha = 0f),
                                     center = Offset.Zero, radius = GLOW_R)
}

internal fun DrawScope.glow(g: Glow, x: Float, y: Float, r: Float, alpha: Float) {
    if (alpha <= 0.004f || r <= 0.3f) return
    withTransform({ translate(x, y); scale(r / GLOW_R, r / GLOW_R, Offset.Zero) }) {
        drawCircle(g.brush, GLOW_R, Offset.Zero, alpha = alpha.coerceAtMost(1f))
    }
}

/** Selisih waktu jam sejak gambar terakhir (tiap adegan punya simulasi sendiri di fase gambar). */
private class SceneTimer {
    private var last = -1f
    fun tick(t: Float): Float { val d = if (last < 0f) 0f else (t - last).coerceIn(0f, 0.1f); last = t; return d }
}

internal val THINK_TEXT = Color(0xFFD5DBEA)

/** Belum ada isi pikiran: tiga titik melompat bergiliran dengan irama tak teratur (tanpa kata karangan). */
private fun DrawScope.waitingDots(life: ThinkLife, center: Offset, accent: Color) {
    val gap = 19.dp.toPx(); val r = 5.dp.toPx()
    val phase = life.t / 1.7f + 0.22f * lifeDrift(life.t * 0.5f, life.seed + 90)
    for (k in 0 until 3) {
        val c = phase - k * 0.14f
        val i = floor(c); val f = c - i
        val u = f / 0.42f
        val height = (0.55f + 0.6f * hash01(life.seed + 91, i.toInt())) * (1f - 0.6f * life.drowsy)
        val up = if (u < 1f) sin(PI.toFloat() * u) else 0f
        val land = if (u in 1f..1.35f) sin(PI.toFloat() * (u - 1f) / 0.35f) else 0f  // memipih saat mendarat
        val w = r * (1f + 0.32f * land - 0.10f * up); val h = r * (1f - 0.32f * land + 0.12f * up)
        val x = center.x + (k - 1) * gap; val y = center.y + r - h - up * height * 15.dp.toPx()
        drawOval(if (k == 0) accent else if (k == 1) ThinkBlue else ThinkGreen, Offset(x - w, y - h), Size(w * 2, h * 2),
                 alpha = 0.5f + 0.5f * up)
    }
}

// ------------------------------------------------------------------ 2. Orbit ---------------------------

private const val RINGS = 3
private const val SATS = 7
private const val COMET = 18
private val RING_R = floatArrayOf(58f, 90f, 124f)
private val RING_FLAT = floatArrayOf(0.46f, 0.40f, 0.36f)      // kemiringan bidang orbit (cos inklinasi)
private val RING_NODE = floatArrayOf(-30f, 33f, -10f)           // arah kemiringan (derajat)
private val RING_SPIN = floatArrayOf(1f, -1f, 1f)
private val RING_SECS = floatArrayOf(4.6f, 7.4f, 11.5f)
private val SAT_RING = intArrayOf(0, 1, 1, 2, 2, 2, 0)
private val SAT_SIZE = floatArrayOf(4.2f, 5f, 2.6f, 5.6f, 3.2f, 2.2f, 2.2f)

private class OrbitSim(private val seed: Int) {
    val timer = SceneTimer()
    val angle = FloatArray(SATS) { TAU * (hash01(seed + 5, SAT_RING[it]) + it * 0.37f) }
    val speed = FloatArray(SATS) { 1.2f }
    val shock = FloatArray(3) { 9f }       // umur gelombang kejut dari inti
    private var nextShock = 0
    private var ahas = -1

    fun step(life: ThinkLife) {
        val dt = timer.tick(life.t)
        if (ahas < 0) ahas = life.ahas
        if (ahas != life.ahas) { ahas = life.ahas; shock[nextShock] = 0f; nextShock = (nextShock + 1) % shock.size }
        for (k in shock.indices) shock[k] += dt
        for (i in 0 until SATS) {
            val r = SAT_RING[i]
            // Lonjong: lebih cepat di satu sisi; laju tiap satelit juga naik-turun sendiri dan terdorong impuls.
            val want = (0.62f + 0.75f * life.energy - 0.3f * life.drowsy + 1.5f * life.pulse) *
                (1f + 0.34f * cos(angle[i] + r)) * (1f + 0.3f * lifeDrift(life.t * 0.45f, seed + 20 + i))
            speed[i] += (want - speed[i]) * approach(dt, 3f)
            angle[i] += RING_SPIN[r] * speed[i] * TAU / RING_SECS[r] * dt
        }
    }
}

@Composable
private fun OrbitScene(c: ThinkClock, accent: Color, modifier: Modifier) {
    val sim = remember(c) { OrbitSim(c.life.seed) }
    val light = remember(accent) { if (accent == ThinkPurple) ThinkPurpleLight else MenuColors.mix(accent, Color.White, 0.6f) }
    val deep = remember(accent) { if (accent == ThinkPurple) ThinkPurpleDeep else MenuColors.mix(accent, Color.Black, 0.45f) }
    val sphere = remember(accent) {
        Brush.radialGradient(0f to light, 0.45f to accent, 1f to deep, center = Offset(-9f, -11f), radius = 44f)
    }
    val aura = remember(accent) { Glow(accent) }
    val inner = remember(accent) { arrayOf(Glow(Color.White), Glow(ThinkBlue), Glow(light)) }
    val cols = remember(accent) { arrayOf(ThinkBlue, ThinkGreen, accent, ThinkOrange, ThinkBlue, ThinkPink, ThinkGreen) }
    val glows = remember(cols) { Array(SATS) { Glow(cols[it]) } }
    val thin = remember { Stroke(1.1f) }
    Canvas(modifier) {
        c.frame.longValue  // berlangganan frame (hanya menggambar ulang)
        val life = c.life
        sim.step(life)
        val u = min(size.height / 224f, size.width / 268f)
        withTransform({
            translate(size.width / 2 + u * 4f * lifeDrift(life.t * 0.2f, life.seed + 1),
                      size.height / 2 + u * 3f * lifeDrift(life.t * 0.23f, life.seed + 2))
            scale(u, u, Offset.Zero)
        }) {
            glow(aura, 0f, 0f, 104f, 0.20f + 0.12f * life.breath + 0.34f * life.pulse)
            for (r in 0 until RINGS) orbitHalf(sim, life, r, false, cols, glows, thin, accent)
            // gelombang kejut dari inti saat satu kalimat pikiran selesai
            for (k in sim.shock.indices) if (sim.shock[k] < 1.3f) {
                val q = 1f - sim.shock[k] / 1.3f
                drawCircle(light, 26f + 84f * (1f - q * q), Offset.Zero, alpha = 0.55f * q * q, style = thin)
            }
            // inti: bernapas, memipih saat terdorong impuls, cahaya di dalamnya berkeliaran
            val b = life.burst.x
            withTransform({
                rotate(24f * lifeDrift(life.t * 0.3f, life.seed + 4), Offset.Zero)
                scale(1f + 0.13f * b, 1f - 0.11f * b, Offset.Zero)
            }) {
                val cr = 22f + 2.4f * life.breath + 2.2f * life.pulse
                drawCircle(sphere, cr, Offset.Zero)
                for (k in 0 until 3) {
                    val s = life.flow * (0.42f + 0.1f * k)
                    glow(inner[k], cr * 0.42f * lifeDrift(s, life.seed + 30 + k), cr * 0.42f * lifeDrift(s, life.seed + 40 + k),
                         cr * 0.58f, 0.30f + 0.22f * life.breath + 0.45f * life.pulse)
                }
            }
            for (r in 0 until RINGS) orbitHalf(sim, life, r, true, cols, glows, thin, accent)
        }
    }
}

/** Separuh orbit di depan atau di belakang inti: garis, ekor komet, lalu satelit (besar & terang bila dekat). */
private fun DrawScope.orbitHalf(sim: OrbitSim, life: ThinkLife, r: Int, front: Boolean, cols: Array<Color>, glows: Array<Glow>,
                                thin: Stroke, accent: Color) {
    val rx = RING_R[r]
    val ry = rx * (RING_FLAT[r] + 0.07f * lifeDrift(life.t * 0.11f, life.seed + 60 + r))
    withTransform({ rotate(RING_NODE[r] + 11f * lifeDrift(life.t * 0.09f, life.seed + 50 + r), Offset.Zero) }) {
        drawArc(accent, if (front) 0f else 180f, 180f, false, Offset(-rx, -ry), Size(rx * 2, ry * 2),
                alpha = (if (front) 0.34f else 0.13f) + 0.10f * life.pulse, style = thin)
        for (i in 0 until SATS) {
            if (SAT_RING[i] != r) continue
            val gap = 0.035f + 0.045f * min(2.4f, sim.speed[i])        // makin cepat makin panjang ekornya
            val dir = RING_SPIN[r]
            var px = cos(sim.angle[i]) * rx; var py = sin(sim.angle[i]) * ry
            for (k in 1..COMET) {
                val a = sim.angle[i] - dir * gap * k
                val x = cos(a) * rx; val s = sin(a); val y = s * ry
                if ((s >= 0f) == front) {
                    val f = 1f - k / (COMET + 1f)
                    drawLine(cols[i], Offset(px, py), Offset(x, y), SAT_SIZE[i] * (0.35f + 1.15f * f) * (1f + 0.3f * s), StrokeCap.Butt,
                             alpha = 0.5f * f * f * (0.62f + 0.38f * s))
                }
                px = x; py = y
            }
            val z = sin(sim.angle[i])
            if ((z >= 0f) != front) continue
            val x = cos(sim.angle[i]) * rx; val y = z * ry
            val sr = SAT_SIZE[i] * (1f + 0.34f * z)
            glow(glows[i], x, y, sr * 3.6f, 0.42f + 0.24f * z + 0.3f * life.pulse)
            drawCircle(cols[i], sr, Offset(x, y), alpha = 0.72f + 0.28f * z)
            drawCircle(Color.White, sr * 0.36f, Offset(x - sr * 0.28f, y - sr * 0.3f), alpha = 0.55f + 0.35f * z)
        }
    }
}

// ------------------------------------------------------------------ 3. Gelombang -----------------------

private const val WAVE_BARS = 35
private const val FRONTS = 5

private class WaveSim(private val seed: Int) {
    val timer = SceneTimer()
    val bars = Array(WAVE_BARS) { Spring(13f + 3f * hash01(seed, it), 0.36f, 0.06f) }
    val peak = FloatArray(WAVE_BARS)
    private val fall = FloatArray(WAVE_BARS)
    private val fAge = FloatArray(FRONTS) { 9f }
    private val fAmp = FloatArray(FRONTS)
    private val fPos = FloatArray(FRONTS)
    private var fNext = 0
    private var arrivals = -1
    private var ticks = -1

    private fun front(pos: Float, amp: Float) {
        fAge[fNext] = 0f; fAmp[fNext] = amp; fPos[fNext] = pos
        fNext = (fNext + 1) % FRONTS
    }

    fun step(life: ThinkLife) {
        val first = arrivals < 0
        val dt = timer.tick(life.t)
        if (first) { arrivals = life.arrivals; ticks = life.ticks }
        // Tiap kiriman teks = gelombang yang merambat ke dua arah dari titik jatuhnya; tiap token = satu batang tersentil.
        if (arrivals != life.arrivals && fAge[(fNext + FRONTS - 1) % FRONTS] > 0.45f) {  // jeda: token bisa datang 20×/dtk
            front(0.15f + 0.7f * hash01(seed + 2, arrivals), 0.3f + 0.45f * maxOf(life.lastStrength, life.pulse))
        }
        arrivals = life.arrivals
        while (ticks < life.ticks) {
            ticks++
            val at = (hash01(seed + 3, ticks) * WAVE_BARS).toInt().coerceAtMost(WAVE_BARS - 1)
            for (o in -1..1) if (at + o in 0 until WAVE_BARS) bars[at + o].v += if (o == 0) 3.4f else 1.5f
        }
        for (k in 0 until FRONTS) fAge[k] += dt
        if (first) repeat(60) { settle(life, 1f / 60f) } else if (dt > 0f) settle(life, dt)
    }

    private fun settle(life: ThinkLife, dt: Float) {
        for (i in 0 until WAVE_BARS) {
            val x = (i + 0.5f) / WAVE_BARS
            val edge = 0.55f + 0.45f * sin(PI.toFloat() * x)
            val swell = 0.5f + 0.5f * lifeDrift(x * 3.6f - life.flow * 0.62f, seed + 7)            // alun panjang
            val chop = 0.5f + 0.5f * lifeNoise(x * 13f + life.flow * 1.9f, seed + 8)                // riak pendek
            var h = 0.05f + (0.10f + 0.07f * life.breath) * swell * (1f - 0.55f * life.drowsy) +
                life.energy * (0.42f * swell * swell + 0.36f * chop * (0.25f + 0.75f * swell))
            for (k in 0 until FRONTS) if (fAge[k] < 2f) {
                val d = (abs(x - fPos[k]) - fAge[k] * 0.62f) / 0.075f
                h += fAmp[k] * exp(-d * d) * exp(-fAge[k] * 1.7f) * 0.75f
            }
            val v = bars[i].step(0.98f * (1f - exp(-1.5f * h * edge)), dt).coerceIn(0.03f, 1f)
            if (v >= peak[i]) { peak[i] = v; fall[i] = -0.12f }        // puncak tertahan sejenak lalu jatuh oleh gravitasi
            else { fall[i] += 2.2f * dt; peak[i] = maxOf(v, peak[i] - maxOf(0f, fall[i]) * dt) }
        }
    }
}

@Composable
private fun WaveScene(c: ThinkClock, accent: Color, modifier: Modifier) {
    val sim = remember(c) { WaveSim(c.life.seed) }
    val cols = remember(accent) {
        Array(WAVE_BARS) { i ->
            val x = i / (WAVE_BARS - 1f)
            if (x < 0.5f) MenuColors.mix(ThinkBlue, accent, x * 2f) else MenuColors.mix(accent, ThinkPink, (x - 0.5f) * 1.5f)
        }
    }
    val caps = remember(cols) { Array(WAVE_BARS) { MenuColors.mix(cols[it], Color.White, 0.55f) } }
    val aura = remember(accent) { Glow(accent) }
    Canvas(modifier) {
        c.frame.longValue
        val life = c.life
        sim.step(life)
        val total = min(size.width * 0.90f, 400.dp.toPx())
        val pitch = total / WAVE_BARS
        val barW = pitch * 0.58f
        val x0 = (size.width - total) / 2 + (pitch - barW) / 2
        val base = size.height * 0.66f                       // "lantai": batang di atas, pantulan redup di bawah
        val up = size.height * 0.58f; val down = size.height * 0.23f
        val round = CornerRadius(barW / 2)
        withTransform({ translate(size.width / 2, base); scale(1f, 0.42f, Offset.Zero) }) {
            glow(aura, 0f, 0f, total * 0.62f, 0.12f + 0.14f * life.energy + 0.22f * life.pulse)
        }
        for (i in 0 until WAVE_BARS) {
            val v = sim.bars[i].x.coerceIn(0.03f, 1f)
            val x = x0 + i * pitch
            val h = maxOf(barW, v * up)
            drawRoundRect(cols[i], Offset(x, base - h), Size(barW, h), round, alpha = 0.62f + 0.38f * min(1f, v * 1.6f))
            val m = maxOf(barW * 0.7f, v * down)
            drawRoundRect(cols[i], Offset(x, base + barW * 0.6f), Size(barW, m), round, alpha = 0.10f + 0.12f * v)
            val py = base - maxOf(barW, sim.peak[i] * up) - barW * 1.15f
            drawRoundRect(caps[i], Offset(x, py), Size(barW, barW * 0.5f), CornerRadius(barW * 0.25f),
                          alpha = 0.25f + 0.65f * min(1f, sim.peak[i] * 1.8f))
        }
    }
}

// ------------------------------------------------------------------ 4. Konstelasi ----------------------

private val STAR_COLORS = arrayOf(ThinkBlue, ThinkGreen, ThinkOrange, ThinkPurple, ThinkPink)
private const val DUST = 54
private const val LIGHTS = 10
private const val FLIGHT = 0.85f     // lama bintang jatuh terbang ke tempat bintang baru
private const val LINK_SECS = 0.9f
private const val UNBORN = -1f
private const val ALWAYS = -100f     // sudah ada sejak awal (Hapus animasi)

private class SkySim(private val seed: Int, private val links: IntArray) {
    val timer = SceneTimer()
    val birth = FloatArray(MAX_STARS) { UNBORN }
    val flash = FloatArray(MAX_STARS)
    private val landed = BooleanArray(MAX_STARS)
    // cahaya yang berjalan menyusuri garis: dari bintang lFrom ke lTo
    val lp = FloatArray(LIGHTS) { 9f }
    val lFrom = IntArray(LIGHTS); val lTo = IntArray(LIGHTS)
    private val lLeft = IntArray(LIGHTS)
    private var lNext = 0
    private var made = 0
    private var ticks = -1
    private var idle = 0f

    private fun ready(i: Int, t: Float) = birth[i] != UNBORN && t - birth[i] > FLIGHT + LINK_SECS

    private fun neighbour(at: Int, prev: Int, n: Int, t: Float): Int {
        var best = -1; var score = 2f
        for (j in 0 until n) {
            if (j == at || j == prev || !(links[j] == at || links[at] == j) || !ready(j, t)) continue
            val s = hash01(seed + 9 + made, j)
            if (s < score) { score = s; best = j }
        }
        return best
    }

    private fun launch(at: Int, prev: Int, hops: Int, n: Int, t: Float) {
        made++
        if (!ready(at, t)) return
        val to = neighbour(at, prev, n, t)
        if (to < 0) return
        val k = lNext
        lNext = (lNext + 1) % LIGHTS
        lFrom[k] = at; lTo[k] = to; lp[k] = 0f; lLeft[k] = hops
    }

    private fun anyStar(n: Int) = (hash01(seed + 7, made) * n).toInt().coerceAtMost(n - 1)

    fun step(life: ThinkLife, n: Int) {
        val dt = timer.tick(life.t)
        if (ticks < 0) ticks = life.ticks
        if (n > 1) {
            repeat(min(2, life.ticks - ticks)) { if (hash01(seed + 8, ++made) < 0.38f) launch(anyStar(n), -1, 2, n, life.t) }
            idle += dt * (1f - 0.6f * life.drowsy)
            if (idle > 2.4f) { idle = -1.5f * hash01(seed + 6, made); launch(anyStar(n), -1, 1, n, life.t) }
        }
        ticks = life.ticks
        val fade = exp(-dt * 1.5f)
        for (i in 0 until n) {
            flash[i] *= fade
            if (!landed[i] && birth[i] != UNBORN && life.t - birth[i] >= FLIGHT) { landed[i] = true; if (birth[i] != ALWAYS) flash[i] = 1.5f }
        }
        for (i in n until MAX_STARS) { landed[i] = false; flash[i] = 0f }
        for (k in 0 until LIGHTS) if (lp[k] < 1f) {
            lp[k] += dt * (0.95f + 0.8f * life.energy)
            if (lp[k] < 1f || lTo[k] >= n) continue
            flash[lTo[k]] = min(1.2f, flash[lTo[k]] + 0.55f)
            if (lLeft[k] > 0) launch(lTo[k], lFrom[k], lLeft[k] - 1, n, life.t)
        }
    }
}

@Composable
private fun ConstellationScene(c: ThinkClock, accent: Color, notes: Int, key: String, reduce: Boolean, modifier: Modifier) {
    val layout = remember(key) { constellationLayout(key.hashCode()) }
    val links = remember(layout) { constellationLinks(layout) }
    val sim = remember(c, links) { SkySim(c.life.seed, links) }
    val cols = remember(accent) { Array(MAX_STARS) { starColor(it, accent) } }
    val glows = remember(cols) { Array(MAX_STARS) { Glow(cols[it]) } }
    val white = remember { Glow(Color.White) }
    val aura = remember(accent) { Glow(accent) }
    val shownNotes by rememberUpdatedState(notes)
    Canvas(modifier) {
        c.frame.longValue
        val life = c.life; val t = life.t; val seed = life.seed
        // Teks dari server terpotong (hanya ekornya), jadi catatan yang sudah selesai dihitung mesin ikut diperhitungkan.
        val n = starCount(maxOf(shownNotes, life.notes))
        var prev = -10f
        for (i in 0 until n) {  // bintang baru muncul bergiliran
            if (sim.birth[i] == UNBORN) sim.birth[i] = if (reduce) ALWAYS else maxOf(t, prev + 0.45f)
            prev = sim.birth[i]
        }
        for (i in n until MAX_STARS) sim.birth[i] = UNBORN  // isi pikiran baru lebih pendek → bintang lebih sedikit lagi
        sim.step(life, n)
        val dp1 = 1.dp.toPx()
        val camX = 9f * dp1 * lifeDrift(t * 0.10f, seed + 1); val camY = 6f * dp1 * lifeDrift(t * 0.12f, seed + 2)
        val cx = size.width / 2; val cy = size.height / 2
        val sx = size.width * 0.41f; val sy = size.height * 0.37f
        glow(aura, cx - camX * 3f, cy + size.height * 0.1f, size.width * 0.5f, 0.09f + 0.05f * life.breath + 0.08f * life.pulse)
        // debu bintang: yang jauh bergeser lebih sedikit (paralaks); berkelip seperti di atmosfer
        for (k in 0 until DUST) {
            val depth = 0.2f + 0.8f * hash01(seed + 13, k)
            val x = size.width * hash01(seed + 11, k) + camX * depth * 1.6f
            val y = size.height * hash01(seed + 12, k) + camY * depth * 1.6f
            val tw = 0.5f + 0.5f * lifeNoise(t * (0.5f + 1.3f * hash01(seed + 14, k)) + k * 9f, seed + 15)
            drawCircle(Color.White, dp1 * (0.45f + 0.6f * depth), Offset(x, y), alpha = (0.08f + 0.5f * tw * tw * tw) * depth)
        }
        fun px(i: Int) = cx + layout[i * 2] * sx + camX * 2f + 3f * dp1 * lifeDrift(t * 0.21f + i * 3f, seed + 16)
        fun py(i: Int) = cy + layout[i * 2 + 1] * sy + camY * 2f + 3f * dp1 * lifeDrift(t * 0.19f + i * 3f, seed + 17)
        for (i in 1 until n) {
            val u = (t - sim.birth[i] - FLIGHT) / LINK_SECS          // garis "ditarik" setelah bintangnya menyala
            val p = links[i]
            if (u <= 0f || t - sim.birth[p] < FLIGHT) continue
            val prog = smooth01(u)
            val ax = px(p); val ay = py(p)
            val b = Offset(ax + (px(i) - ax) * prog, ay + (py(i) - ay) * prog)
            val lit = 0.26f + 0.24f * min(1f, sim.flash[i] + sim.flash[p]) - 0.08f * life.drowsy
            drawLine(cols[p], Offset(ax, ay), b, 1.2f * dp1, StrokeCap.Round, alpha = lit)
            if (u < 1f) glow(white, b.x, b.y, 7f * dp1, 0.9f)
        }
        for (k in 0 until LIGHTS) {
            val p = sim.lp[k]
            if (p >= 1f || sim.lFrom[k] >= n || sim.lTo[k] >= n) continue
            val ax = px(sim.lFrom[k]); val ay = py(sim.lFrom[k]); val bx = px(sim.lTo[k]); val by = py(sim.lTo[k])
            val h = smooth01(p); val q = smooth01(p - 0.16f)
            val head = Offset(ax + (bx - ax) * h, ay + (by - ay) * h)
            drawLine(Color.White, Offset(ax + (bx - ax) * q, ay + (by - ay) * q), head, 1.6f * dp1, StrokeCap.Round, alpha = 0.45f)
            glow(white, head.x, head.y, 8f * dp1, 0.9f * sin(PI.toFloat() * p.coerceIn(0f, 1f)).coerceAtLeast(0.2f))
        }
        for (i in 0 until n) {
            val age = t - sim.birth[i]
            if (age < 0f) continue
            val x = px(i); val y = py(i)
            if (age < FLIGHT) {  // bintang jatuh menuju tempatnya
                val side = if (layout[i * 2] < 0f) -1f else 1f
                val x0 = x + side * size.width * 0.42f; val y0 = y - size.height * 0.62f
                val h = age / FLIGHT; val e = 1f - (1f - h) * (1f - h)
                for (k in 0 until 7) {
                    val a = e - k * 0.045f
                    if (a <= 0f) break
                    val b = (a - 0.045f).coerceAtLeast(0f)
                    drawLine(cols[i], Offset(x0 + (x - x0) * a, y0 + (y - y0) * a), Offset(x0 + (x - x0) * b, y0 + (y - y0) * b),
                             (2.4f - 0.28f * k) * dp1, StrokeCap.Round, alpha = 0.85f * (1f - k / 7f))
                }
                glow(white, x0 + (x - x0) * e, y0 + (y - y0) * e, 9f * dp1, 1f)
                continue
            }
            val pop = if (sim.birth[i] == ALWAYS) 1f else smooth01((age - FLIGHT) / 0.3f)
            val mag = 0.75f + 0.6f * hash01(seed + 18, i)
            val tw = 0.5f + 0.5f * lifeDrift(t * 1.1f + i * 11f, seed + 19)
            val f = sim.flash[i]
            glow(glows[i], x, y, dp1 * (13f + 13f * min(1f, f)) * mag * pop, 0.34f + 0.24f * tw + 0.4f * f - 0.12f * life.drowsy)
            drawCircle(cols[i], dp1 * 2.7f * mag * (0.88f + 0.18f * tw + 0.3f * f) * pop, Offset(x, y))
            drawCircle(Color.White, dp1 * 1.25f * mag * pop, Offset(x, y), alpha = 0.55f + 0.45f * min(1f, f + tw * 0.4f))
            val ray = (0.18f * tw + f - 0.1f).coerceIn(0f, 1.3f) * mag * 11f * dp1
            if (ray > dp1 * 2f) {  // kilau silang
                drawLine(cols[i], Offset(x - ray, y), Offset(x + ray, y), 0.9f * dp1, StrokeCap.Round, alpha = 0.5f)
                drawLine(cols[i], Offset(x, y - ray), Offset(x, y + ray), 0.9f * dp1, StrokeCap.Round, alpha = 0.5f)
            }
        }
    }
}

private fun starColor(i: Int, accent: Color): Color = STAR_COLORS[i % STAR_COLORS.size].let { if (it == ThinkPurple) accent else it }

// ------------------------------------------------------------------ 5. Kata kunci mengalir -------------

private const val KW_MAX = 7          // panggung besar: 4 baris × 2 kolom berselang-seling
private const val KW_MAX_COMPACT = 5  // pratinjau: 3 baris × 2 kolom
private const val KW_MOTES = 16

/** Satu kata yang melayang di panggung (koordinat piksel, titik pusat). */
private class FloatingWord(val word: String, val tl: TextLayoutResult, val home: Int, val depth: Float) {
    var x = 0f; var y = 0f
    var vx = 0f; var vy = 0f
    var age = 0f
    var leaving = -1f      // >= 0: sedang pergi
    var scale = 1f
    val w get() = tl.size.width * scale
    val h get() = tl.size.height * scale
}

/** Kata-kata nyata melayang seperti di air: tiap kata punya rumah, digoyang derau, saling menyingkir bila bertabrakan. */
private class WordSim(private val seed: Int) {
    val timer = SceneTimer()
    val words = ArrayList<FloatingWord>(KW_MAX + 4)
    private val shown = HashSet<String>()
    private var lastKw: List<String>? = null
    private var gap = 9f
    private var made = 0

    private fun freeHome(max: Int): Int {
        var best = -1; var score = 9f
        for (h in 0 until max) if (words.none { it.home == h && it.leaving < 0f }) {
            val s = hash01(seed + 3 + made, h)
            if (s < score) { score = s; best = h }
        }
        return best
    }

    private fun homeX(h: Int, w: Float) =
        w * (0.27f + 0.46f * (h % 2) + (if (h / 2 % 2 == 0) -0.045f else 0.045f) + 0.05f * (hash01(seed, h) - 0.5f))

    /** Baris genap/ganjil berselang setengah tinggi antar kolom agar tidak terlihat seperti tabel. */
    private fun homeY(h: Int, hh: Float, max: Int): Float {
        val rows = (max + 1) / 2
        return hh * (0.09f + 0.82f * (h / 2 + 0.34f + 0.42f * (h % 2)) / rows)
    }

    /** Munculkan satu kata terbaru yang belum tampil; false bila tidak ada. */
    private fun spawn(kw: List<String>, w: Float, h: Float, max: Int, instant: Boolean, measure: (String) -> TextLayoutResult): Boolean {
        var pick: String? = null
        for (i in maxOf(0, kw.size - max) until kw.size) if (kw[i] !in shown) { pick = kw[i]; break }
        if (pick == null) return false
        var alive = 0
        var oldest: FloatingWord? = null
        for (f in words) if (f.leaving < 0f) { alive++; if (oldest == null || f.age > oldest.age) oldest = f }
        if (alive >= max) oldest?.leaving = 0f
        val home = freeHome(max)
        if (home < 0) return false
        val d = hash01(seed + 4, made)
        val f = FloatingWord(pick, measure(pick), home, if (made % 3 == 1) 0.35f + 0.25f * d else 0.72f + 0.28f * d)
        f.scale = min(0.76f + 0.36f * f.depth, w * 0.42f / f.tl.size.width)
        if (instant) { f.x = homeX(home, w); f.y = homeY(home, h, max); f.age = 5f - made * 0.4f }
        else { f.x = w * (0.5f + 0.24f * (hash01(seed + 5, made) - 0.5f)); f.y = h + f.h; f.vy = -h * 0.55f }  // masuk dari panel isi pikiran
        words += f; shown += pick; made++; gap = 0f
        return true
    }

    fun step(life: ThinkLife, kw: List<String>, w: Float, h: Float, compact: Boolean, instant: Boolean, measure: (String) -> TextLayoutResult) {
        val dt = timer.tick(life.t)
        val max = if (compact) KW_MAX_COMPACT else KW_MAX
        gap += dt
        if (kw !== lastKw) {
            lastKw = kw
            for (f in words) if (f.leaving < 0f && f.word !in kw) f.leaving = 0f      // tidak ada lagi di isi pikiran → pergi
            shown.retainAll(kw.toSet())
        }
        if (instant) while (spawn(kw, w, h, max, true, measure)) { /* sampai penuh */ }
        else if (gap >= 0.62f) spawn(kw, w, h, max, false, measure)
        for (f in words) {
            f.age += dt
            if (f.leaving >= 0f) f.leaving += dt
            val sway = (0.5f + 0.7f * f.depth) * (1f - 0.5f * life.drowsy)
            val hx = homeX(f.home, w) + w * 0.035f * sway * lifeDrift(life.flow * 0.16f + f.home * 5f, seed + 6)
            val hy = homeY(f.home, h, max) + h * 0.035f * sway * lifeDrift(life.flow * 0.19f + f.home * 5f, seed + 7) - h * 0.012f * life.breath
            val pull = if (f.leaving >= 0f) 0.4f else 3.2f
            f.vx += (hx - f.x) * pull * dt
            f.vy += ((hy - f.y) * pull - (if (f.leaving >= 0f) h * 0.5f else 0f) - h * 0.10f * life.burst.x * f.depth) * dt
        }
        repeat(if (instant) 6 else 1) { separate(h, dt, instant) }
        val drag = exp(-dt * 2.4f)
        for (k in words.indices.reversed()) {
            val f = words[k]
            if (f.leaving > 1.4f) { words.removeAt(k); continue }
            f.vx *= drag; f.vy *= drag
            f.x += f.vx * dt; f.y += f.vy * dt
            f.x = f.x.coerceIn(minOf(f.w / 2 + 6f, w / 2), maxOf(w - f.w / 2 - 6f, w / 2))
            if (f.leaving < 0f && f.age > 1f) f.y = f.y.coerceIn(f.h / 2 + 2f, h - f.h / 2 - 2f)
        }
    }

    /** Dua kata yang bertumpuk saling mendorong dengan lembut. */
    private fun separate(h: Float, dt: Float, instant: Boolean) {
        for (i in words.indices) for (j in i + 1 until words.size) {
            val a = words[i]; val b = words[j]
            if (a.leaving >= 0f || b.leaving >= 0f) continue
            val ox = (a.w + b.w) / 2 + h * 0.05f - abs(a.x - b.x)
            val oy = (a.h + b.h) / 2 + h * 0.02f - abs(a.y - b.y)
            if (ox <= 0f || oy <= 0f) continue
            val s = if (a.home / 2 != b.home / 2) sign(a.home - b.home + 0f) else if (a.y < b.y) -1f else 1f  // menurut urutan rumah: bisa saling melewati
            if (instant) { a.y += s * oy / 2; b.y -= s * oy / 2; continue }
            val sx = if (a.x < b.x) -1f else 1f
            val push = approach(dt, 7f) * 0.5f        // geser posisi langsung (halus) agar teks tidak bertumpuk lama
            a.y += s * oy * push; b.y -= s * oy * push
            a.vx += sx * ox * 2f * dt; b.vx -= sx * ox * 2f * dt
        }
    }
}

@Composable
private fun KeywordScene(c: ThinkClock, accent: Color, text: String, reduce: Boolean, modifier: Modifier) {
    val kw = remember(text) { thinkKeywords(completeWords(text)) }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = remember { TextStyle(fontFamily = LiveFont, fontWeight = FontWeight.Medium, fontSize = 15.sp) }
    val sim = remember(c, reduce) { WordSim(c.life.seed) }
    val measure = remember(measurer) { { w: String -> measurer.measure(w, style, maxLines = 1) } }
    val fresh = remember(accent) { MenuColors.mix(accent, Color.White, 0.55f) }
    val aura = remember(accent) { Glow(accent) }
    val far = remember { MenuColors.mix(THINK_TEXT, ThinkBlue, 0.45f) }
    Canvas(modifier) {
        c.frame.longValue
        val life = c.life; val seed = life.seed
        val w = size.width; val h = size.height
        // butir cahaya naik pelan dari panel isi pikiran: memberi kedalaman & arus
        for (k in 0 until KW_MOTES) {
            val p = life.flow * (0.035f + 0.05f * hash01(seed + 31, k)) + hash01(seed + 32, k)
            val i = floor(p); val f = p - i
            val x = w * hash01(seed + 33 + k, i.toInt()) + 12.dp.toPx() * lifeDrift(life.t * 0.3f + k, seed + 34)
            glow(aura, x, h * (1.02f - 1.04f * f), 5.dp.toPx() * (0.6f + hash01(seed + 35, k)),
                 sin(PI.toFloat() * f) * (0.35f + 0.5f * life.pulse))
        }
        if (kw.isEmpty() && sim.words.isEmpty()) {
            waitingDots(life, Offset(w / 2, h / 2), accent)
            return@Canvas
        }
        sim.step(life, kw, w, h, h < 200.dp.toPx(), reduce, measure)
        for (pass in 0..1) for (k in sim.words.indices) {
            val f = sim.words[k]
            if ((f.depth > 0.65f) != (pass == 1)) continue    // yang jauh digambar dulu
            val a = smooth01(f.age * 2.6f) * (if (f.leaving >= 0f) 1f - smooth01(f.leaving / 1.3f) else 1f)
            if (a <= 0.01f) continue
            val glowing = exp(-f.age * 0.55f)
            withTransform({ translate(f.x, f.y); scale(f.w / 90f + f.h / 60f, f.h / 24f, Offset.Zero) }) {
                glow(aura, 0f, 0f, 58f, a * (0.52f * glowing + 0.10f * f.depth * life.breath))
            }
            val grow = f.scale * (1f + 0.22f * exp(-f.age * 1.6f))
            withTransform({
                translate(f.x - f.tl.size.width * grow / 2, f.y - f.tl.size.height * grow / 2)
                scale(grow, grow, Offset.Zero)
            }) {
                drawText(f.tl, color = MenuColors.mix(if (f.depth > 0.65f) THINK_TEXT else far, fresh, glowing),
                         alpha = a * (0.30f + 0.70f * f.depth) * (1f - 0.25f * life.drowsy))
            }
        }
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

private const val PUFFS = 11

/**
 * Awan lebar (±90% panggung) berisi kalimat pikiran terkini yang bergulir sendiri seperti teleprompter: teks baru
 * muncul di bawah dan gulungan menyusul pelan; berhenti di akhir saat stream berhenti; pendek → diam di tengah.
 * Tepi awan menggembung-mengempis tak serempak; robot kecil di kiri bawah memakai wajah yang sama dengan gaya Karakter.
 */
@Composable
private fun BubbleScene(c: ThinkClock, accent: Color, text: String, reduce: Boolean, modifier: Modifier) {
    val thought = remember(text) { bubbleThought(text) }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val fill = remember(accent) { MenuColors.mix(CloudFill, accent, 0.10f) }
    val rim = remember(accent) { MenuColors.mix(CloudFill, accent, 0.36f) }
    val ink = remember(accent, fill) { MenuColors.ensureContrast(MenuColors.mix(accent, Color.White, 0.82f), fill, 4.5) }
    val tele = remember { BubbleTele() }
    val skin = remember(accent) { RobotSkin(accent) }
    val rig = remember(c) { RobotRig(c.life.seed) }
    BoxWithConstraints(modifier) {
        val compact = maxHeight < 200.dp  // pratinjau Pengaturan (150 dp)
        val style = remember(compact, ink) {
            TextStyle(fontFamily = LiveFont, fontSize = if (compact) 12.sp else 15.sp,
                      lineHeight = if (compact) 16.sp else 21.sp, color = ink)
        }
        Canvas(Modifier.fillMaxSize()) {
            c.frame.longValue  // berlangganan frame (hanya menggambar ulang)
            val life = c.life
            val seed = life.seed
            val sw = size.width; val sh = size.height
            val sc = (sh / 250.dp.toPx()).coerceIn(0.55f, 1.2f)
            val dp1 = 1.dp.toPx()
            // --- geometri awan (tanpa ayunan; ayunan lewat translate agar kuas fade bisa di-cache)
            val left = sw * 0.05f; val w = sw * 0.90f
            val bodyTop = sh * 0.14f; val bodyH = sh * 0.46f; val bodyBottom = bodyTop + bodyH
            val r = bodyH * 0.33f
            val floatY = (3.2f * lifeDrift(life.t * 0.3f, seed + 80) - 2f * life.breath) * dp1 * sc
            // --- robot berpikir + gelembung kecil yang terus naik ke awan
            val ru = sh * 0.29f / 146f
            val rx = left + ru * 74f; val ry = sh - ru * 60f
            rig.update(life)
            rig.draw(this, life, skin, rx, ry, ru, hands = false, floor = false)
            val fromX = rx + ru * 52f; val fromY = ry - ru * 62f
            val toX = left + w * 0.34f; val toY = bodyBottom + r * 0.1f
            for (k in 0 until 4) {
                val p = life.flow * 0.27f + k / 4f + 0.07f * lifeDrift(life.t * 0.4f + k * 7f, seed + 81)
                val f = p - floor(p)
                val e = f * f * (2f - f)   // lepas pelan, lalu tersedot awan
                val bx = fromX + (toX - fromX) * f + 5f * dp1 * sc * lifeDrift(life.t * 0.8f + k * 3f, seed + 82) * (1f - f)
                val by = fromY + (toY + floatY - fromY) * e
                val br = (2.2f + 6.2f * f) * dp1 * sc
                drawCircle(rim, br + 0.9f * dp1, Offset(bx, by), alpha = smooth01(f * 6f))
                drawCircle(fill, br, Offset(bx, by), alpha = smooth01(f * 6f))
            }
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
                val step = (abs(diff) * 2.4f).coerceIn(14.dp.toPx() * sc, 160.dp.toPx()) * dt
                tele.scroll = if (abs(diff) <= step) target else tele.scroll + sign(diff) * step
            }
            translate(0f, floatY) {
                // Dua lapis bentuk yang sama: tepi terang tipis lalu isi. Tiap gumpalan bernapas sendiri, dan impuls
                // merambat dari sisi robot (kiri) ke kanan.
                for (pass in 0..1) {
                    val col = if (pass == 0) rim else fill
                    val grow = if (pass == 0) 1.1f * dp1 else 0f
                    for (k in 0 until PUFFS) {
                        val top = k < 6
                        val u = if (top) (k + 0.35f) / 5.7f else (k - 6 + 0.75f) / 5.5f
                        val swell = 0.10f * lifeDrift(life.t * 0.32f + k * 5f, seed + 83) + 0.05f * life.breath +
                            0.10f * life.burst.x * lifeNoise(life.t * 1.6f - u * 2f, seed + 84)
                        val base = r * (if (top) 0.74f + 0.42f * hash01(seed + 85, k) else 0.52f + 0.2f * hash01(seed + 85, k))
                        val px = left + w * (0.03f + 0.94f * u).coerceIn(0.09f, 0.895f) +
                            2.5f * dp1 * lifeDrift(life.t * 0.25f + k * 3f, seed + 86)
                        val py = if (top) bodyTop + base * 0.52f else bodyBottom - base * 0.52f
                        drawCircle(col, base * (1f + swell) + grow, Offset(px, py))
                    }
                    drawRoundRect(col, Offset(left - grow, bodyTop - grow), Size(w + grow * 2, bodyH + grow * 2),
                                  CornerRadius(bodyH * 0.45f))
                }
                if (lay == null) {
                    waitingDots(life, Offset(left + w / 2, bodyTop + bodyH / 2), accent)
                    return@translate
                }
                val fits = content <= th
                val x = if (lay.lineCount == 1) tx + (tw - lay.getLineRight(0)) / 2 else tx
                val y = if (fits) ty + (th - content) / 2 else ty - tele.scroll
                clipRect(tx - 2f, ty, tx + tw + 2f, ty + th) {
                    drawText(lay, topLeft = Offset(x, y))
                    if (!reduce && c.energy > 0.15f) { // titik "masih menulis" di ujung kalimat: berdenyut tiap token
                        val last = lay.lineCount - 1
                        val cy = y + (lay.getLineTop(last) + lay.getLineBottom(last)) / 2
                        val cx = x + lay.getLineRight(last) + 6.dp.toPx() * sc
                        drawCircle(accent, (2.1f + 1.6f * life.pulse) * dp1 * sc, Offset(cx.coerceAtMost(tx + tw), cy),
                                   alpha = c.energy * (0.4f + 0.6f * life.pulse))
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
    }
}
