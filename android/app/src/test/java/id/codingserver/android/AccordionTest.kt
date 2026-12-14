package id.codingserver.android

import id.codingserver.android.ui.ai.Accordion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccordionTest {
    @Test
    fun allClosedByDefault() {
        val st = emptyMap<String, String>()
        assertFalse(Accordion.isOpen(st, "agent", "peran"))
        assertNull(st["agent"])
    }

    @Test
    fun onlyOneOpenPerTab() {
        var st = Accordion.tap(emptyMap(), "agent", "peran")
        assertTrue(Accordion.isOpen(st, "agent", "peran"))
        st = Accordion.tap(st, "agent", "ram")           // buka yang lain → yang pertama tertutup
        assertTrue(Accordion.isOpen(st, "agent", "ram"))
        assertFalse(Accordion.isOpen(st, "agent", "peran"))
    }

    @Test
    fun tapOpenSectionClosesIt() {
        val st = Accordion.tap(Accordion.tap(emptyMap(), "agent", "ram"), "agent", "ram")
        assertFalse(Accordion.isOpen(st, "agent", "ram"))
        assertNull(st["agent"])
    }

    @Test
    fun tabsAreIndependentAndRemembered() {
        var st = Accordion.tap(emptyMap(), "agent", "ram")
        st = Accordion.tap(st, "ringkasan", "model_aktif")
        assertEquals("ram", st["agent"])
        assertEquals("model_aktif", st["ringkasan"])
    }

    @Test
    fun forcedOpenKeepsSectionOpen() {
        var st = Accordion.open(emptyMap(), "konfigurasi", "profil")
        st = Accordion.open(st, "konfigurasi", "profil")
        assertTrue(Accordion.isOpen(st, "konfigurasi", "profil"))
        assertEquals("parameter", Accordion.open(st, "konfigurasi", "parameter")["konfigurasi"])
    }
}
