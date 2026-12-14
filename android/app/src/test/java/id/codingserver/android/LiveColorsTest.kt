package id.codingserver.android

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.Color
import id.codingserver.android.ui.agent.AgentPhase
import id.codingserver.android.ui.agent.LiveFrameColors
import id.codingserver.android.ui.agent.LiveIcons
import id.codingserver.android.ui.agent.LiveMode
import id.codingserver.android.ui.agent.heroReadable
import id.codingserver.android.ui.home.MenuColors
import id.codingserver.android.ui.home.MenuGroup
import id.codingserver.android.ui.theme.AccentPalette
import id.codingserver.android.ui.theme.BackgroundTone
import id.codingserver.android.ui.theme.MenuIconStyle
import id.codingserver.android.ui.theme.colorSchemeFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layar Live: bingkai & kontrol ikut tema (kontras ≥ 4,5:1), emoji label diganti ikon Material. */
class LiveColorsTest {
    private fun assertReadable(what: String, fg: Color, bg: Color) {
        val c = MenuColors.contrast(fg, bg)
        assertTrue("$what kontras ${"%.2f".format(c)} < 4.5", c >= MenuColors.MIN_CONTRAST - 1e-6)
    }

    private fun frames() = sequence {
        for (accent in AccentPalette.entries) for (tone in BackgroundTone.entries) for (dark in listOf(true, false))
            for (amoled in listOf(false, true)) for (style in MenuIconStyle.entries) {
                if (amoled && !dark) continue
                val cs = colorSchemeFor(accent, dark, amoled, tone)
                val f = LiveFrameColors.of(style, dark, cs.primary, cs.background, cs.surface, cs.onSurface, cs.onSurfaceVariant)
                yield("$accent/$tone/dark=$dark/amoled=$amoled/$style" to f)
            }
    }

    @Test fun frameContrastAllThemes() {
        for ((name, f) in frames()) {
            assertReadable("$name onBar/bar", f.onBar, f.bar)
            assertReadable("$name onBar/chip", f.onBar, f.chip)
            assertReadable("$name dim/bar", f.dim, f.bar)
            assertReadable("$name dim/chip", f.dim, f.chip)
            assertReadable("$name accent/bar", f.accent, f.bar)
            assertReadable("$name accent/chip", f.accent, f.chip)
            assertReadable("$name live/bar", f.live, f.bar)
            assertReadable("$name onAccent/accent", f.onAccent, f.accent)
            assertEquals(LiveFrameColors.STAGE, f.stage)  // panggung adegan tetap gelap
        }
    }

    @Test fun accentFollowsAiGroupOrTheme() {
        val dark = colorSchemeFor(AccentPalette.BLUE, dark = true, amoled = false)
        val f = LiveFrameColors.of(MenuIconStyle.COLORFUL, true, dark.primary, dark.background, dark.surface,
                                   dark.onSurface, dark.onSurfaceVariant)
        assertEquals(MenuGroup.AI.fgDark, f.accent)       // ungu kelompok AI, sudah cukup kontras
        assertEquals(dark.surface, f.bar)
        assertEquals(dark.background, f.background)
        val light = colorSchemeFor(AccentPalette.BLUE, dark = false, amoled = false)
        val l = LiveFrameColors.of(MenuIconStyle.COLORFUL, false, light.primary, light.background, light.surface,
                                   light.onSurface, light.onSurfaceVariant)
        assertEquals(MenuGroup.AI.fgLight, l.accent)
        val t = LiveFrameColors.of(MenuIconStyle.THEMED, false, light.primary, light.background, light.surface,
                                   light.onSurface, light.onSurfaceVariant)
        // Ikut tema: aksen = primary (digelapkan seperlunya agar kontras ≥ 4,5:1 di chip)
        assertEquals(MenuColors.ensureContrast(MenuColors.ensureContrast(light.primary, t.chip), light.surface), t.accent)
        assertEquals(MenuColors.mix(light.surface, light.primary, 0.16f), t.chip)
        assertTrue(MenuColors.contrast(t.accent, light.primary) < 1.6)  // tetap senada dengan primary
    }

    @Test fun heroPhaseColorsReadable() {
        for (accent in listOf(AccentPalette.BLUE, AccentPalette.PURPLE)) for (dark in listOf(true, false)) {
            val cs = colorSchemeFor(accent, dark, amoled = false)
            for (p in AgentPhase.entries) {
                assertReadable("$accent/$dark/$p", heroReadable(p.color, p.color, cs.background, cs.surface),
                               MenuColors.mix(cs.surface, p.color, 0.10f))
            }
        }
    }

    @Test fun statusSymbolsBecomeIcons() {
        assertEquals(Icons.Default.Edit to "Menulis…", LiveIcons.splitStatus("✍ Menulis…"))
        assertEquals(Icons.Default.Search to "Mencari bagian yang diganti…", LiveIcons.splitStatus("🔍 Mencari bagian yang diganti…"))
        assertEquals(Icons.Default.Check to "Tersimpan", LiveIcons.splitStatus("✓ Tersimpan"))
        assertEquals(Icons.Default.Warning to "Gagal", LiveIcons.splitStatus("⚠ Gagal"))
        assertEquals(Icons.Default.PauseCircle to "Menunggu persetujuan", LiveIcons.splitStatus("⏸ Menunggu persetujuan"))
        assertEquals(Icons.Default.Science to "Memeriksa hasil", LiveIcons.splitStatus("🧪 Memeriksa hasil"))
        val plain = LiveIcons.splitStatus("Menyiapkan…")
        assertNull(plain.first); assertEquals("Menyiapkan…", plain.second)
    }

    @Test fun everyModeAndToolHasIcon() {
        val modes = listOf(
            LiveMode.Editor("a.py", "", writing = false, status = ""), LiveMode.Waiting("x", ""),
            LiveMode.Loading("m", "m"),
        )
        modes.forEach { assertTrue(LiveIcons.mode(it).second.isNotBlank()) }
        listOf("write_file", "read_file", "run_file", "build_file", "run_tests", "install_deps", "search", "update_plan",
               "finish", "lainnya").forEach { LiveIcons.tool(it) }
    }
}
