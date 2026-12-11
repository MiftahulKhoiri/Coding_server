package id.codingserver.android

import id.codingserver.android.ui.terminal.ModifierKey
import id.codingserver.android.ui.terminal.SpecialKey
import id.codingserver.android.ui.terminal.TERMUX_KEYS
import id.codingserver.android.ui.terminal.TextKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalKeysTest {
    @Test
    fun layoutMatchesTermux() {
        assertEquals(listOf("ESC", "/", "—", "HOME", "↑", "END", "PGUP"), TERMUX_KEYS[0].map { it.label })
        assertEquals(listOf("⇆", "CTRL", "ALT", "←", "↓", "→", "PGDN"), TERMUX_KEYS[1].map { it.label })
    }

    @Test
    fun keysMapToTerminalActions() {
        val all = TERMUX_KEYS.flatten()
        assertEquals(listOf("ESC", "HOME", "UP", "END", "PGUP", "TAB", "LEFT", "DOWN", "RIGHT", "PGDN"),
                     all.filterIsInstance<SpecialKey>().map { it.key })
        // "—" mengirim tanda minus biasa (bukan em dash), seperti Termux
        assertEquals(listOf("/", "-"), all.filterIsInstance<TextKey>().map { it.text })
        assertEquals(listOf(true, false), all.filterIsInstance<ModifierKey>().map { it.ctrl })
        // hanya panah & PgUp/PgDn yang diulang saat ditahan
        assertEquals(setOf("UP", "DOWN", "LEFT", "RIGHT", "PGUP", "PGDN"),
                     all.filterIsInstance<SpecialKey>().filter { it.repeat }.map { it.key }.toSet())
        assertTrue(TERMUX_KEYS.all { it.size == 7 })
    }
}
