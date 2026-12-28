package id.codingserver.android

import id.codingserver.android.ui.home.HomeMenu
import id.codingserver.android.ui.nav.AiSection
import id.codingserver.android.ui.nav.NavLogic
import id.codingserver.android.ui.nav.NavTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aturan bilah bawah, bagian AI, dan layar asal. */
class NavLogicTest {
    private val all = setOf("read", "write", "execute", "terminal")

    @Test fun tabsFollowPermissions() {
        assertEquals(NavTab.entries.toList(), NavLogic.tabs(all))
        assertEquals(listOf(NavTab.HOME, NavTab.FILE, NavTab.EDITOR), NavLogic.tabs(setOf("read")))
        assertEquals(listOf(NavTab.HOME, NavTab.FILE, NavTab.EDITOR, NavTab.AI), NavLogic.tabs(setOf("read", "execute")))
        assertEquals(listOf(AiSection.MODEL), NavLogic.aiSections(setOf("read")))
    }

    @Test fun permissionsMatchHomeMenu() {
        // Tujuan bilah bawah tidak boleh lebih longgar daripada menu beranda.
        NavTab.entries.filter { it != NavTab.HOME }.forEach { t ->
            listOf(emptySet(), setOf("terminal"), setOf("execute"), all).forEach { p ->
                if (t in NavLogic.tabs(p)) assertTrue("$t $p", HomeMenu.isAllowed(t.root, p))
            }
        }
        AiSection.entries.forEach { s -> assertEquals(s.name, HomeMenu.ITEMS.first { it.route == s.route }.perm, s.perm) }
    }

    @Test fun everyRouteKnownToMenu() {
        val menu = HomeMenu.ITEMS.map { it.route }.toSet()
        (NavTab.entries.map { it.root } + AiSection.entries.map { it.route } + NavLogic.PROJECT_ROUTES + NavLogic.NEEDS_PROJECT)
            .filter { it != HomeMenu.HOME }.forEach { assertTrue(it, it in menu) }
        assertTrue(NavLogic.PROJECT_ROUTES.containsAll(NavLogic.NEEDS_PROJECT))
    }

    @Test fun selectedTabStaysWhereSubScreenWasOpened() {
        assertEquals(NavTab.AI, NavLogic.selected("agent", NavTab.HOME))
        assertEquals(NavTab.AI, NavLogic.selected("ai_models", NavTab.HOME))
        assertEquals(NavTab.FILE, NavLogic.selected("git", NavTab.FILE))
        assertEquals(NavTab.HOME, NavLogic.selected("git", NavTab.HOME))
        assertEquals(NavTab.EDITOR, NavLogic.selected("output", NavTab.EDITOR))
        assertNull(NavLogic.tabOf("settings"))
        assertNull(NavLogic.tabOf(null))
    }

    @Test fun aiTabRemembersLastAllowedSection() {
        assertEquals("agent", NavLogic.target(NavTab.AI, "agent", all))
        assertEquals("ai_chat", NavLogic.target(NavTab.AI, "tidak-ada", all))
        assertEquals("ai_models", NavLogic.target(NavTab.AI, "agent", setOf("read")))
        assertEquals("explorer", NavLogic.target(NavTab.FILE, "agent", all))
    }

    @Test fun barHiddenWithKeyboardAndBeforeLogin() {
        assertTrue(NavLogic.showBar("home", loggedIn = true, ime = false))
        assertFalse(NavLogic.showBar("editor", loggedIn = true, ime = true))
        assertFalse(NavLogic.showBar("servers", loggedIn = true, ime = false))
        assertFalse(NavLogic.showBar("login", loggedIn = true, ime = false))
        assertFalse(NavLogic.showBar("home", loggedIn = false, ime = false))
        assertFalse(NavLogic.showBar(null, loggedIn = true, ime = false))
    }

    @Test fun compactBarOnlyWhereHeightMatters() {
        assertEquals(setOf("editor", "terminal"), HomeMenu.ITEMS.map { it.route }.filter { NavLogic.compact(it) }.toSet())
    }

    @Test fun railOnTabletAndLandscapePhone() {
        assertFalse(NavLogic.useRail(360f, 780f))
        assertFalse(NavLogic.useRail(412f, 915f))
        assertTrue(NavLogic.useRail(800f, 1280f))
        assertTrue(NavLogic.useRail(780f, 360f))
        assertFalse(NavLogic.useRail(360f, 400f))  // layar terbagi dua: tetap bilah bawah
    }

    @Test fun originForBack() {
        assertEquals("explorer", NavLogic.origin("explorer", NavTab.FILE))
        assertEquals("tests", NavLogic.origin("tests", NavTab.HOME))
        // Hasil jalan bukan tempat pulang: kembali ke tujuan tempat ia dibuka.
        assertEquals("explorer", NavLogic.origin("output", NavTab.FILE))
        assertNull(NavLogic.origin("home", NavTab.HOME))
        assertNull(NavLogic.origin("output", NavTab.HOME))
    }
}
