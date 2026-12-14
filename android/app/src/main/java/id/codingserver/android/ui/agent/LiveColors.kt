package id.codingserver.android.ui.agent

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Hardware
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import id.codingserver.android.ui.home.MenuColors
import id.codingserver.android.ui.home.MenuGroup
import id.codingserver.android.ui.home.isDarkScheme
import id.codingserver.android.ui.theme.LocalMenuIconStyle
import id.codingserver.android.ui.theme.MenuIconStyle

/**
 * Warna BINGKAI & KONTROL layar Live (header, chip status, tombol, bar bawah, latar luar). Mengikuti colorScheme
 * aplikasi dengan aksen kelompok AI beranda (ungu); bila Pengaturan › Tampilan › Warna ikon menu = Ikut tema,
 * aksen = colorScheme.primary. Isi adegan (editor, terminal, kertas catatan, otak) memakai palet ilustrasinya
 * sendiri di atas [stage] yang selalu gelap.
 */
data class LiveFrameColors(
    /** Latar luar layar Live. */
    val background: Color,
    /** Header & bar bawah. */
    val bar: Color,
    /** Latar chip status (bar diwarnai aksen). */
    val chip: Color,
    /** Teks/ikon utama di bar & chip (kontras ≥ 4,5:1). */
    val onBar: Color,
    /** Teks sekunder di bar (kontras ≥ 4,5:1). */
    val dim: Color,
    /** Aksen: ikon chip, progres, tombol (kontras ≥ 4,5:1 terhadap bar & chip). */
    val accent: Color,
    /** Ikon di atas tombol beraksen. */
    val onAccent: Color,
    /** Titik & tulisan LIVE (kontras ≥ 4,5:1 terhadap bar). */
    val live: Color,
    /** Panggung adegan: tetap gelap (palet editor/terminal/ilustrasi). */
    val stage: Color = STAGE,
) {
    companion object {
        val STAGE = Color(0xFF0F1117)
        private val LIVE_DARK = Color(0xFFFF5370)
        private val LIVE_LIGHT = Color(0xFFC62828)

        /** Fungsi murni (diuji di LiveColorsTest). */
        fun of(style: MenuIconStyle, dark: Boolean, primary: Color, background: Color, surface: Color,
               onSurface: Color, onSurfaceVariant: Color): LiveFrameColors {
            val raw = if (style == MenuIconStyle.THEMED) primary else MenuGroup.AI.fg(dark)
            val chip = MenuColors.mix(surface, raw, if (dark) 0.22f else 0.16f)
            val accent = MenuColors.ensureContrast(MenuColors.ensureContrast(raw, chip), surface)
            val onAccentRaw = if (MenuColors.luminance(accent) > 0.35) Color(0xFF111111) else Color.White
            return LiveFrameColors(
                background = background,
                bar = surface,
                chip = chip,
                onBar = MenuColors.ensureContrast(MenuColors.ensureContrast(onSurface, chip), surface),
                dim = MenuColors.ensureContrast(MenuColors.ensureContrast(onSurfaceVariant, surface), chip),
                accent = accent,
                onAccent = MenuColors.ensureContrast(onAccentRaw, accent),
                live = MenuColors.ensureContrast(if (dark) LIVE_DARK else LIVE_LIGHT, surface),
            )
        }
    }
}

/** Warna bingkai Live dari tema aktif (berubah langsung saat tema / warna ikon menu diganti). */
@Composable
fun liveFrameColors(): LiveFrameColors {
    val cs = MaterialTheme.colorScheme
    val style = LocalMenuIconStyle.current
    val dark = isDarkScheme()
    return remember(style, dark, cs.primary, cs.background, cs.surface, cs.onSurface, cs.onSurfaceVariant) {
        LiveFrameColors.of(style, dark, cs.primary, cs.background, cs.surface, cs.onSurface, cs.onSurfaceVariant)
    }
}

/** Ikon Material pengganti emoji label di layar Live. */
object LiveIcons {
    val Agent = Icons.Default.SmartToy
    val Editor = Icons.Default.Edit
    val Read = Icons.Default.AutoStories
    val Terminal = Icons.Default.Terminal
    val Think = Icons.Default.Psychology
    val Note = Icons.Default.EditNote
    val Wait = Icons.Default.HourglassTop
    val Ram = Icons.Default.Memory
    val Model = Icons.Default.Inventory2

    /** Ikon jejak tool di bar bawah (dulu emoji). */
    fun tool(tool: String): ImageVector = when (tool) {
        "write_file", "edit_file" -> Icons.Default.Edit
        "read_file" -> Icons.Default.AutoStories
        "run_file" -> Icons.Default.PlayArrow
        "build_file" -> Icons.Default.Hardware
        "run_tests" -> Icons.Default.Science
        "install_deps" -> Icons.Default.Inventory2
        "list_dir", "search", "project_info" -> Icons.Default.Search
        "update_plan" -> Icons.Default.AccountTree
        "finish" -> Icons.Default.Flag
        else -> Icons.Default.Build
    }

    /** Ikon chip mode di header Live + labelnya. */
    fun mode(m: LiveMode): Pair<ImageVector, String> = when (m) {
        is LiveMode.Editor -> (if (m.readOnly) Read else Editor) to "Editor"
        is LiveMode.Terminal -> Terminal to "Terminal"
        is LiveMode.Thinking -> Think to "Berpikir"
        is LiveMode.StepNote -> Editor to "Langkah"
        is LiveMode.Answer -> Note to "Catatan"
        is LiveMode.Waiting -> Wait to "Status"
        is LiveMode.Reading -> Read to "Membaca"
        is LiveMode.Planning -> Note to "Rencana"
        is LiveMode.Loading -> Ram to "Memuat RAM"
    }

    private val STATUS_PREFIX: List<Pair<String, ImageVector>> = listOf(
        "✍️" to Icons.Default.Edit, "✍" to Icons.Default.Edit, "🔍" to Icons.Default.Search,
        "💾" to Icons.Default.Save, "⚠️" to Icons.Default.Warning, "⚠" to Icons.Default.Warning,
        "⏸️" to Icons.Default.PauseCircle, "⏸" to Icons.Default.PauseCircle, "✓" to Icons.Default.Check,
        "📖" to Icons.Default.AutoStories, "🧪" to Icons.Default.Science,
    )

    /**
     * Pisahkan simbol di awal teks status (mis. "✍ Menulis…" dari LiveMode) menjadi ikon Material + teks.
     * Teks status di LiveMode tidak diubah (dipakai logika & tes); hanya tampilannya yang memakai ikon.
     */
    fun splitStatus(status: String): Pair<ImageVector?, String> {
        for ((p, icon) in STATUS_PREFIX) if (status.startsWith(p)) return icon to status.removePrefix(p).trimStart()
        return null to status
    }
}
