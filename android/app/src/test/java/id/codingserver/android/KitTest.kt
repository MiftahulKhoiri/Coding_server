package id.codingserver.android

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import id.codingserver.android.data.api.Project
import id.codingserver.android.ui.common.kit.ActionSplit
import id.codingserver.android.ui.common.kit.KitAction
import id.codingserver.android.ui.common.kit.ProjectList
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.common.kit.ToneMath
import id.codingserver.android.ui.common.kit.langMark
import id.codingserver.android.ui.common.kit.langName
import id.codingserver.android.ui.common.kit.usageTone
import id.codingserver.android.ui.home.MenuColors
import id.codingserver.android.ui.theme.AccentPalette
import id.codingserver.android.ui.theme.BackgroundTone
import id.codingserver.android.ui.theme.colorSchemeFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KitTest {
    private fun act(l: String, pinned: Boolean = false, danger: Boolean = false) = KitAction(l, Icons.Default.Add, pinned = pinned, danger = danger) {}
    private fun split(vararg a: KitAction) = ActionSplit.split(a.toList()).let { (v, m) -> v.map { it.label } to m.map { it.label } }

    @Test fun atMostTwoVisibleActions() {
        assertEquals(listOf("a", "b") to listOf("c", "d"), split(act("a", true), act("b", true), act("c", true), act("d")))
        assertEquals(listOf("a") to listOf("b", "c"), split(act("a", true), act("b"), act("c")))
        // Satu aksi sisa langsung tampil, kecuali berbahaya.
        assertEquals(listOf("a", "b") to emptyList<String>(), split(act("a", true), act("b")))
        assertEquals(listOf("a") to listOf("hapus"), split(act("a", true), act("hapus", danger = true)))
        assertEquals(emptyList<String>() to emptyList<String>(), split())
    }

    @Test fun dangerActionsLast() {
        val (normal, danger) = ActionSplit.sections(listOf(act("hapus", danger = true), act("buka")))
        assertEquals(listOf("buka"), normal.map { it.label })
        assertEquals(listOf("hapus"), danger.map { it.label })
    }

    /** Teks status, isi wadah aksen, dan teks pendukung terbaca (WCAG AA) di semua tema. */
    @Test fun contrastInEveryTheme() {
        AccentPalette.entries.forEach { a ->
            BackgroundTone.entries.forEach { tone ->
                listOf(true to false, true to true, false to false).forEach { (dark, amoled) ->
                    val s = colorSchemeFor(a, dark, amoled, tone)
                    val where = "$a $tone dark=$dark amoled=$amoled"
                    Tone.entries.forEach { t ->
                        val c = ToneMath.of(t, dark, s.primary, s.onSurfaceVariant, s.error, s.surfaceContainer)
                        assertTrue("$where $t", MenuColors.contrast(c.fg, c.bg) >= 4.5)
                    }
                    fun check(name: String, fg: androidx.compose.ui.graphics.Color, bg: androidx.compose.ui.graphics.Color) =
                        assertTrue("$where $name ${MenuColors.contrast(fg, bg)}", MenuColors.contrast(fg, bg) >= 4.5)
                    check("primaryContainer", s.onPrimaryContainer, s.primaryContainer)
                    check("secondaryContainer", s.onSecondaryContainer, s.secondaryContainer)
                    check("kartu", s.onSurfaceVariant, s.surfaceContainer)
                    check("latar", s.onSurfaceVariant, s.background)
                    check("sumur", s.onSurfaceVariant, s.surfaceContainerHighest)
                }
            }
        }
    }

    @Test fun projectsCurrentFirstThenNewest() {
        val all = listOf(Project("1", "alat", updated_at = 1.0), Project("2", "bot", language = "python", updated_at = 3.0), Project("3", "cuaca", updated_at = 2.0))
        assertEquals(listOf("1", "2", "3"), ProjectList.arrange(all, "1").map { it.id })
        assertEquals(listOf("2", "3", "1"), ProjectList.arrange(all, null).map { it.id })
        assertEquals(listOf("2"), ProjectList.arrange(all, "1", " PYTHON ").map { it.id })
    }

    @Test fun langMarks() {
        assertEquals("py", langMark("python"))
        assertEquals("c++", langMark("cpp"))
        assertEquals("java", langMark("java"))
        assertNull(langMark(""))
        assertEquals("C++", langName("cpp"))
        assertEquals("Python", langName("python"))
    }

    @Test fun usageThresholds() {
        assertEquals(Tone.ACCENT, usageTone(69.9))
        assertEquals(Tone.WARN, usageTone(70.0))
        assertEquals(Tone.ERROR, usageTone(90.0))
    }
}
