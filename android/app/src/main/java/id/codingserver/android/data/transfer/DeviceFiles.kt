package id.codingserver.android.data.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * MIME untuk disimpan di HP. Hanya ekstensi yang dikenal Android; selain itu octet-stream, karena MediaStore menambah
 * ekstensi lain di belakang nama ("main.py.txt") bila MIME dan ekstensinya tidak cocok menurut tabel Android.
 */
fun deviceMime(name: String): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(TransferNames.extension(name)) ?: "application/octet-stream"

/** File di HP yang dipilih lewat pemilih dokumen atau dibagikan aplikasi lain. */
class ContentUploadSource(private val context: Context, private val uri: Uri, override val name: String,
                          override val size: Long) : UploadSource {
    override fun open(): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("penyedia file tidak memberi isi")

    companion object {
        /** Baca nama & ukuran (jangan di thread utama: penyedia cloud bisa lambat). */
        fun of(context: Context, uri: Uri): ContentUploadSource {
            var name: String? = null
            var size = -1L
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                        if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                    }
                }
            }
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            return ContentUploadSource(context, uri,
                TransferNames.forUpload(name ?: uri.lastPathSegment?.takeIf { '.' in it }, mime?.let {
                    MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }, stamp), size)
        }
    }
}

/** Android 10+: folder umum Download/CodingServer tanpa izin penyimpanan; tak terlihat aplikasi lain sampai selesai. */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaStoreSink(private val context: Context, private val name: String) : DownloadSink {
    override val reusable = true
    private val mime = deviceMime(name)
    private var uri: Uri? = null

    override fun open(): OutputStream {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val r = context.contentResolver
        val u = r.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v)
            ?: throw FileNotFoundException("folder Download tidak tersedia")
        uri = u
        return r.openOutputStream(u, "w") ?: throw FileNotFoundException("folder Download tidak bisa ditulis")
    }

    override fun commit(): SavedFile {
        val u = checkNotNull(uri)
        val r = context.contentResolver
        r.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        // MediaStore memberi nama lain bila sudah ada file bernama sama ("foto (1).jpg").
        val actual = runCatching {
            r.query(u, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        uri = null
        return SavedFile(u.toString(), actual ?: name, mime)
    }

    override fun abort() {
        uri?.let { context.contentResolver.delete(it, null, null) }
        uri = null
    }

    companion object { const val FOLDER = "CodingServer" }
}

/** Android 8-9: dokumen yang lokasinya dipilih pengguna (ACTION_CREATE_DOCUMENT), juga tanpa izin penyimpanan. */
class DocumentSink(private val context: Context, private val uri: Uri, private val name: String) : DownloadSink {
    override val reusable = false

    override fun open(): OutputStream =
        context.contentResolver.openOutputStream(uri, "w") ?: throw FileNotFoundException("lokasi tidak bisa ditulis")

    override fun commit() = SavedFile(uri.toString(), name, deviceMime(name))

    override fun abort() { DocumentsContract.deleteDocument(context.contentResolver, uri) }
}
