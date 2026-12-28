package id.codingserver.android.ui.agent

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// =====================================================================================
// "Mesin hidup" animasi berpikir (murni Kotlin, tanpa Compose → diuji di ThinkLifeTest).
// Semua gaya memakai satu ThinkLife: napas tak teratur, kedipan & lirikan acak, impuls saat teks pikiran ASLI tiba,
// "aha" di akhir kalimat, lalu tenang → mengantuk bila aliran berhenti. Hasil hanya bergantung pada benih, waktu,
// dan teks yang masuk; pegas & peluruhan dihitung eksak per dt sehingga sama di 30/60/120 fps.
// =====================================================================================

// ------------------------------------------------------------------ derau & jadwal acak (fungsi murni) ----

/** Acak 0..1 deterministik dari benih & indeks (finalizer murmur3). */
internal fun hash01(seed: Int, n: Int): Float {
    var h = seed * -0x61c88647 + n * 0x165667b1
    h = h xor (h ushr 16); h *= -0x7a143595
    h = h xor (h ushr 13); h *= -0x3d4d51cb
    h = h xor (h ushr 16)
    return (h ushr 8) / 16777216f
}

internal fun smooth01(x: Float): Float {
    val v = x.coerceIn(0f, 1f)
    return v * v * (3f - 2f * v)
}

/** Value-noise 1D halus, −1..1. */
internal fun lifeNoise(t: Float, seed: Int): Float {
    val i = floor(t)
    val f = t - i
    val u = f * f * f * (f * (f * 6f - 15f) + 10f)
    val a = hash01(seed, i.toInt()); val b = hash01(seed, i.toInt() + 1)
    return (a + (b - a) * u) * 2f - 1f
}

/** Derau dua oktaf: gerak melayang yang tidak pernah berulang, −1..1. */
internal fun lifeDrift(t: Float, seed: Int): Float = 0.68f * lifeNoise(t, seed) + 0.32f * lifeNoise(t * 2.17f + 19.3f, seed + 101)

private const val BLINK_CELL = 3.7f
internal const val BLINK_SECS = 0.19f

private fun blinkShape(u: Float): Float = when {
    u <= 0f || u >= BLINK_SECS -> 0f
    u < 0.07f -> smooth01(u / 0.07f)                       // menutup cepat
    u < 0.09f -> 1f
    else -> 1f - smooth01((u - 0.09f) / (BLINK_SECS - 0.09f))  // membuka lebih pelan
}

private fun blinkIn(seed: Int, cell: Int, t: Float): Float {
    if (cell < 0) return 0f
    val u = t - (cell + 0.08f + 0.8f * hash01(seed, cell)) * BLINK_CELL
    val v = blinkShape(u)
    return if (hash01(seed + 77, cell) < 0.24f) max(v, blinkShape(u - 0.27f)) else v  // kadang kedip ganda
}

/** Kelopak mata pada detik [t]: 0 = terbuka, 1 = tertutup. Selang antar kedipan tidak teratur (±0,8–6 dtk). */
internal fun blinkAt(seed: Int, t: Float): Float {
    val c = floor(t / BLINK_CELL).toInt()
    return max(blinkIn(seed, c, t), blinkIn(seed, c - 1, t))
}

private const val GAZE_CELL = 1.25f

/** Nomor lirikan yang berlaku pada detik [t]; berganti di saat yang tidak teratur (±0,25–2,2 dtk). */
internal fun gazeCell(seed: Int, t: Float): Int {
    val i = floor(t / GAZE_CELL).toInt()
    return if (t >= (i + 0.1f + 0.8f * hash01(seed + 5, i)) * GAZE_CELL) i else i - 1
}

/** Suasana hati: teks mengalir → fokus; jeda → tenang (melihat sekeliling); lama berhenti → mengantuk. */
internal enum class LifeMood { FOCUS, CALM, DROWSY }

/** Pembaruan server ±1×/dtk, jadi jeda < 2,2 dtk masih dianggap mengalir. */
internal const val FOCUS_SECS = 2.2f
internal const val DROWSY_SECS = 9f

/** [quiet] = detik sejak teks terakhir (atau sejak tampil bila belum ada teks). */
internal fun moodFor(quiet: Float, hasText: Boolean): LifeMood = when {
    quiet >= DROWSY_SECS -> LifeMood.DROWSY
    hasText && quiet < FOCUS_SECS -> LifeMood.FOCUS
    else -> LifeMood.CALM
}

/** Besar impuls 0..1 dari jumlah karakter baru: 1 token ≈ 0,1; satu kalimat ≈ 0,8. */
internal fun burstStrength(chars: Int): Float = if (chars <= 0) 0f else 1f - exp(-chars / 42f)

internal const val AHA_SECS = 1.7f

/** Selubung "aha" 0..1: naik sekejap, bertahan, lalu mereda. */
internal fun ahaEnvelope(age: Float): Float = when {
    age < 0f || age >= AHA_SECS -> 0f
    age < 0.12f -> smooth01(age / 0.12f)
    age < 1.1f -> 1f
    else -> 1f - smooth01((age - 1.1f) / (AHA_SECS - 1.1f))
}

// ------------------------------------------------------------------ teks yang baru tiba -------------------

/**
 * Bagian yang benar-benar baru dari isi pikiran. Server hanya mengirim EKOR teks (1500 karakter untuk Agent, 700
 * untuk Uji Model), jadi panjangnya berhenti bertambah walau teks masih mengalir: cocokkan ujung teks lama.
 */
internal fun thoughtDelta(prev: String, now: String): String {
    if (now.isEmpty() || now == prev) return ""
    if (prev.isEmpty()) return now
    if (now.startsWith(prev)) return now.substring(prev.length)
    val key = prev.takeLast(40)
    val i = now.lastIndexOf(key)
    return if (i >= 0) now.substring(i + key.length) else now
}

/** Teks [now] bukan lanjutan [prev] (sesi pikiran baru)? */
internal fun isNewThought(prev: String, now: String): Boolean =
    prev.isNotEmpty() && (now.isEmpty() || (!now.startsWith(prev) && !now.contains(prev.takeLast(40))))

/** Jumlah kalimat/baris yang selesai di dalam [delta]; [before] = teks sebelumnya (tanda titik bisa tiba lebih dulu). */
internal fun sentenceEnds(before: String, delta: String): Int {
    val s = before.takeLast(2) + delta
    val from = s.length - delta.length
    var n = 0
    for (i in max(from, 1) until s.length) {
        if (!s[i].isWhitespace()) continue
        val p = s[i - 1]
        when {
            p == '.' && i >= 2 && s[i - 2].isDigit() -> Unit  // "1. " = penanda daftar, bukan akhir kalimat
            p == '.' || p == '!' || p == '?' || p == '…' -> n++
            s[i] == '\n' && !p.isWhitespace() -> n++
        }
    }
    return n
}

// ------------------------------------------------------------------ pegas ---------------------------------

/** Pegas teredam (solusi eksak per langkah, stabil untuk dt berapa pun). [w] rad/dtk, [z] < 1 rasio redaman. */
internal class Spring(private val w: Float, private val z: Float, var x: Float = 0f) {
    var v = 0f
    private val zw = z * w
    private val wd = w * sqrt(1f - z * z)

    fun step(target: Float, dt: Float): Float {
        if (dt <= 0f) return x
        val e = exp(-zw * dt); val c = cos(wd * dt); val s = sin(wd * dt)
        val d = x - target
        val k = (v + zw * d) / wd
        x = target + e * (d * c + k * s)
        v = e * (v * c - (zw * k + wd * d) * s)
        return x
    }

    fun set(value: Float) { x = value; v = 0f }
}

/** Faktor pendekatan eksponensial yang tidak bergantung frame rate. */
internal fun approach(dt: Float, rate: Float): Float = 1f - exp(-dt * rate)

// ------------------------------------------------------------------ mesin ---------------------------------

/**
 * Keadaan "makhluk" yang sedang berpikir. [feed] dipanggil saat teks nyata tiba, [advance] tiap frame.
 * Penghitung [ticks], [arrivals], [ahas] hanya naik: adegan membandingkannya untuk memicu partikel sekali saja.
 */
internal class ThinkLife(val seed: Int) {
    /** Detik sejak tampil. */ var t = 0f; private set
    /** Waktu yang mengalir lebih cepat saat aktif, melambat saat mengantuk. */ var flow = 0f; private set
    /** 0..1 seberapa aktif teks bertambah. */ var energy = 0f; private set
    /** 0..1 mengantuk karena aliran lama berhenti. */ var drowsy = 0f; private set
    /** 0..1 napas (tarik lebih cepat dari hembus, dalamnya berubah-ubah). */ var breath = 0f; private set
    /** Simpangan pegas tiap impuls, ±−1..1. */ val burst = Spring(11f, 0.3f)
    /** 0..1 cahaya impuls yang meluruh. */ var pulse = 0f; private set
    /** Detik sejak "aha" terakhir. */ var ahaAge = 99f; private set
    val aha: Float get() = ahaEnvelope(ahaAge)
    /** Lirikan −1..1 (x kanan, y bawah). */ val gazeX = Spring(26f, 0.78f)
    val gazeY = Spring(26f, 0.78f)
    /** 0 terbuka … 1 tertutup. */ var blink = 0f; private set
    /** Posisi baca 0..1 sepanjang baris yang sedang tiba. */ var readPos = 0f; private set
    var mood = LifeMood.CALM; private set
    /** Tetap fokus tanpa aliran teks (ikon status kecil). */ var alwaysBusy = false

    var ticks = 0; private set
    var arrivals = 0; private set
    var lastStrength = 0f; private set
    var ahas = 0; private set
    /** Kalimat selesai sejak pikiran ini dimulai. */ var notes = 0; private set

    private var quiet = 0f
    private var hasText = false
    private var pending = 0f
    private var tickAcc = 0f
    private var nextTick = 4f
    private var breathPhase = 0f

    /** Sesi pikiran baru: catatan dihitung dari nol. */
    fun newThought() { notes = 0; hasText = false; pending = 0f; readPos = 0f }

    /** [chars] karakter baru tiba, memuat [sentences] akhir kalimat. */
    fun feed(chars: Int, sentences: Int = 0) {
        if (chars <= 0) return
        quiet = 0f; hasText = true
        arrivals++
        lastStrength = burstStrength(chars)
        burst.v += 10f * lastStrength
        pulse = min(1f, pulse + 0.75f * lastStrength)
        pending = min(400f, pending + chars)
        if (sentences > 0) {
            notes += sentences
            if (ahaAge > 2.8f) { ahaAge = 0f; ahas++ }
        }
    }

    fun advance(dt: Float) {
        if (dt <= 0f) return
        t += dt; quiet += dt; ahaAge += dt
        if (alwaysBusy) { quiet = 0f; hasText = true }
        mood = moodFor(quiet, hasText)
        val eTarget = if (mood == LifeMood.FOCUS) 1f else 0f
        energy += (eTarget - energy) * approach(dt, if (eTarget > energy) 4f else 1.3f)
        val dTarget = if (mood == LifeMood.DROWSY) 1f else 0f
        drowsy += (dTarget - drowsy) * approach(dt, if (dTarget > drowsy) 0.7f else 6f)  // bangun lebih cepat
        flow += dt * (1f + 0.7f * energy - 0.55f * drowsy)
        // Kiriman yang datang sekaligus (±1×/dtk) dicerna bertahap → "token" terasa mengalir, bukan metronom.
        if (pending > 0f) {
            val eaten = min(pending, (14f + pending * 1.5f) * dt)
            pending -= eaten
            readPos += eaten / 46f
            if (readPos >= 1f) readPos -= floor(readPos)
            tickAcc += eaten
            while (tickAcc >= nextTick) {
                tickAcc -= nextTick
                ticks++
                nextTick = 3f + 8f * hash01(seed + 31, ticks)
                burst.v += 0.9f
                pulse = min(1f, pulse + 0.16f)
            }
        }
        pulse *= exp(-dt * 3.2f)
        if (alwaysBusy) pulse = max(pulse, 0.32f + 0.32f * lifeDrift(t * 0.9f, seed + 33))
        burst.step(0f, dt)
        // Napas: laju per suasana, digoyang derau; kedalaman tiap tarikan berbeda.
        val rate = 0.23f + 0.13f * energy - 0.09f * drowsy
        breathPhase += dt * rate * (1f + 0.3f * lifeDrift(t * 0.4f, seed + 3))
        val cyc = floor(breathPhase).toInt(); val f = breathPhase - cyc
        val depth = 0.72f + 0.28f * hash01(seed + 9, cyc)
        breath = depth * if (f < 0.4f) smooth01(f / 0.4f) else 1f - smooth01((f - 0.4f) / 0.6f)
        blink = blinkAt(seed + 11, t)
        stepGaze(dt)
    }

    private fun stepGaze(dt: Float) {
        val cell = gazeCell(seed, t)
        val a = hash01(seed + 21, cell); val b = hash01(seed + 22, cell); val k = hash01(seed + 23, cell)
        val gx: Float; val gy: Float
        when (mood) {
            LifeMood.FOCUS -> if (k < 0.5f) {  // mengingat-ingat: menatap ke atas-samping
                gx = (if (a < 0.5f) -1f else 1f) * (0.35f + 0.55f * b); gy = -0.55f - 0.4f * a
            } else {                            // mengikuti teks yang tiba di panel bawah
                gx = -0.7f + 1.4f * readPos; gy = 0.7f + 0.2f * a
            }
            LifeMood.CALM -> if (k < 0.3f) { gx = 0f; gy = 0f } else { gx = a * 1.9f - 0.95f; gy = b * 1.1f - 0.6f }
            LifeMood.DROWSY -> { gx = (a - 0.5f) * 0.3f; gy = 0.55f }
        }
        val lift = aha  // "aha": menatap pengguna
        gazeX.step(gx * (1f - lift) + 0.05f * lifeNoise(t * 3f, seed + 41), dt)
        gazeY.step(gy * (1f - lift) - 0.1f * lift + 0.05f * lifeNoise(t * 3f, seed + 42), dt)
    }

    /** Pose diam yang enak dilihat untuk "Hapus animasi": sedang fokus, mata terbuka, tidak di tengah impuls. */
    fun settle() {
        alwaysBusy = true
        var n = 0
        while (n < 1200 && (n < 240 || blink > 0f || gazeY.x > -0.3f || breath < 0.4f)) { advance(1f / 60f); n++ }
        pulse = 0.35f
        burst.set(0f)
    }
}
