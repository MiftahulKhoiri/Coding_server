package id.codingserver.android.data.transfer

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

enum class TransferDirection { UPLOAD, DOWNLOAD }

enum class TransferStatus {
    QUEUED, RUNNING, CONFLICT, DONE, FAILED, CANCELLED, SKIPPED;

    /** Masih akan/sedang dikerjakan (atau menunggu jawaban pengguna). */
    val active: Boolean get() = this == QUEUED || this == RUNNING || this == CONFLICT
}

/** Nilai parameter `conflict` di POST /files/upload. */
enum class ConflictPolicy(val api: String) { ERROR("error"), OVERWRITE("overwrite"), RENAME("rename") }

/** Jawaban pengguna saat nama file sudah ada di server. */
enum class ConflictChoice { REPLACE, RENAME, SKIP }

/** Satu baris di daftar transfer. [total] = -1 bila ukurannya belum diketahui (ZIP dibuat sambil dikirim). */
data class TransferItem(
    val id: Long,
    val batchId: Long,
    val direction: TransferDirection,
    val name: String,
    /** Keterangan tempat: "proyek/folder" untuk unggah, asal file untuk unduh. */
    val place: String,
    val projectId: String,
    val folder: String,
    val total: Long = -1,
    val done: Long = 0,
    val status: TransferStatus = TransferStatus.QUEUED,
    val error: String? = null,
    /** false = yang bentrok adalah folder, jadi tidak bisa diganti. */
    val canReplace: Boolean = true,
    val canRetry: Boolean = true,
    /** URI hasil unduhan di HP (untuk Buka / Bagikan). */
    val savedUri: String? = null,
    val savedMime: String? = null,
    val shareWhenDone: Boolean = false,
) {
    val percent: Int? get() = percentOf(done, total)
}

/** Isi file di HP yang akan diunggah. [open] bisa dipanggil lebih dari sekali (ulang setelah token diperbarui). */
interface UploadSource {
    val name: String
    /** Hanya petunjuk (penyedia dokumen kadang salah); -1 bila tidak diketahui. */
    val size: Long
    fun open(): InputStream
}

data class SavedFile(val uri: String, val name: String, val mime: String)

/** Tujuan simpan di HP. Setelah gagal/dibatalkan [abort] menghapus sisa file. */
interface DownloadSink {
    /** false = tujuan hanya bisa dipakai sekali (dokumen yang dipilih pengguna sudah dihapus saat gagal). */
    val reusable: Boolean
    fun open(): OutputStream
    fun commit(): SavedFile
    fun abort()
}

/** Gangguan di sisi HP (bukan jaringan), pesannya sudah siap ditampilkan. */
class LocalFileException(message: String, cause: Throwable? = null) : IOException(message, cause)

fun percentOf(done: Long, total: Long): Int? =
    if (total <= 0) null else ((done.coerceIn(0, total) * 100) / total).toInt()

/**
 * Meredam laporan progres (tiap 64 KB = ratusan kali per detik di WiFi cepat) agar layar tidak digambar ulang
 * terus-menerus: laporan pertama dan terakhir selalu lolos.
 */
class ProgressGate(private val intervalMs: Long = 250, private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var last: Long? = null

    fun pass(done: Long, total: Long): Boolean {
        val t = now()
        val prev = last
        if (prev != null && t - prev < intervalMs && !(total > 0 && done >= total)) return false
        last = t
        return true
    }
}
