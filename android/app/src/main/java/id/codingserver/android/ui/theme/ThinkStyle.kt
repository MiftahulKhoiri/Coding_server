package id.codingserver.android.ui.theme

/**
 * Gaya animasi "berpikir" di layar Live (AI Agent, AI Chat, Uji Model). Panggung gelap & panel "ISI PIKIRAN"
 * sama untuk semua gaya; yang berbeda hanya animasi di area atas.
 */
enum class ThinkStyle(val key: String, val label: String, val subtitle: String) {
    AUTO("auto", "Berganti otomatis", "Gaya dipilih bergiliran"),
    NEURAL("neural", "Jaringan neuron", "Gaya sekarang"),
    ORBIT("orbit", "Orbit", "Inti berdenyut + partikel"),
    WAVE("wave", "Gelombang", "Equalizer mengikuti stream"),
    CONSTELLATION("constellation", "Konstelasi", "Bintang tersambung per langkah"),
    KEYWORDS("keywords", "Kata kunci mengalir", "Kata dari isi pikiran"),
    BUBBLE("bubble", "Gelembung pikiran", "Paling ringan");

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: AUTO
        /** Gaya nyata (tanpa AUTO), urutan tetap — dipakai rotasi otomatis. */
        val concrete: List<ThinkStyle> = entries.filter { it != AUTO }
    }
}

/** Kapan gaya berganti bila [ThinkStyle.AUTO]. */
enum class ThinkRotate(val key: String, val label: String) {
    PER_TASK("task", "Tiap tugas"), PER_STEP("step", "Tiap langkah"), EVERY_10S("10s", "Tiap 10 dtk");

    companion object { fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: PER_TASK }
}

/** Pilihan animasi berpikir yang sedang dipakai (diisi CodingServerTheme, berubah live tanpa restart). */
data class ThinkPrefs(val style: ThinkStyle = ThinkStyle.AUTO, val rotate: ThinkRotate = ThinkRotate.PER_TASK)

val LocalThinkPrefs = androidx.compose.runtime.staticCompositionLocalOf { ThinkPrefs() }

/** Selang ganti gaya untuk [ThinkRotate.EVERY_10S]. */
const val THINK_ROTATE_SECONDS = 10

private fun mix32(x: Int): Int {  // finalizer murmur3: sebar bit hash agar pilihan merata
    var h = x
    h = h xor (h ushr 16); h *= -0x7a143595
    h = h xor (h ushr 13); h *= -0x3d4d51cb
    return h xor (h ushr 16)
}

/** Hash stabil (String.hashCode deterministik di JVM) → indeks 0 until [n]. */
fun stableIndex(key: String, n: Int): Int = Math.floorMod(mix32(key.hashCode()), n)

/**
 * Pilih gaya yang tampil. Murni & deterministik: input sama → gaya sama (tidak berubah saat recomposition / rotasi
 * layar). [key] = id task (atau id percakapan/run untuk AI Chat/Uji Model), [step] = nomor langkah,
 * [tick] = jumlah selang 10 dtk yang sudah lewat sejak adegan berpikir tampil.
 */
fun pickThinkStyle(prefs: ThinkPrefs, key: String, step: Int, tick: Int): ThinkStyle {
    if (prefs.style != ThinkStyle.AUTO) return prefs.style
    val all = ThinkStyle.concrete
    return when (prefs.rotate) {
        ThinkRotate.PER_TASK -> all[stableIndex(key, all.size)]
        ThinkRotate.PER_STEP -> all[stableIndex("$key#$step", all.size)]
        ThinkRotate.EVERY_10S -> all[Math.floorMod(stableIndex(key, all.size) + tick, all.size)]
    }
}
