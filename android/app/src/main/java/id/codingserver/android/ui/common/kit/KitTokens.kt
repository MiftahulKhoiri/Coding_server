package id.codingserver.android.ui.common.kit

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import id.codingserver.android.ui.home.MenuColors
import id.codingserver.android.ui.home.isDarkScheme

/** Ukuran & bentuk bersama. Layar tidak menulis angka dp sendiri untuk jarak luar, sudut, dan target sentuh. */
object Kit {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp

    /** Tepi kiri/kanan isi layar. */
    val gutter = 16.dp
    /** Jarak dalam kartu & baris. */
    val inset = 16.dp
    /** Target sentuh minimum. */
    val touch = 48.dp
    /** Kotak ikon di awal baris. */
    val tile = 40.dp

    // Makin besar bidangnya makin besar sudutnya: panel bawah > kartu > tombol/kolom isian > sumur di dalam kartu.
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val cardShape = RoundedCornerShape(20.dp)
    val controlShape = RoundedCornerShape(14.dp)
    val wellShape = RoundedCornerShape(10.dp)
    val pillShape = RoundedCornerShape(50)

    /** Durasi gerak (md). Skala animasi sistem "mati" otomatis menonaktifkan semua animasi Compose. */
    const val FAST = 120
    const val NORMAL = 180
}

/** Makna warna status. Hanya untuk menyampaikan keadaan, bukan hiasan. */
enum class Tone { NEUTRAL, ACCENT, OK, WARN, ERROR }

data class ToneColors(val fg: Color, val bg: Color)

/** Warna status yang selalu lolos kontras WCAG AA terhadap latarnya (fungsi murni; diuji di KitTest). */
object ToneMath {
    fun base(tone: Tone, primary: Color, neutral: Color, error: Color): Color = when (tone) {
        Tone.NEUTRAL -> neutral
        Tone.ACCENT -> primary
        Tone.OK -> Color(0xFF34A853)
        Tone.WARN -> Color(0xFFF9A825)
        Tone.ERROR -> error
    }

    fun of(tone: Tone, dark: Boolean, primary: Color, neutral: Color, error: Color, surface: Color): ToneColors {
        val b = base(tone, primary, neutral, error)
        val bg = MenuColors.mix(surface, b, if (dark) 0.18f else 0.14f)
        return ToneColors(MenuColors.ensureContrast(b, bg), bg)
    }
}

/** Warna untuk [StatusPill], [NoticeBar], dan kotak ikon bernada. */
@Composable
fun toneColors(tone: Tone): ToneColors {
    val cs = MaterialTheme.colorScheme
    return ToneMath.of(tone, isDarkScheme(), cs.primary, cs.onSurfaceVariant, cs.error, cs.surfaceContainer)
}

/** Warna aksen untuk TEKS di atas kartu (aksen terang seperti Kuning digelapkan sampai terbaca). */
@Composable
fun accentText(): Color {
    val cs = MaterialTheme.colorScheme
    return MenuColors.ensureContrast(cs.primary, cs.surfaceContainer)
}

/** Warna bahaya untuk teks di atas kartu. */
@Composable
fun dangerText(): Color {
    val cs = MaterialTheme.colorScheme
    return MenuColors.ensureContrast(cs.error, cs.surfaceContainer)
}
