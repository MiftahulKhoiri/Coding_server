package id.codingserver.android

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import id.codingserver.android.data.settings.AppThemePrefs
import id.codingserver.android.ui.agent.MAX_STARS
import id.codingserver.android.ui.agent.constellationLayout
import id.codingserver.android.ui.agent.constellationLinks
import id.codingserver.android.ui.agent.starCount
import id.codingserver.android.ui.agent.thinkKeywords
import id.codingserver.android.ui.theme.AppTheme
import id.codingserver.android.ui.theme.MenuIconStyle
import id.codingserver.android.ui.theme.ThinkPrefs
import id.codingserver.android.ui.theme.ThinkRotate
import id.codingserver.android.ui.theme.ThinkStyle
import id.codingserver.android.ui.theme.pickThinkStyle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkStyleTest {
    @Test fun defaultsAreAutoPerTask() {
        assertEquals(ThinkStyle.AUTO, AppTheme().thinkStyle)
        assertEquals(ThinkRotate.PER_TASK, AppTheme().thinkRotate)
        assertEquals(ThinkPrefs(ThinkStyle.AUTO, ThinkRotate.PER_TASK), ThinkPrefs())
        // Preferensi lama (tanpa kunci baru) → default; kunci lama tetap terbaca.
        val old = mutablePreferencesOf(stringPreferencesKey("app_menu_icon_style") to "themed")
        val t = AppThemePrefs.read(old)
        assertEquals(ThinkStyle.AUTO, t.thinkStyle)
        assertEquals(ThinkRotate.PER_TASK, t.thinkRotate)
        assertEquals(MenuIconStyle.THEMED, t.menuIcons)
        assertEquals(ThinkStyle.AUTO, ThinkStyle.fromKey("tidak-ada"))
        assertEquals(ThinkRotate.PER_TASK, ThinkRotate.fromKey(null))
    }

    @Test fun persistRoundTrip() {
        val p = mutablePreferencesOf()
        ThinkStyle.entries.forEach { s ->
            ThinkRotate.entries.forEach { r ->
                val t = AppTheme(thinkStyle = s, thinkRotate = r)
                AppThemePrefs.write(p, t)
                assertEquals(t, AppThemePrefs.read(p))
            }
        }
        AppThemePrefs.write(p, AppTheme(thinkStyle = ThinkStyle.ORBIT, thinkRotate = ThinkRotate.EVERY_10S))
        assertEquals("orbit", p[stringPreferencesKey("app_think_style")])
        assertEquals("10s", p[stringPreferencesKey("app_think_rotate")])
        // kunci unik
        assertEquals(ThinkStyle.entries.size, ThinkStyle.entries.map { it.key }.toSet().size)
        assertEquals(6, ThinkStyle.concrete.size)
        assertFalse(ThinkStyle.AUTO in ThinkStyle.concrete)
    }

    @Test fun fixedStyleIgnoresRotation() {
        ThinkStyle.concrete.forEach { s ->
            ThinkRotate.entries.forEach { r ->
                assertEquals(s, pickThinkStyle(ThinkPrefs(s, r), "task-x", 7, 3))
            }
        }
    }

    @Test fun perTaskDeterministicAndSpread() {
        val prefs = ThinkPrefs()
        val ids = (0 until 120).map { "a1b2c3-$it" }
        ids.forEach { id ->
            val a = pickThinkStyle(prefs, id, 0, 0)
            // stabil: nomor langkah & tick tidak berpengaruh, panggilan ulang sama
            assertEquals(a, pickThinkStyle(prefs, id, 5, 9))
            assertEquals(a, pickThinkStyle(prefs, id, 0, 0))
            assertTrue(a != ThinkStyle.AUTO)
        }
        assertEquals(ThinkStyle.concrete.toSet(), ids.map { pickThinkStyle(prefs, it, 0, 0) }.toSet())
    }

    @Test fun perStepDeterministicAndSpread() {
        val prefs = ThinkPrefs(rotate = ThinkRotate.PER_STEP)
        val styles = (0 until 60).map { pickThinkStyle(prefs, "task-42", it, 0) }
        assertEquals(styles, (0 until 60).map { pickThinkStyle(prefs, "task-42", it, 0) })
        assertEquals(ThinkStyle.concrete.toSet(), styles.toSet())
        // id lain → urutan lain
        assertNotEquals(styles, (0 until 60).map { pickThinkStyle(prefs, "task-43", it, 0) })
    }

    @Test fun every10sCyclesInOrder() {
        val prefs = ThinkPrefs(rotate = ThinkRotate.EVERY_10S)
        val all = ThinkStyle.concrete
        val start = all.indexOf(pickThinkStyle(prefs, "chat:7", 0, 0))
        for (tick in 0 until 13) assertEquals(all[(start + tick) % all.size], pickThinkStyle(prefs, "chat:7", 0, tick))
        assertEquals(ThinkStyle.concrete.toSet(), (0 until 6).map { pickThinkStyle(prefs, "chat:7", 0, it) }.toSet())
    }

    @Test fun keywordsFromRealThought() {
        val kw = thinkKeywords("Saya akan membaca main.py lalu memanggil parse_config() dan memperbaiki AgentLiveView. " +
                               "Ini harus dengan hati-hati, setelah itu jalankan src/tests/test_parser.py.")
        assertTrue(kw.toString(), "main.py" in kw)
        assertTrue(kw.toString(), "parse_config()" in kw)
        assertTrue(kw.toString(), "AgentLiveView" in kw)
        assertTrue(kw.toString(), "src/tests/test_parser.py" in kw)
        assertTrue(kw.toString(), "membaca" in kw && "memperbaiki" in kw)
        listOf("saya", "akan", "lalu", "dan", "ini", "harus", "dengan", "setelah", "itu").forEach {
            assertFalse("stopword $it di $kw", kw.any { k -> k.equals(it, ignoreCase = true) })
        }
        // Inggris
        val en = thinkKeywords("The user wants this function to return values. I should check config_loader.go first.")
        assertTrue(en.toString(), "config_loader.go" in en && "function" in en && "return" in en)
        assertFalse(en.toString(), en.any { it in setOf("the", "this", "should", "check", "first", "wants") })
        // kata pendek (< 4 huruf) dibuang; duplikat sekali saja, terbaru di akhir
        val d = thinkKeywords("kode kode file baru. tes run kode")
        assertEquals(listOf("file", "kode"), d)
    }

    @Test fun keywordsEmptyForEmptyText() {
        assertEquals(emptyList<String>(), thinkKeywords(""))
        assertEquals(emptyList<String>(), thinkKeywords("   \n "))
        assertEquals(emptyList<String>(), thinkKeywords("dan yang itu ini"))
        assertTrue(thinkKeywords((1..500).joinToString(" ") { "kata$it" }).size <= 40)
    }

    @Test fun starCountIsCapped() {
        assertEquals(1, starCount(0))
        assertEquals(1, starCount(1))
        assertEquals(5, starCount(5))
        assertEquals(MAX_STARS, starCount(14))
        assertEquals(MAX_STARS, starCount(500))
        assertEquals(14, MAX_STARS)
    }

    @Test fun constellationDeterministic() {
        val a = constellationLayout("task-1".hashCode())
        assertArrayEquals(a, constellationLayout("task-1".hashCode()), 0f)
        assertEquals(MAX_STARS * 2, a.size)
        assertTrue(a.all { it in -1f..1f })
        assertFalse(a.contentEquals(constellationLayout("task-2".hashCode())))
        val links = constellationLinks(a)
        assertEquals(-1, links[0])
        for (i in 1 until MAX_STARS) assertTrue(links[i] in 0 until i)
    }
}
