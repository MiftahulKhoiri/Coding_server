package id.codingserver.android.data.update

/**
 * Versi aplikasi = versi server (VERSION di backend/config.py, dibaca saat build). Pembaruan APK tetap memakai
 * nomor build CI (versionCode); fungsi di sini hanya untuk tampilan & peringatan beda versi aplikasi ↔ server.
 */
object VersionCompat {
    private val SEMVER = Regex("""^\s*v?(\d+)\.(\d+)(?:\.(\d+))?""")

    /** (mayor, minor, patch) dari "1.28.0", "v1.28.0-debug", "1.28"; null bila tidak dikenali. */
    fun parse(v: String?): Triple<Int, Int, Int>? {
        val m = SEMVER.find(v ?: return null) ?: return null
        return Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull() ?: 0)
    }

    /** "1.28" dari versi lengkap (untuk pesan ringkas). */
    fun short(v: String?): String = parse(v)?.let { "${it.first}.${it.second}" } ?: v.orEmpty()

    /**
     * Peringatan bila mayor/minor aplikasi & server berbeda (beda patch dianggap cocok); null bila cocok atau
     * salah satu versi tidak diketahui (server lama tanpa versi / belum tersambung).
     */
    fun mismatchWarning(app: String?, server: String?): String? {
        val a = parse(app) ?: return null
        val s = parse(server) ?: return null
        if (a.first == s.first && a.second == s.second) return null
        val older = compareValuesBy(s, a, { it.first }, { it.second }) < 0
        return "Server ${short(server)} · aplikasi ${short(app)} — " + if (older) "perbarui server" else "perbarui aplikasi"
    }

    /** Teks versi aplikasi: "v1.28.0 (build 123)". */
    fun appLabel(versionName: String, versionCode: Int): String = "v$versionName (build $versionCode)"
}
