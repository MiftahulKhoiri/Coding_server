package id.codingserver.android

import id.codingserver.android.ui.settings.SettingsCatalog
import id.codingserver.android.ui.settings.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {
    private val admin = setOf("read", "write", "execute", "users", "system")

    @Test fun keysUniqueAndRoundTrip() {
        assertEquals(SettingsPage.entries.size, SettingsPage.entries.map { it.key }.toSet().size)
        SettingsPage.entries.forEach { assertEquals(it, SettingsPage.of(it.key)) }
        assertEquals(null, SettingsPage.of("tidak-ada"))
    }

    @Test fun everyPageCanBeFoundBySearch() {
        SettingsPage.entries.forEach { p -> assertTrue(p.name, SettingsCatalog.ENTRIES.any { it.page == p }) }
    }

    @Test fun restrictedSettingsHidden() {
        assertFalse(SettingsPage.BACKUP in SettingsCatalog.pages(setOf("read")))
        assertTrue(SettingsPage.BACKUP in SettingsCatalog.pages(admin))
        assertTrue(SettingsCatalog.search("backup", setOf("read")).isEmpty())
        assertTrue(SettingsCatalog.search("kelola pengguna", setOf("read")).isEmpty())
        assertEquals(1, SettingsCatalog.search("kelola pengguna", admin).size)
    }

    @Test fun searchByEverydayWords() {
        assertEquals(SettingsPage.LOOK, SettingsCatalog.search("AMOLED", admin).single().page)
        assertEquals(SettingsPage.LOOK, SettingsCatalog.search(" font teks ", admin).single().page)
        assertEquals(SettingsPage.EDITOR, SettingsCatalog.search("termux", admin).single().page)
        assertEquals(SettingsPage.UPDATE, SettingsCatalog.search("apk", admin).single().page)
        assertTrue(SettingsCatalog.search("", admin).isEmpty())
    }
}
