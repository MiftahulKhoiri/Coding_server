package id.codingserver.android

import id.codingserver.android.ui.agent.AHA_SECS
import id.codingserver.android.ui.agent.BLINK_SECS
import id.codingserver.android.ui.agent.DROWSY_SECS
import id.codingserver.android.ui.agent.FOCUS_SECS
import id.codingserver.android.ui.agent.LifeMood
import id.codingserver.android.ui.agent.NeuroSim
import id.codingserver.android.ui.agent.RobotRig
import id.codingserver.android.ui.agent.Spring
import id.codingserver.android.ui.agent.ThinkLife
import id.codingserver.android.ui.agent.ahaEnvelope
import id.codingserver.android.ui.agent.blinkAt
import id.codingserver.android.ui.agent.buildNeuralNet
import id.codingserver.android.ui.agent.burstStrength
import id.codingserver.android.ui.agent.completeWords
import id.codingserver.android.ui.agent.gazeCell
import id.codingserver.android.ui.agent.grownCount
import id.codingserver.android.ui.agent.hash01
import id.codingserver.android.ui.agent.isNewThought
import id.codingserver.android.ui.agent.lifeDrift
import id.codingserver.android.ui.agent.lifeNoise
import id.codingserver.android.ui.agent.moodFor
import id.codingserver.android.ui.agent.sentenceEnds
import id.codingserver.android.ui.agent.thinkKeywords
import id.codingserver.android.ui.agent.thoughtDelta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Mesin hidup animasi berpikir: deterministik, halus, tidak bergantung frame rate, dan hanya bereaksi pada teks nyata. */
class ThinkLifeTest {
    private fun ThinkLife.run(secs: Float, fps: Int = 60) = repeat((secs * fps).toInt()) { advance(1f / fps) }

    // ---- derau & jadwal acak

    @Test fun noiseIsDeterministicBoundedAndSmooth() {
        var prev = lifeDrift(0f, 9)
        for (k in 1..6000) {
            val t = k / 60f
            val v = lifeDrift(t, 9)
            assertTrue(v in -1f..1f && hash01(9, k) in 0f..1f)
            assertTrue("melompat di $t", abs(v - prev) < 0.15f)
            prev = v
        }
        assertEquals(lifeNoise(12.34f, 5), lifeNoise(12.34f, 5), 0f)
        assertNotEquals(lifeNoise(12.34f, 5), lifeNoise(12.34f, 6))
    }

    @Test fun blinksAreIrregularAndShort() {
        val starts = ArrayList<Float>()
        var closed = 0; var prev = 0f; val n = 60 * 240
        for (k in 0 until n) {
            val t = k / 60f; val b = blinkAt(3, t)
            assertTrue(b in 0f..1f)
            if (b > 0f && prev == 0f) starts += t
            if (b > 0.5f) closed++
            prev = b
        }
        assertTrue("${starts.size} kedipan / 4 menit", starts.size in 50..100)
        assertTrue(closed / n.toFloat() < 0.08f)                      // mata hampir selalu terbuka
        val gaps = starts.zipWithNext { a, b -> b - a }
        assertTrue(gaps.max() > 4.5f && gaps.min() < 1.5f)            // tidak berirama tetap
        assertTrue(gaps.min() > BLINK_SECS)
    }

    @Test fun gazeChangesAtIrregularTimes() {
        val at = (0 until 60 * 60).map { gazeCell(4, it / 60f) }
        assertEquals(at, at.sorted())
        val holds = at.groupingBy { it }.eachCount().values.drop(1).dropLast(1)
        assertTrue(holds.max() > 1.7f * holds.min())
    }

    // ---- teks yang tiba

    @Test fun deltaHandlesAppendWindowAndNewThought() {
        assertEquals(" main.py", thoughtDelta("Baca", "Baca main.py"))
        assertEquals("Baca", thoughtDelta("", "Baca"))
        assertEquals("", thoughtDelta("Baca", "Baca"))
        assertEquals("", thoughtDelta("Baca", ""))
        // Server hanya mengirim 1500 karakter terakhir: panjang tetap, tetapi teks barunya tetap ditemukan.
        val full = (1..600).joinToString(" ") { "kata$it" }
        val a = full.substring(0, 3000).takeLast(1500); val b = full.substring(0, 3057).takeLast(1500)
        assertEquals(a.length, b.length)
        assertEquals(full.substring(3000, 3057), thoughtDelta(a, b))
        assertFalse(isNewThought(a, b))
        assertTrue(isNewThought(a, "Sekarang langkah lain."))
        assertTrue(isNewThought(a, ""))
        assertFalse(isNewThought("", "Baca"))
    }

    @Test fun sentenceEndsCountOnlyRealEnds() {
        assertEquals(1, sentenceEnds("", "Baca berkas. Lalu"))
        assertEquals(1, sentenceEnds("Baca berkas.", " Lalu"))              // titik tiba di kiriman sebelumnya
        assertEquals(0, sentenceEnds("Baca main", ".py lalu uji"))          // nama file
        assertEquals(0, sentenceEnds("", "1. "))                            // penanda daftar
        assertEquals(2, sentenceEnds("", "Benar? Ya! Uji"))
        assertEquals(1, sentenceEnds("", "Langkah satu\nLangkah"))
        assertEquals(1, sentenceEnds("", "Selesai.\n\nLanjut"))             // baris kosong tidak dihitung ganda
    }

    @Test fun keywordsNeverShowHalfTypedWord() {
        assertEquals("Saya ", completeWords("Saya memba"))
        assertEquals("", completeWords("memba"))
        assertEquals("Saya membaca ", completeWords("Saya membaca "))
        assertFalse("memba" in thinkKeywords(completeWords("Periksa parser memba")))
    }

    // ---- pegas & frame rate

    @Test fun springIsStableAndFrameRateIndependent() {
        val a = Spring(15f, 0.3f); val b = Spring(15f, 0.3f)
        a.v = 5f; b.v = 5f
        repeat(120) { a.step(1f, 1f / 120f) }
        repeat(10) { b.step(1f, 0.1f) }
        assertEquals(a.x, b.x, 1e-3f)
        val c = Spring(20f, 0.2f); c.v = 100f
        repeat(50) { c.step(2f, 0.5f) }                 // langkah besar tidak meledak
        assertEquals(2f, c.x, 1e-3f)
    }

    @Test fun lifeIsDeterministicAndFrameRateIndependent() {
        fun life(fps: Int): ThinkLife {
            val l = ThinkLife(42)
            repeat(5) { l.feed(50, if (it % 2 == 0) 1 else 0); l.run(1f, fps) }
            l.run(1f, fps)
            return l
        }
        val a = life(60); val b = life(60)
        assertEquals(a.breath, b.breath, 0f); assertEquals(a.gazeX.x, b.gazeX.x, 0f); assertEquals(a.ticks, b.ticks)
        for (o in listOf(life(30), life(120))) {
            assertEquals(a.energy, o.energy, 0.02f)
            assertEquals(a.breath, o.breath, 0.05f)
            assertEquals(a.flow, o.flow, 0.05f)
            assertEquals(a.ahas, o.ahas)
            assertTrue(abs(a.ticks - o.ticks) <= 2)
        }
        assertNotEquals(a.breath, ThinkLife(43).also { it.run(6f) }.breath)
    }

    // ---- suasana hati & reaksi

    @Test fun moodFollowsStream() {
        assertEquals(LifeMood.CALM, moodFor(0f, false))
        assertEquals(LifeMood.FOCUS, moodFor(1.2f, true))
        assertEquals(LifeMood.CALM, moodFor(FOCUS_SECS, true))
        assertEquals(LifeMood.DROWSY, moodFor(DROWSY_SECS, true))
        assertEquals(LifeMood.DROWSY, moodFor(DROWSY_SECS, false))

        val l = ThinkLife(7)
        repeat(5) { l.feed(40); l.run(1f) }             // kiriman 1×/dtk seperti server
        assertTrue(l.energy > 0.9f && l.drowsy < 0.01f)
        val e0 = l.energy; l.advance(1f / 60f)
        assertTrue(abs(l.energy - e0) < 0.1f)           // peralihan halus
        l.run(6f)
        assertEquals(LifeMood.CALM, l.mood); assertTrue(l.energy < 0.05f && l.drowsy < 0.05f)
        l.run(10f)
        assertEquals(LifeMood.DROWSY, l.mood); assertTrue(l.drowsy > 0.9f)
        assertTrue(l.gazeY.x > 0.3f)                    // menunduk
        l.feed(30); l.run(0.8f)
        assertEquals(LifeMood.FOCUS, l.mood); assertTrue("cepat terbangun", l.drowsy < 0.05f)
    }

    @Test fun impulsesOnlyComeFromRealText() {
        val l = ThinkLife(7)
        l.run(20f)
        assertEquals(0, l.ticks); assertEquals(0, l.arrivals); assertEquals(0, l.ahas)
        assertEquals(0f, l.pulse, 0f)
        l.feed(0); assertEquals(0, l.arrivals)
        l.feed(60)
        assertEquals(1, l.arrivals); assertTrue(l.pulse > 0.4f)
        l.run(2.5f)
        assertTrue("${l.ticks} denyut dari 60 karakter", l.ticks in 5..20)
        l.run(3f)
        assertTrue(l.pulse < 0.01f && abs(l.burst.x) < 0.01f)   // mereda kembali diam
    }

    @Test fun biggerArrivalsPushHarder() {
        assertEquals(0f, burstStrength(0), 0f)
        assertTrue(burstStrength(4) < 0.15f && burstStrength(400) > 0.99f)
        fun peak(chars: Int): Float { val l = ThinkLife(1); l.feed(chars); var m = 0f; repeat(12) { l.advance(1f / 60f); m = maxOf(m, l.burst.x) }; return m }
        assertTrue("${peak(80)} vs ${peak(10)}", peak(80) > 1.8f * peak(10))
        assertTrue(peak(5000) < 1.5f)
    }

    @Test fun ahaAtSentenceEndButNotTooOften() {
        assertEquals(0f, ahaEnvelope(-1f), 0f); assertEquals(1f, ahaEnvelope(0.5f), 0f); assertEquals(0f, ahaEnvelope(AHA_SECS), 0f)
        val l = ThinkLife(1)
        l.run(1f); l.feed(20, 1); l.run(0.5f)
        assertEquals(1, l.ahas); assertTrue(l.aha > 0.9f)
        l.feed(20, 1); l.run(0.5f)
        assertEquals("jangan melompat terus", 1, l.ahas); assertEquals(2, l.notes)
        l.run(3f); l.feed(20, 1)
        assertEquals(2, l.ahas); assertEquals(3, l.notes)
        l.newThought(); assertEquals(0, l.notes)
    }

    @Test fun breathingIsIrregular() {
        val l = ThinkLife(5)
        val tops = ArrayList<Pair<Float, Float>>()
        var a = 0f; var b = 0f
        repeat(60 * 90) { l.advance(1f / 60f); if (b > a && b > l.breath) tops += l.t to b; a = b; b = l.breath }
        val periods = tops.zipWithNext { p, q -> q.first - p.first }
        assertTrue("${tops.size} napas", tops.size in 9..30)
        assertTrue(periods.max() > 1.15f * periods.min())
        assertTrue(tops.maxOf { it.second } - tops.minOf { it.second } > 0.08f)
    }

    @Test fun settledPoseIsPleasant() {
        for (seed in listOf(1, 71, "pratinjau".hashCode(), "chat:7".hashCode())) {
            val l = ThinkLife(seed); l.settle()
            assertEquals("mata terbuka (benih $seed)", 0f, l.blink, 0f)
            assertTrue(l.energy > 0.9f && l.drowsy == 0f && l.aha == 0f && l.gazeY.x <= -0.3f)
        }
    }

    // ---- robot & neuron

    @Test fun robotStaysOnStage() {
        val l = ThinkLife(11); val rig = RobotRig(11)
        var minY = 0f; var maxY = 0f
        for (k in 0 until 60 * 60) {
            if (k < 60 * 25 && k % 60 == 0) l.feed(70, if (k % 180 == 0) 1 else 0)
            l.advance(1f / 60f); rig.update(l)
            assertTrue(abs(rig.x) < 10f && abs(rig.bulbX) < 60f)
            assertTrue("bohlam ${rig.bulbY}", rig.bulbY in -135f..-40f)
            for (h in 0..1) assertTrue(abs(rig.handX[h].x) < 110f && rig.handY[h].x in -80f..75f)
            minY = minOf(minY, rig.y); maxY = maxOf(maxY, rig.y)
        }
        assertTrue("lompat $minY … $maxY", minY < -12f && minY > -32f && maxY < 20f)
    }

    @Test fun neuronImpulseSpreadsThenDiesOut() {
        val net = buildNeuralNet(3); val sim = NeuroSim(net, 3)
        val t = 80f; val n = grownCount(t)
        sim.excite(1, 1f, 3, n, t)
        val first = sim.sparks.size
        assertTrue(first in 1..3)
        var most = 0; val lit = HashSet<Int>()
        repeat(60 * 8) {
            sim.step(1f / 60f, n, t, rest = 0f)
            most = maxOf(most, sim.sparks.size)
            for (i in sim.glow.indices) if (sim.glow[i] > 0.3f) lit += i
        }
        assertTrue("menyebar ke ${lit.size} neuron", lit.size >= 8)
        assertTrue(most in first..46)
        assertTrue("padam sendiri", sim.sparks.isEmpty())
    }
}
