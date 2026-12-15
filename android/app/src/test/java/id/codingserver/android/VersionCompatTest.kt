package id.codingserver.android

import id.codingserver.android.data.update.AppUpdater
import id.codingserver.android.data.update.VersionCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Versi aplikasi = versi server; pembaruan APK tetap memakai nomor build CI. */
class VersionCompatTest {
    @Test fun parsesVersions() {
        assertEquals(Triple(1, 28, 0), VersionCompat.parse("1.28.0"))
        assertEquals(Triple(1, 28, 3), VersionCompat.parse("v1.28.3-debug"))
        assertEquals(Triple(2, 1, 0), VersionCompat.parse("2.1"))
        assertNull(VersionCompat.parse("abc"))
        assertNull(VersionCompat.parse(""))
        assertNull(VersionCompat.parse(null))
    }

    @Test fun warnsOnlyWhenMajorOrMinorDiffers() {
        assertNull(VersionCompat.mismatchWarning("1.28.0", "1.28.5"))
        assertNull(VersionCompat.mismatchWarning("1.28.0-debug", "1.28.0"))
        assertEquals("Server 1.25 · aplikasi 1.28 — perbarui server", VersionCompat.mismatchWarning("1.28.0", "1.25.0"))
        assertEquals("Server 1.30 · aplikasi 1.28 — perbarui aplikasi", VersionCompat.mismatchWarning("1.28.1", "1.30.0"))
        assertEquals("Server 2.0 · aplikasi 1.28 — perbarui aplikasi", VersionCompat.mismatchWarning("1.28.1", "2.0.0"))
        // versi server tidak diketahui (server lama / belum tersambung) → tanpa peringatan
        assertNull(VersionCompat.mismatchWarning("1.28.0", ""))
        assertNull(VersionCompat.mismatchWarning("1.0.57", null))
    }

    @Test fun labelAndUpdaterStillUseBuildNumber() {
        assertEquals("v1.28.0 (build 123)", VersionCompat.appLabel("1.28.0", 123))
        // Judul rilis CI kini memuat versi; pembaruan tetap dibandingkan dari nomor build (versionCode).
        assertEquals(123, AppUpdater.parseBuildNumber("Coding Server Android v1.28.0 (build #123)"))
        assertEquals(57, AppUpdater.parseBuildNumber("Coding Server Android (build #57)"))
    }
}
