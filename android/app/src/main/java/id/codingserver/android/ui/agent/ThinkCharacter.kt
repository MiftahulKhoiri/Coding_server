package id.codingserver.android.ui.agent

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.codingserver.android.ui.home.MenuColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

// =====================================================================================
// Gaya "Karakter hidup": robot bulat kecil (desain sendiri) dengan wajah, tangan melayang, dan antena berpegas.
// Digambar dalam satuan lokal ("u"): badan ±60 × ±52 u, lalu diskalakan, sehingga path & kuas cukup dibuat sekali.
// Rig yang sama (tanpa tangan) dipakai gaya Gelembung pikiran dan ikon status "berpikir".
// =====================================================================================

private val VisorTop = Color(0xFF1B2032)
private val VisorBottom = Color(0xFF0C0F18)
private val Amber = Color(0xFFFFC46B)
private val Cheek = Color(0xFFFF8FA3)
private const val RAD = (PI / 180).toFloat()
private const val BULB_REST = -90f      // y bohlam antena saat diam
private const val FLOOR_Y = 84f

/** Warna & kuas robot untuk satu aksen (dibuat sekali). */
internal class RobotSkin(accent: Color) {
    val shellLight = MenuColors.mix(accent, Color.White, 0.72f)
    val shell = MenuColors.mix(accent, Color.White, 0.18f)
    val shellDeep = MenuColors.mix(accent, Color(0xFF1A1030), 0.55f)
    val eye = MenuColors.mix(MenuColors.mix(accent, Color(0xFF9BE7FF), 0.6f), Color.White, 0.55f)
    val body = Brush.radialGradient(0f to shellLight, 0.42f to shell, 1f to shellDeep, center = Offset(-20f, -34f), radius = 122f)
    val ear = Brush.verticalGradient(listOf(shell, shellDeep), -16f, 14f)
    val hand = Brush.radialGradient(0f to shellLight, 0.6f to shell, 1f to shellDeep, center = Offset(-3f, -4f), radius = 17f)
    val visor = Brush.verticalGradient(listOf(VisorTop, VisorBottom), -28f, 28f)
    val aura = Glow(accent)
    val eyeGlow = Glow(eye)
    val amber = Glow(Amber)
    val cheek = Glow(Cheek)
    val gloss = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0f)), Offset(-34f, -46f), Offset(-10f, -26f))
    val rim = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.03f)), -28f, 28f)
    val bodyPath = Path().apply {  // kacang bulat, sedikit lebih lebar di bawah
        moveTo(0f, -50f)
        cubicTo(33f, -50f, 55f, -34f, 59f, -5f)
        cubicTo(63f, 28f, 44f, 52f, 0f, 52f)
        cubicTo(-44f, 52f, -63f, 28f, -59f, -5f)
        cubicTo(-55f, -34f, -33f, -50f, 0f, -50f)
        close()
    }
    val hair = Stroke(1.4f)
    val stem = Stroke(4f, cap = StrokeCap.Round)
    val mouth = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val smile = Stroke(4f, cap = StrokeCap.Round)
    val brow = Stroke(2.3f, cap = StrokeCap.Round)
}

/** Gerak tubuh robot: pegas-pegas yang mengejar keadaan [ThinkLife]. Tanpa Compose, tanpa alokasi per langkah. */
internal class RobotRig(private val seed: Int) {
    private val hop = Spring(15f, 0.4f)
    private val squash = Spring(17f, 0.32f)
    private val lean = Spring(7f, 0.55f)
    private val antX = Spring(14f, 0.17f)
    private val antY = Spring(17f, 0.2f)
    private val open = Spring(20f, 0.72f, 1f)
    private val mouthW = Spring(16f, 0.6f, 5f)
    private val mouthUp = Spring(16f, 0.6f)
    private val mouthLow = Spring(16f, 0.6f, 3f)
    private val brow = Spring(14f, 0.6f)
    val handX = arrayOf(Spring(8.5f, 0.6f, -70f), Spring(8.5f, 0.6f, 70f))
    val handY = arrayOf(Spring(8.5f, 0.6f, 34f), Spring(8.5f, 0.6f, 34f))
    private val finger = Spring(13f, 0.6f)
    private val mouthPath = Path()
    private val stemPath = Path()
    private val browPath = Path()
    private var ahas = -1
    private var lastT = -1f

    var x = 0f; private set
    var y = 0f; private set
    private var chinSide = 1
    /** Bohlam antena (relatif terhadap jangkar robot). */
    val bulbX get() = antX.x
    val bulbY get() = antY.x

    /** Anggukan kantuk 0..1: kepala turun pelan lalu tersentak bangun. */
    private fun nod(t: Float): Float {
        val p = t / 4.4f + 0.2f * lifeNoise(t * 0.2f, seed + 60)
        val u = p - floor(p)
        return if (u < 0.84f) smooth01(u / 0.84f) else 1f - smooth01((u - 0.84f) / 0.16f)
    }

    fun update(life: ThinkLife) {
        val dt = if (lastT < 0f) 0f else (life.t - lastT).coerceIn(0f, 0.1f)
        if (lastT < 0f) prime(life) else if (dt > 0f) step(life, dt)
        lastT = life.t
    }

    private fun prime(life: ThinkLife) {  // langsung di pose yang benar (termasuk saat animasi sistem dimatikan)
        ahas = life.ahas
        antY.set(BULB_REST)
        repeat(90) { step(life, 1f / 60f) }
    }

    private fun step(life: ThinkLife, dt: Float) {
        val t = life.t
        val nod = nod(t) * life.drowsy
        if (ahas != life.ahas) { ahas = life.ahas; squash.v -= 3.2f; hop.v = -400f }  // jongkok sedikit → lompat kecil
        hop.step(0f, dt)
        // Meregang saat cepat bergerak vertikal, memipih saat mendarat; napas menambah sedikit.
        squash.step((abs(hop.v) * 0.0004f - hop.x.coerceAtLeast(0f) * 0.022f).coerceIn(-0.16f, 0.16f)
                    + 0.05f * life.burst.x + 0.035f * (life.breath - 0.4f) - 0.05f * nod, dt)
        x = 7f * lifeDrift(t * 0.33f, seed + 50) * (1f - 0.6f * life.drowsy)
        y = hop.x + 4f * lifeDrift(t * 0.45f, seed + 51) * (1f - 0.7f * life.drowsy) - 4f * life.breath + 8f * nod
        lean.step(5.5f * life.gazeX.x + 4f * lifeDrift(t * 0.27f, seed + 52) + 11f * nod * leanSide(t), dt)
        val a = (lean.x * 1.5f) * RAD
        val len = -BULB_REST - 48f
        antX.step(x + sin(lean.x * RAD) * 88f + sin(a) * len, dt)
        antY.step(y + 40f - cos(lean.x * RAD) * (88f + 102f * squash.x) - cos(a) * len + 9f * life.drowsy, dt)
        if (life.pulse > 0.3f) antX.v += 260f * dt * lifeNoise(t * 9f, seed + 53) * life.pulse
        val aha = life.aha
        open.step(0.94f + 0.05f * life.breath + 0.3f * aha - life.drowsy * (0.58f + 0.3f * nod), dt)
        brow.step(aha - 0.8f * life.drowsy, dt)
        // Mulut: bergumam mengikuti token · senyum tipis · terbuka saat "aha" · "o" kecil saat mengantuk
        val calm = (1f - life.energy) * (1f - life.drowsy)
        val f = life.energy * (1f - aha); val d = life.drowsy * (1f - aha); val c = calm * (1f - aha)
        val mumble = life.pulse * (0.5f + 0.5f * lifeNoise(t * 7f, seed + 54))
        mouthW.step(5f * f + 6.5f * c + 9f * aha + 2.8f * d, dt)
        mouthUp.step((1.6f - 2.6f * mumble) * f + 4.5f * c + 1f * aha - (1.5f + 2f * life.breath) * d, dt)
        mouthLow.step((2.4f + 6f * mumble) * f + 5.2f * c + 14f * aha + (1.5f + 3f * life.breath) * d, dt)
        stepHands(life, dt, aha)
    }

    private fun leanSide(t: Float) = if (hash01(seed + 61, (t / 13f).toInt()) < 0.5f) -1f else 1f

    private fun stepHands(life: ThinkLife, dt: Float, aha: Float) {
        val t = life.t
        chinSide = if (hash01(seed + 62, (t / 7.5f).toInt()) < 0.5f) 0 else 1   // ganti tangan sesekali
        finger.step(aha, dt)
        for (h in 0..1) {
            val sgn = if (h == 0) -1f else 1f
            val chin = h == chinSide
            var tx = sgn * 72f; var ty = 32f - 5f * life.breath                 // tergantung santai
            if (life.energy > 0.35f && chin) { tx = sgn * 25f; ty = 43f - 5f * life.pulse }  // menopang dagu, mengetuk
            if (life.drowsy > 0.5f) { tx = sgn * 24f; ty = 45f }                // terlipat
            if (aha > 0.2f) { tx = sgn * (if (chin) 80f else 74f); ty = if (chin) -34f else 22f }
            handX[h].step(x + tx + 3f * lifeDrift(t * 0.5f, seed + 70 + h), dt)
            handY[h].step(y + ty + 3f * lifeDrift(t * 0.6f, seed + 72 + h), dt)
        }
    }

    /**
     * Gambar robot dengan jangkar (pusat badan) di ([cx], [cy]); [u] = piksel per satuan lokal.
     * [hands] = tangan melayang, [floor] = pantulan cahaya di lantai.
     */
    fun draw(d: DrawScope, life: ThinkLife, skin: RobotSkin, cx: Float, cy: Float, u: Float, hands: Boolean, floor: Boolean) = with(d) {
        withTransform({ translate(cx, cy); scale(u, u, Offset.Zero) }) {
            val near = 1f - ((-y) / 40f).coerceIn(0f, 0.7f)
            if (floor) withTransform({ translate(x * 0.6f, FLOOR_Y); scale(1f, 0.16f, Offset.Zero) }) {
                glow(skin.aura, 0f, 0f, 92f, (0.34f + 0.3f * life.pulse) * near)
            }
            glow(skin.aura, x, y, 128f, 0.16f + 0.10f * life.breath + 0.22f * life.pulse + 0.15f * life.aha)
            drawAntenna(life, skin)
            withTransform({
                translate(x, y)
                rotate(lean.x, Offset(0f, 40f))
                scale(1f - 0.9f * squash.x, 1f + squash.x, Offset(0f, 52f))
            }) {
                for (s in -1..1 step 2) drawRoundRect(skin.ear, Offset(s * 61f - 6f, -17f), Size(12f, 32f), CornerRadius(6f))
                drawPath(skin.bodyPath, skin.body)
                withTransform({ rotate(-32f, Offset(-28f, -36f)) }) {
                    drawOval(skin.gloss, Offset(-42f, -42f), Size(28f, 10f))
                }
                drawFace(life, skin)
            }
            if (hands) for (h in 0..1) drawHand(skin, h)
        }
    }

    private fun DrawScope.drawAntenna(life: ThinkLife, skin: RobotSkin) {
        val a = lean.x * RAD
        val reach = 84f + 102f * squash.x                    // pangkal ikut puncak kepala saat badan memipih/meregang
        val bx = x + sin(a) * reach; val by = y + 40f - cos(a) * reach
        stemPath.rewind()
        stemPath.moveTo(bx, by)
        stemPath.quadraticTo(bx + (bulbX - bx) * 0.15f, by + (bulbY - by) * 0.65f, bulbX, bulbY)
        drawPath(stemPath, skin.shell, style = skin.stem)
        val lit = (0.18f + 0.95f * life.pulse + 0.7f * life.aha - 0.12f * life.drowsy).coerceIn(0.06f, 1f)
        glow(skin.amber, bulbX, bulbY, 16f + 20f * lit, 0.85f * lit)
        drawCircle(MenuColors.mix(skin.shellDeep, Amber, 0.25f + 0.75f * lit), 7f + 1.2f * lit, Offset(bulbX, bulbY))
        drawCircle(Color.White, 2.2f, Offset(bulbX - 2f, bulbY - 2.4f), alpha = 0.35f + 0.6f * lit)
        // "aha": sinar pendek di sekeliling bohlam
        val u = life.ahaAge / 0.7f
        if (u in 0f..1f) for (k in 0 until 7) {
            val ang = (-172f + k * 27.3f) * RAD
            val r0 = 13f + 12f * smooth01(u); val r1 = r0 + 7f * (1f - u)
            drawLine(Amber, Offset(bulbX + cos(ang) * r0, bulbY + sin(ang) * r0), Offset(bulbX + cos(ang) * r1, bulbY + sin(ang) * r1),
                     2.4f, StrokeCap.Round, alpha = 1f - u * u)
        }
    }

    private fun DrawScope.drawFace(life: ThinkLife, skin: RobotSkin) {
        val gx = life.gazeX.x.coerceIn(-1.1f, 1.1f); val gy = life.gazeY.x.coerceIn(-1.1f, 1.1f)
        val vx = gx * 3f; val vy = gy * 2f - 1f              // seluruh "kaca wajah" ikut menoleh
        drawRoundRect(skin.visor, Offset(-45f + vx, -28f + vy), Size(90f, 56f), CornerRadius(26f))
        drawRoundRect(skin.rim, Offset(-45f + vx, -28f + vy), Size(90f, 56f), CornerRadius(26f), style = skin.hair)
        // Mata gembira (∩ ∩) di paruh akhir "aha"; pergantian bentuk disamarkan kedipan.
        val age = life.ahaAge
        val happy = age in 0.62f..1.55f
        var o = open.x * (1f - life.blink)
        for (edge in 0..1) { val e = abs(age - if (edge == 0) 0.62f else 1.55f); if (e < 0.09f) o *= e / 0.09f }
        o = o.coerceIn(0f, 1.4f)
        val calmBrow = life.energy * (1f - life.aha)
        for (s in -1..1 step 2) {
            val side = s * gx
            val w = 11f * (1f - 0.14f * side)                 // mata di sisi lirikan tampak lebih sempit
            val ex = s * 18.5f + gx * 8.5f + vx; val ey = -3f + gy * 6f + vy
            if (happy) {
                val hh = 9f * o.coerceAtMost(1f)
                glow(skin.eyeGlow, ex, ey, 20f, 0.30f)
                drawArc(skin.eye, 200f, 140f, false, Offset(ex - 7.5f, ey - hh * 0.6f), Size(15f, hh * 1.7f + 1f), style = skin.smile)
            } else {
                val h = (18f * o).coerceAtLeast(2.4f)
                val cy = ey + (18f - h).coerceAtLeast(0f) * 0.16f
                glow(skin.eyeGlow, ex, cy, 21f, 0.34f * (0.35f + 0.65f * min(1f, o)))
                drawRoundRect(skin.eye, Offset(ex - w / 2, cy - h / 2), Size(w, h), CornerRadius(min(w, h) / 2))
                if (h > 9f) drawCircle(Color.White, 1.9f, Offset(ex - w * 0.18f, cy - h * 0.24f), alpha = 0.95f)
            }
            // Alis melengkung ramah: satu terangkat saat menimbang-nimbang, keduanya naik saat "aha"
            val raised = if ((s > 0) == (chinSide == 1)) calmBrow else 0f
            val ba = (0.85f - 1.1f * life.drowsy).coerceIn(0f, 1f) * 0.8f
            if (ba > 0.03f) {
                val by = (ey - 11.5f - 3f * raised - 2.5f * brow.x).coerceAtLeast(-24f + vy)
                val arch = 1.2f + 1.8f * raised + 1.2f * brow.x
                browPath.rewind()
                browPath.moveTo(ex - 5f, by + 0.9f * (1 - s) * calmBrow * 0.5f + arch * 0.5f)
                browPath.quadraticTo(ex, by - arch, ex + 5f, by + 0.9f * (1 + s) * calmBrow * 0.5f + arch * 0.5f)
                drawPath(browPath, skin.eye, alpha = ba, style = skin.brow)
            }
        }
        glow(skin.cheek, -31f + vx, 13f + vy, 11f, 0.30f + 0.35f * life.aha)
        glow(skin.cheek, 31f + vx, 13f + vy, 11f, 0.30f + 0.35f * life.aha)
        val mx = gx * 6f + vx; val my = 14f + gy * 2.5f + vy
        mouthPath.rewind()
        mouthPath.moveTo(mx - mouthW.x, my)
        mouthPath.quadraticTo(mx, my + mouthUp.x, mx + mouthW.x, my)
        mouthPath.quadraticTo(mx, my + mouthLow.x, mx - mouthW.x, my)
        mouthPath.close()
        drawPath(mouthPath, skin.eye)
        drawPath(mouthPath, skin.eye, style = skin.mouth)
    }

    private fun DrawScope.drawHand(skin: RobotSkin, h: Int) {
        withTransform({ translate(handX[h].x, handY[h].x) }) {
            val f = if (h == chinSide) finger.x else 0f
            if (f > 0.05f) {  // jari menunjuk ke atas: "aha!"
                drawLine(skin.shellDeep, Offset(0f, -4f), Offset(0f, -7f - 11f * f), 10.6f, StrokeCap.Round)
                drawLine(skin.shell, Offset(0f, -4f), Offset(0f, -7f - 11f * f), 8.4f, StrokeCap.Round)
            }
            drawCircle(skin.shellDeep, 12.4f, Offset(0f, 0.8f))
            drawCircle(skin.hand, 11.2f, Offset.Zero)
        }
    }
}

// ------------------------------------------------------------------ percikan dari antena ----------------

private const val MOTES = 26

/** Percikan cahaya dari bohlam (tiap token nyata) & gelembung kantuk. Kapasitas tetap, tanpa alokasi per frame. */
private class HeadMotes(private val seed: Int) {
    val px = FloatArray(MOTES); val py = FloatArray(MOTES)
    val vx = FloatArray(MOTES); val vy = FloatArray(MOTES)
    val age = FloatArray(MOTES) { 9f }; val span = FloatArray(MOTES) { 1f }
    val kind = IntArray(MOTES)
    private var next = 0; private var made = 0
    private var ticks = -1; private var ahas = -1; private var lastT = -1f; private var zAcc = 0f

    private fun spawn(x: Float, y: Float, k: Int, speed: Float) {
        val i = next; next = (next + 1) % MOTES; made++
        val a = (-90f + (hash01(seed, made) - 0.5f) * (if (k == 3) 60f else 200f)) * RAD
        val s = speed * (0.6f + 0.8f * hash01(seed + 1, made))
        px[i] = x; py[i] = y; vx[i] = cos(a) * s; vy[i] = sin(a) * s
        age[i] = 0f; span[i] = if (k == 3) 3.2f else 0.9f + 0.9f * hash01(seed + 2, made); kind[i] = k
    }

    fun update(life: ThinkLife, rig: RobotRig) {
        if (lastT < 0f) { ticks = life.ticks; ahas = life.ahas }
        val dt = if (lastT < 0f) 0f else (life.t - lastT).coerceIn(0f, 0.1f)
        lastT = life.t
        var n = min(3, life.ticks - ticks); ticks = life.ticks
        while (n-- > 0) spawn(rig.bulbX, rig.bulbY - 6f, made % 3, 58f)
        if (ahas != life.ahas) { ahas = life.ahas; repeat(9) { spawn(rig.bulbX, rig.bulbY - 6f, it % 3, 105f) } }
        if (life.drowsy > 0.6f) {
            zAcc += dt
            if (zAcc > 1.7f + 0.9f * hash01(seed + 3, made)) { zAcc = 0f; spawn(rig.x + 34f, rig.y - 46f, 3, 15f) }
        }
        val drag = kotlin.math.exp(-dt * 1.9f)
        for (i in 0 until MOTES) if (age[i] < span[i]) {
            age[i] += dt
            vx[i] = vx[i] * drag + 60f * dt * lifeNoise(life.t * 1.3f + i * 7f, seed + 4)
            vy[i] = if (kind[i] == 3) -13f else vy[i] * drag - 16f * dt      // terangkat pelan
            px[i] += vx[i] * dt; py[i] += vy[i] * dt
        }
    }
}

private const val WORD_SLOTS = 4
private const val WORD_LIFE = 4.2f

/** Kata kunci nyata yang keluar dari kepala, bergantian kiri/kanan. */
private class HeadWords {
    val text = arrayOfNulls<TextLayoutResult>(WORD_SLOTS)
    val age = FloatArray(WORD_SLOTS) { 99f }
    val side = IntArray(WORD_SLOTS)
    private var lastWord: String? = null
    private var made = 0
    private var gap = 9f
    private var lastT = -1f

    fun update(t: Float, words: List<String>, measurer: TextMeasurer, style: TextStyle) {
        val dt = if (lastT < 0f) 0f else (t - lastT).coerceIn(0f, 0.1f)
        lastT = t; gap += dt
        for (i in 0 until WORD_SLOTS) age[i] += dt
        val w = words.lastOrNull() ?: return
        if (w == lastWord || gap < 1.05f) return
        val slot = made % WORD_SLOTS
        if (age[slot] < WORD_LIFE) return
        text[slot] = measurer.measure(w, style, maxLines = 1)
        age[slot] = 0f; side[slot] = if (made % 2 == 0) 1 else -1
        lastWord = w; made++; gap = 0f
    }
}

@Composable
internal fun CharacterScene(c: ThinkClock, accent: Color, text: String, reduce: Boolean, modifier: Modifier) {
    val words = remember(text) { thinkKeywords(completeWords(text)) }
    val skin = remember(accent) { RobotSkin(accent) }
    val rig = remember(c) { RobotRig(c.life.seed) }
    val motes = remember(c) { HeadMotes(c.life.seed + 500) }
    val head = remember(c) { HeadWords() }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = remember { TextStyle(fontFamily = LiveFont, fontWeight = FontWeight.Medium, fontSize = 13.sp) }
    val dots = remember(accent) { arrayOf(Glow(Amber), Glow(skin.eye), Glow(accent)) }
    val ring = remember { Stroke(1.6f) }
    Canvas(modifier) {
        c.frame.longValue  // berlangganan frame (hanya menggambar ulang)
        val life = c.life
        val u = min(size.height / 222f, size.width / 260f)
        val cx = size.width / 2; val cy = size.height * 0.59f
        rig.update(life); motes.update(life, rig)
        rig.draw(this, life, skin, cx, cy, u, hands = true, floor = true)
        withTransform({ translate(cx, cy); scale(u, u, Offset.Zero) }) {
            for (i in 0 until MOTES) {
                val p = motes.age[i] / motes.span[i]
                if (p >= 1f) continue
                val o = Offset(motes.px[i], motes.py[i])
                if (motes.kind[i] == 3) {  // gelembung kantuk membesar lalu pecah
                    drawCircle(skin.eye, 2.5f + 6f * smooth01(p * 1.3f), o, alpha = 0.7f * min(1f, p * 6f) * smooth01((1f - p) * 9f), style = ring)
                } else {
                    val a = min(1f, p * 9f) * (1f - p)
                    glow(dots[motes.kind[i]], o.x, o.y, 8f, 0.8f * a)
                    drawCircle(Color.White, 1.7f * (1f - 0.5f * p), o, alpha = a)
                }
            }
        }
        if (reduce) return@Canvas
        head.update(life.t, words, measurer, style)
        val inner = 92f * u; val edge = 6.dp.toPx()
        val room = size.width / 2 - inner - edge
        if (room > 40.dp.toPx()) for (i in 0 until WORD_SLOTS) {
            val tl = head.text[i] ?: continue
            val p = head.age[i] / WORD_LIFE
            if (p >= 1f) continue
            val s = min(1f, room / tl.size.width) * (0.8f + 0.2f * smooth01(p * 5f))
            if (s < 0.45f) continue
            val sgn = head.side[i]
            val wpx = tl.size.width * s
            val slack = (room - wpx).coerceAtLeast(0f)
            val near = cx + sgn * (inner + slack * (0.15f + 0.45f * smooth01(p)))       // menjauh dari kepala
            val left = if (sgn > 0) near else near - wpx
            val y = cy + u * (12f - 96f * smooth01(p * 0.9f)) + u * 4f * lifeNoise(life.t * 0.7f + i * 5f, 7)
            val a = smooth01(p * 7f) * smooth01((1f - p) * 2.6f)
            val fresh = 1f - smooth01(p * 2.2f)
            withTransform({ translate(left, y); scale(s, s, Offset.Zero) }) {
                drawText(tl, color = if (fresh > 0.02f) MenuColors.mix(THINK_TEXT, Amber, fresh) else THINK_TEXT, alpha = a)
            }
        }
    }
}

/** Robot mini untuk ikon status "berpikir" ([AgentAnimation]): selalu sibuk, tanpa tangan & kata. */
internal fun DrawScope.miniRobot(life: ThinkLife, rig: RobotRig, skin: RobotSkin) {
    rig.update(life)
    val u = size.minDimension / 178f
    rig.draw(this, life, skin, size.width / 2, size.height * 0.60f, u, hands = false, floor = false)
}
