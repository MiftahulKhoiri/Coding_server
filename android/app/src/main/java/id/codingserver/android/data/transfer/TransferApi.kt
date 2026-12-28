package id.codingserver.android.data.transfer

import id.codingserver.android.data.api.ApiException
import id.codingserver.android.data.api.ApiJson
import id.codingserver.android.data.api.ErrorResponse
import id.codingserver.android.data.api.toApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

typealias OnProgress = (done: Long, total: Long) -> Unit

@Serializable
data class UploadResult(val name: String, val path: String, val size: Long = 0, val sha256: String = "", val renamed: Boolean = false)

/** Jawaban server yang bukan 2xx → pesan untuk pengguna. */
fun transferError(status: Int, body: String?): ApiException {
    val err = body?.let { runCatching { ApiJson.decodeFromString<ErrorResponse>(it).error }.getOrNull() }
    return when {
        // Server lama tidak punya endpoint-nya: 404/405 bawaan FastAPI ({"detail":"Not Found"}), bukan format error kita.
        err == null && (status == 404 || status == 405) ->
            ApiException("server_old", "Server perlu diperbarui ke $MIN_SERVER untuk unggah & unduh file", status)
        status == 401 -> ApiException("unauthorized", "Sesi berakhir, masuk lagi lalu ulangi", status)
        err == null && status == 413 -> ApiException("too_large", "File terlalu besar untuk server/proxy", status)
        else -> ApiException(err?.code ?: "http_$status", err?.message?.takeIf { it.isNotBlank() } ?: "Server menjawab $status", status)
    }
}

private const val MIN_SERVER = "1.30.0"

/**
 * Transfer file dengan OkHttp langsung (bukan Retrofit) agar isi file mengalir tanpa ditampung di memori.
 * [http] = klien milik ApiClient: token Bearer & refresh 401 tetap berlaku.
 */
class TransferApi(http: OkHttpClient, private val baseUrl: String) {
    // Tanpa batas waktu total (file besar di WiFi lambat bisa lama); yang dibatasi hanya diam tanpa data sama sekali.
    // Baca 180 dtk: setelah isi terkirim, server masih menulis ke kartu SD sebelum menjawab.
    private val http = http.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun url(endpoint: String, vararg params: Pair<String, String>): HttpUrl =
        "${baseUrl.trimEnd('/')}/api/v1/files/$endpoint".toHttpUrl().newBuilder()
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    suspend fun upload(projectId: String, folder: String, source: UploadSource, policy: ConflictPolicy,
                       onProgress: OnProgress): UploadResult {
        val body = SourceBody(source, onProgress)
        val params = mutableListOf("project_id" to projectId, "path" to folder, "name" to source.name, "conflict" to policy.api)
        if (source.size >= 0) params += "size" to source.size.toString()
        val req = Request.Builder().url(url("upload", *params.toTypedArray()))
            // Server memeriksa token, izin, nama bentrok, dan batas ukuran SEBELUM isi file dikirim; tanpa ini file
            // 200 MB terkirim penuh hanya untuk dijawab 401/409.
            .header("Expect", "100-continue")
            .post(body).build()
        val res = run(req) { r ->
            if (!r.isSuccessful) throw transferError(r.code, r.body?.string())
            ApiJson.decodeFromString<UploadResult>(r.body?.string().orEmpty())
        }
        if (res.sha256.isNotEmpty() && !res.sha256.equals(body.sha256, ignoreCase = true))
            throw ApiException("corrupt", "Isi file di server tidak sama dengan di HP. Unggah ulang")
        return res
    }

    /** Unduh file, atau folder/proyek sebagai ZIP bila [zip]. Total ZIP tidak diketahui (-1). */
    suspend fun download(projectId: String, path: String, zip: Boolean, sink: DownloadSink, onProgress: OnProgress): SavedFile {
        val req = Request.Builder().url(url(if (zip) "download-zip" else "download", "project_id" to projectId, "path" to path))
            .header("Accept-Encoding", "identity").build()
        return run(req) { r ->
            if (!r.isSuccessful) throw transferError(r.code, r.body?.string())
            val body = r.body ?: throw IOException("Jawaban kosong")
            val total = body.contentLength()
            var ok = false
            try {
                val out = try { sink.open() } catch (e: Exception) { throw localError("Tidak bisa membuat file di HP", e) }
                var done = 0L
                onProgress(0, total)
                out.use {
                    val input = body.byteStream()
                    val buf = ByteArray(BLOCK)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        try { it.write(buf, 0, n) } catch (e: IOException) { throw localError("Gagal menyimpan di HP", e) }
                        done += n
                        onProgress(done, total)
                    }
                }
                if (total >= 0 && done != total) throw IOException("unduhan terpotong ($done dari $total byte)")
                val saved = try { sink.commit() } catch (e: Exception) { throw localError("Gagal menyimpan di HP", e) }
                ok = true
                saved
            } finally {
                if (!ok) runCatching { sink.abort() }
            }
        }
    }

    /** Jalankan di IO; membatalkan coroutine langsung memutus koneksi (server lalu membuang file setengah jadi). */
    private suspend fun <T> run(req: Request, block: (Response) -> T): T = withContext(Dispatchers.IO) {
        val call = http.newCall(req)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            val r = runCatching { call.execute().use(block) }
            if (cont.isActive) r.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
        }
    }

    private class SourceBody(private val source: UploadSource, private val onProgress: OnProgress) : RequestBody() {
        @Volatile var sha256: String = ""
            private set

        override fun contentType() = OCTET

        // Selalu chunked: ukuran dari penyedia dokumen bisa salah, dan Content-Length yang meleset menggagalkan request.
        override fun contentLength() = -1L

        // Dibuka ulang setiap kali OkHttp mengirim ulang (token diperbarui setelah 401).
        override fun writeTo(sink: BufferedSink) {
            val md = MessageDigest.getInstance("SHA-256")
            val input = try { source.open() } catch (e: Exception) { throw localError("File di HP tidak bisa dibaca", e) }
            input.use {
                val buf = ByteArray(BLOCK)
                var done = 0L
                onProgress(0, source.size)
                while (true) {
                    val n = try { it.read(buf) } catch (e: Exception) { throw localError("File di HP tidak bisa dibaca", e) }
                    if (n < 0) break
                    sink.write(buf, 0, n)
                    md.update(buf, 0, n)
                    done += n
                    onProgress(done, source.size)
                }
            }
            sha256 = md.digest().joinToString("") { "%02x".format(it) }
        }
    }

    companion object {
        private const val BLOCK = 64 * 1024
        private val OCTET = "application/octet-stream".toMediaType()

        private fun localError(what: String, e: Exception): LocalFileException {
            val m = e.message.orEmpty()
            val why = when {
                "ENOSPC" in m || "No space left" in m -> "penyimpanan HP penuh"
                e is SecurityException -> "izin aksesnya sudah berakhir, pilih ulang filenya"
                else -> m.ifBlank { e.javaClass.simpleName }
            }
            return LocalFileException("$what: $why", e)
        }

        /** Pesan kegagalan yang dimengerti pengguna. */
        fun describe(e: Throwable): ApiException =
            if (e is LocalFileException) ApiException("local", e.message ?: "Gangguan penyimpanan HP") else e.toApiException()
    }
}
