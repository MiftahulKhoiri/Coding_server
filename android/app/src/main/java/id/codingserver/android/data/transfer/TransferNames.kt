package id.codingserver.android.data.transfer

/** Aturan nama file (murni, tanpa Android) untuk unggah & unduh. */
object TransferNames {
    private const val MAX_BYTES = 255

    /**
     * Nama untuk dikirim ke server dari nama yang diberikan aplikasi lain (tidak selalu rapi): tanpa folder & karakter
     * kontrol, maks. 255 byte dengan ekstensi dipertahankan. Kosong → "berkas-<stamp>.<ekstensi>".
     */
    fun forUpload(display: String?, extensionFromMime: String?, stamp: String): String {
        val base = display.orEmpty().replace('\\', '/').substringAfterLast('/')
            .map { if (it.isISOControl()) '_' else it }.joinToString("").trim()
        if (base.isEmpty() || base == "." || base == ".." || base.equals(".git", ignoreCase = true)) {
            val ext = extensionFromMime?.takeIf { it.isNotBlank() }
            return "berkas-$stamp" + if (ext != null) ".$ext" else ""
        }
        return limit(base)
    }

    /** Nama untuk disimpan di HP: karakter yang ditolak penyimpanan Android (FAT) diganti "_". */
    fun forDevice(name: String): String {
        val clean = name.map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }.joinToString("").trim()
        return limit(clean.trim('.', ' ').let { t -> if (t.isEmpty()) "berkas" else if (clean.startsWith('.')) ".$t" else t })
    }

    /** Nama ZIP: nama folder, atau nama proyek bila yang diunduh seluruh proyek. */
    fun forZip(projectName: String, folder: String): String =
        forDevice((if (folder.isBlank()) projectName else folder.trimEnd('/').substringAfterLast('/')) + ".zip")

    fun extension(name: String): String = name.substringAfterLast('.', "").takeIf { name.lastIndexOf('.') > 0 }.orEmpty().lowercase()

    private fun limit(name: String): String {
        if (name.toByteArray().size <= MAX_BYTES) return name
        val ext = extension(name).let { if (it.isEmpty() || it.length > 20) "" else name.substring(name.length - it.length - 1) }
        val stem = StringBuilder()
        var room = MAX_BYTES - ext.toByteArray().size
        val src = name.removeSuffix(ext)
        var i = 0
        while (i < src.length) {
            val cp = src.codePointAt(i)
            val s = String(Character.toChars(cp))
            room -= s.toByteArray().size
            if (room < 0) break
            stem.append(s)
            i += s.length
        }
        return stem.toString() + ext
    }

    private val BINARY_EXT = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "avif", "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
        "odt", "ods", "zip", "gz", "tgz", "xz", "bz2", "zst", "7z", "rar", "tar", "apk", "aab", "jar", "aar", "class", "dex", "so", "o",
        "a", "dll", "exe", "bin", "img", "iso", "wasm", "pyc", "db", "sqlite", "sqlite3", "gguf", "safetensors", "onnx", "pt", "npy",
        "npz", "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "mp4", "mkv", "webm", "mov", "avi", "3gp", "ttf", "otf", "woff",
        "woff2", "jks", "keystore",
    )

    /** File yang tidak ada gunanya dibuka di editor teks. SVG tetap teks. */
    fun looksBinary(name: String, mime: String?): Boolean {
        if (extension(name) in BINARY_EXT) return true
        val m = mime.orEmpty().lowercase()
        // video/mp2t & sejenisnya dipakai tebakan MIME untuk .ts (TypeScript): jangan percaya mime video/audio saja.
        return m.startsWith("image/") && "svg" !in m
    }
}
