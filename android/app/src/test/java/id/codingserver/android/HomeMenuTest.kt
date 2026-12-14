package id.codingserver.android

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import id.codingserver.android.data.settings.AppThemePrefs
import id.codingserver.android.ui.home.HomeMenu
import id.codingserver.android.ui.home.MenuColors
import id.codingserver.android.ui.home.MenuGroup
import id.codingserver.android.ui.theme.AccentPalette
import id.codingserver.android.ui.theme.AppTheme
import id.codingserver.android.ui.theme.BackgroundTone
import id.codingserver.android.ui.theme.MenuIconStyle
import id.codingserver.android.ui.theme.ThemeMode
import id.codingserver.android.ui.theme.colorSchemeFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Beranda gaya launcher (pengganti menu samping) + pilihan warna ikon menu. */
class HomeMenuTest {
    /** Semua tujuan menu samping lama harus tetap ada di beranda. */
    private val oldDrawerRoutes = listOf(
        "dashboard", "projects", "explorer", "editor", "terminal", "output", "tests", "ai_chat", "agent",
        "ai_models", "git", "database", "http", "monitor", "servers", "settings",
    )

    @Test fun allOldDestinationsKept() {
        val routes = HomeMenu.ITEMS.map { it.route }
        assertEquals(routes.size, routes.toSet().size)
        assertEquals(oldDrawerRoutes.toSet(), routes.toSet())
        assertFalse(HomeMenu.HOME in routes)
    }

    @Test fun permFilterHidesRestricted() {
        val none = HomeMenu.visible(emptySet()).map { it.route }
        listOf("terminal", "tests", "ai_chat", "agent", "git", "http").forEach { assertFalse(it, it in none) }
        listOf("dashboard", "editor", "settings", "servers", "ai_models", "monitor").forEach { assertTrue(it, it in none) }
        val all = HomeMenu.visible(setOf("terminal", "execute", "write"))
        assertEquals(HomeMenu.ITEMS.size, all.size)
        assertFalse(HomeMenu.isAllowed("terminal", emptySet()))
        assertTrue(HomeMenu.isAllowed("terminal", setOf("terminal")))
    }

    @Test fun searchIsCaseInsensitiveOnLabelAndTitle() {
        val items = HomeMenu.ITEMS
        assertEquals(listOf("ai_chat", "agent", "ai_models"), HomeMenu.search(items, "ai").map { it.route })
        assertEquals(listOf("explorer"), HomeMenu.search(items, "project explorer").map { it.route })
        assertEquals(listOf("tests"), HomeMenu.search(items, "  TESTING ").map { it.route })
        assertEquals(items, HomeMenu.search(items, ""))
        assertTrue(HomeMenu.search(items, "zzz").isEmpty())
    }

    @Test fun groupsAndDock() {
        val g = HomeMenu.grouped(HomeMenu.ITEMS)
        assertEquals(MenuGroup.entries.toList(), g.map { it.first })
        assertEquals(listOf("dashboard", "projects", "explorer", "editor"), g.first().second.map { it.route })
        assertEquals(listOf("monitor", "servers", "settings"), g.last().second.map { it.route })
        assertEquals(HomeMenu.DOCK_ROUTES, HomeMenu.dock(setOf("terminal", "execute")).map { it.route })
        assertEquals(listOf("editor"), HomeMenu.dock(emptySet()).map { it.route })
    }

    @Test fun titles() {
        assertEquals("Project Explorer", HomeMenu.titleFor("explorer"))
        assertEquals("AI Pengaturan", HomeMenu.titleFor("ai_models"))
        assertEquals("Git", HomeMenu.titleFor("git"))
        assertNull(HomeMenu.titleFor(HomeMenu.HOME))
        assertNull(HomeMenu.titleFor(null))
    }

    @Test fun menuIconStyleDefaultIsColorful() {
        assertEquals(MenuIconStyle.COLORFUL, AppTheme().menuIcons)
        assertEquals(MenuIconStyle.COLORFUL, MenuIconStyle.fromKey(null))
        assertEquals(MenuIconStyle.COLORFUL, MenuIconStyle.fromKey("tidak-ada"))
        MenuIconStyle.entries.forEach { assertEquals(it, MenuIconStyle.fromKey(it.key)) }
        // Preferensi lama (sebelum 1.24.0, tanpa kunci ikon menu) → Warna-warni.
        val old = mutablePreferencesOf(stringPreferencesKey("app_theme_accent") to "green")
        val t = AppThemePrefs.read(old)
        assertEquals(MenuIconStyle.COLORFUL, t.menuIcons)
        assertEquals(AccentPalette.GREEN, t.accent)
    }

    @Test fun themePersistRoundTrip() {
        val t = AppTheme(ThemeMode.LIGHT, AccentPalette.PURPLE, amoled = true, background = BackgroundTone.SEPIA,
                         font = "inter", textScale = 1.15f, menuIcons = MenuIconStyle.THEMED)
        val p = mutablePreferencesOf()
        AppThemePrefs.write(p, t)
        assertEquals(t, AppThemePrefs.read(p))
        AppThemePrefs.write(p, t.copy(menuIcons = MenuIconStyle.COLORFUL))
        assertEquals(MenuIconStyle.COLORFUL, AppThemePrefs.read(p).menuIcons)
    }

    @Test fun colorfulIconsReadableInBothModes() {
        MenuGroup.entries.forEach { g ->
            listOf(true, false).forEach { dark ->
                val c = MenuColors.forGroup(g, MenuIconStyle.COLORFUL, dark, Color.Red, Color.Black)
                assertTrue("${g.name} dark=$dark ${MenuColors.contrast(c.fg, c.bg)}",
                           MenuColors.contrast(c.fg, c.bg) >= MenuColors.MIN_CONTRAST)
            }
            // Warna sesuai desain di mode gelap.
            assertEquals(g.fgDark, MenuColors.forGroup(g, MenuIconStyle.COLORFUL, true, Color.Red, Color.Black).fg)
        }
        assertEquals(Color(0xFF8AB4F8), MenuGroup.WORKSPACE.fgDark)
    }

    @Test fun themedIconsFollowAccentAndStayReadable() {
        AccentPalette.entries.forEach { a ->
            BackgroundTone.entries.forEach { tone ->
                listOf(true, false).forEach { dark ->
                    val s = colorSchemeFor(a, dark, amoled = false, background = tone)
                    MenuGroup.entries.forEach { g ->
                        val c = MenuColors.forGroup(g, MenuIconStyle.THEMED, dark, s.primary, s.surface)
                        assertTrue("$a $tone dark=$dark", MenuColors.contrast(c.fg, c.bg) >= MenuColors.MIN_CONTRAST)
                    }
                    // Semua kelompok sama warnanya (ikut tema), bukan warna kelompok.
                    val w = MenuColors.forGroup(MenuGroup.WORKSPACE, MenuIconStyle.THEMED, dark, s.primary, s.surface)
                    val ai = MenuColors.forGroup(MenuGroup.AI, MenuIconStyle.THEMED, dark, s.primary, s.surface)
                    assertEquals(w, ai)
                }
            }
        }
    }
}
