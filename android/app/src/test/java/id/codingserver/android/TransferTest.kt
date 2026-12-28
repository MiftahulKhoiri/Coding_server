package id.codingserver.android

import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.data.api.LoginRequest
import id.codingserver.android.data.api.TokenResponse
import id.codingserver.android.data.api.ApiJson
import id.codingserver.android.data.api.normalizeBaseUrl
import id.codingserver.android.data.transfer.ConflictChoice
import id.codingserver.android.data.transfer.DownloadSink
import id.codingserver.android.data.transfer.ProgressGate
import id.codingserver.android.data.transfer.SavedFile
import id.codingserver.android.data.transfer.TransferApi
import id.codingserver.android.data.transfer.TransferDirection
import id.codingserver.android.data.transfer.TransferItem
import id.codingserver.android.data.transfer.TransferManager
import id.codingserver.android.data.transfer.TransferNames
import id.codingserver.android.data.transfer.TransferStatus
import id.codingserver.android.data.transfer.UploadSource
import id.codingserver.android.data.transfer.percentOf
import id.codingserver.android.data.transfer.transferError
import id.codingserver.android.ui.projects.FileAction
import id.codingserver.android.ui.projects.fileActions
import id.codingserver.android.ui.transfer.DownloadRequest
import id.codingserver.android.ui.transfer.batchSummary
import id.codingserver.android.ui.transfer.cardTitle
import id.codingserver.android.ui.transfer.progressText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Authenticator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

private class Bytes(override val name: String, val data: ByteArray, override val size: Long = data.size.toLong()) : UploadSource {
    var opened = 0
    override fun open(): InputStream { opened++; return ByteArrayInputStream(data) }
}

private class MemorySink(override val reusable: Boolean = true, val failWrite: Boolean = false) : DownloadSink {
    var out = ByteArrayOutputStream()
    var aborted = 0
    var committed = false
    override fun open(): OutputStream {
        out = ByteArrayOutputStream()
        return if (!failWrite) out else object : OutputStream() {
            override fun write(b: Int) = throw java.io.IOException("write failed: ENOSPC (No space left on device)")
        }
    }
    override fun commit(): SavedFile { committed = true; return SavedFile("content://x/1", "hasil.bin", "application/octet-stream") }
    override fun abort() { aborted++ }
}

class TransferTest {
    // ---------- aturan murni ----------
    @Test fun uploadNamesAreCleaned() {
        assertEquals("foto liburan 日本.jpg", TransferNames.forUpload("foto liburan 日本.jpg", "jpg", "S"))
        assertEquals("passwd", TransferNames.forUpload("../../etc/passwd", null, "S"))
        assertEquals("a_b.txt", TransferNames.forUpload("a\nb.txt", null, "S"))
        assertEquals("berkas-S.png", TransferNames.forUpload(null, "png", "S"))
        assertEquals("berkas-S", TransferNames.forUpload("  ", null, "S"))
        assertEquals("berkas-S", TransferNames.forUpload(".git", null, "S"))
        val long = TransferNames.forUpload("😀".repeat(100) + ".JPEG", null, "S")
        assertTrue(long.toByteArray().size <= 255 && long.endsWith("😀.JPEG"))
        assertFalse(long.contains('\uFFFD'))
    }

    @Test fun deviceAndZipNames() {
        assertEquals("a_b_c.txt", TransferNames.forDevice("a:b?c.txt"))
        assertEquals(".env", TransferNames.forDevice(".env"))
        assertEquals("berkas", TransferNames.forDevice("..."))
        assertEquals("Proyek _1.zip", TransferNames.forZip("Proyek /1", ""))
        assertEquals("utils.zip", TransferNames.forZip("P", "src/utils"))
        assertEquals("main.py", DownloadRequest("p", "P", "src/main.py", zip = false).fileName)
        assertEquals("P.zip", DownloadRequest("p", "P", "", zip = true).fileName)
    }

    @Test fun binaryDetection() {
        assertTrue(TransferNames.looksBinary("a.PNG", null))
        assertTrue(TransferNames.looksBinary("aneh", "image/x-foo"))
        assertFalse(TransferNames.looksBinary("logo.svg", "image/svg+xml"))
        assertFalse(TransferNames.looksBinary("main.ts", "video/mp2t"))  // TypeScript, bukan video
        assertFalse(TransferNames.looksBinary(".env", null))
        assertFalse(TransferNames.looksBinary("Makefile", null))
    }

    @Test fun progressIsThrottledButEndsExact() {
        var t = 0L
        val g = ProgressGate(250) { t }
        assertTrue(g.pass(0, 100))
        t = 100; assertFalse(g.pass(10, 100))
        t = 250; assertTrue(g.pass(20, 100))
        t = 251; assertTrue(g.pass(100, 100))
        assertEquals(50, percentOf(5, 10)); assertNull(percentOf(5, -1)); assertNull(percentOf(0, 0)); assertEquals(100, percentOf(20, 10))
    }

    @Test fun errorMessages() {
        assertEquals("Server perlu diperbarui ke 1.30.0 untuk unggah & unduh file", transferError(404, """{"detail":"Not Found"}""").message)
        assertEquals("server_old", transferError(405, """{"detail":"Method Not Allowed"}""").code)
        // 404 milik server baru (file/proyek tidak ada) tidak boleh disebut "server lama"
        assertEquals("'x' tidak ditemukan", transferError(404, """{"error":{"code":"not_found","message":"'x' tidak ditemukan"}}""").message)
        assertEquals("too_large", transferError(413, "<html>").code)
        assertEquals("Server menjawab 502", transferError(502, "<html>").message)
    }

    @Test fun actionsFollowPermissions() {
        val file = FileEntry("a.py", "a.py", "file")
        val dir = FileEntry("src", "src", "folder")
        assertEquals(listOf(FileAction.OPEN, FileAction.DOWNLOAD, FileAction.SHARE, FileAction.FAVORITE), fileActions(file, setOf("read")))
        assertEquals(listOf(FileAction.DOWNLOAD), fileActions(dir, setOf("read")))
        val dev = fileActions(dir, setOf("read", "write", "delete", "terminal"))
        assertTrue(FileAction.UPLOAD in dev && dev.last() == FileAction.DELETE)
        assertFalse(FileAction.UPLOAD in fileActions(file, setOf("read", "write")))
        assertFalse(FileAction.UPLOAD in fileActions(FileEntry("hooks", ".git/hooks", "folder"), setOf("read", "write")))
    }

    @Test fun cardAndSummaryTexts() {
        fun up(id: Long, st: TransferStatus, name: String = "f$id") =
            TransferItem(id, 1, TransferDirection.UPLOAD, name, "P/src", "p", "src", total = 100, done = 50, status = st, error = "x".takeIf { st == TransferStatus.FAILED })
        assertEquals("Mengunggah 2/3 · f2", cardTitle(listOf(up(1, TransferStatus.DONE), up(2, TransferStatus.RUNNING), up(3, TransferStatus.QUEUED))))
        assertEquals("50 B / 100 B · 50%", progressText(up(1, TransferStatus.RUNNING)))
        assertEquals("50 B", progressText(up(1, TransferStatus.RUNNING).copy(total = -1)))
        assertNull(batchSummary(listOf(up(1, TransferStatus.DONE), up(2, TransferStatus.QUEUED))))
        assertNull(batchSummary(listOf(up(1, TransferStatus.CANCELLED))))
        assertEquals("2 file terunggah ke P/src, 1 gagal", batchSummary(listOf(up(1, TransferStatus.DONE), up(2, TransferStatus.DONE), up(3, TransferStatus.FAILED))))
        assertEquals("Unggahan gagal: x", batchSummary(listOf(up(1, TransferStatus.FAILED))))
    }

    // ---------- lewat jaringan (server tiruan) ----------
    /** Server mini: menyimpan nama yang sudah ada, menjawab 409/201 seperti backend. */
    private class Fake(vararg existing: String) : Dispatcher() {
        val files = existing.toMutableSet()
        val policies = mutableListOf<String>()
        var download: () -> MockResponse = { MockResponse() }
        // Isi selalu diminta (100 Continue): MockWebServer tidak bisa menolak sebelum isi terkirim.
        override fun peek() = MockResponse().setSocketPolicy(SocketPolicy.CONTINUE_ALWAYS)
        @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
            val u = request.requestUrl!!
            if (!u.encodedPath.endsWith("/files/upload")) return download()
            val name = u.queryParameter("name")!!
            val conflict = u.queryParameter("conflict")!!
            policies += "$name:$conflict"
            if (name == "folder" && conflict != "rename") return error(409, "folder_exists")
            if (name in files && conflict == "error") return error(409, "file_exists")
            val final = if (name in files && conflict == "rename") "$name (1)" else name
            files += final
            val body = request.body.readByteArray()
            return MockResponse().setResponseCode(201)
                .setBody("""{"name":"$final","path":"$final","size":${body.size},"sha256":"${sha(body)}","renamed":${final != name}}""")
        }
        private fun error(status: Int, code: String) = MockResponse().setResponseCode(status).setBody("""{"error":{"code":"$code","message":"m"}}""")
    }

    private fun withServer(d: Dispatcher, block: suspend CoroutineScope.(MockWebServer, TransferApi) -> Unit) {
        MockWebServer().use { s -> s.dispatcher = d; s.start(); runBlocking { withTimeout(20_000) { block(s, TransferApi(OkHttpClient(), s.url("/").toString())) } } }
    }

    private suspend fun TransferManager.settle(vararg st: TransferStatus): List<TransferItem> {
        val done = if (st.isEmpty()) setOf(TransferStatus.DONE, TransferStatus.FAILED, TransferStatus.CANCELLED, TransferStatus.SKIPPED) else st.toSet()
        return items.first { l -> l.isNotEmpty() && l.all { it.status in done } }
    }

    @Test fun uploadStreamsBinaryWithoutContentLength() = withServer(Fake()) { s, api ->
        val data = ByteArray(300_000) { (it * 31).toByte() }
        val seen = mutableListOf<Long>()
        // ukuran dari penyedia dokumen salah: unggahan tetap utuh
        val r = api.upload("p 1", "src/é", Bytes("a&b=c 日.bin", data, size = 7), id.codingserver.android.data.transfer.ConflictPolicy.ERROR) { d, _ -> seen += d }
        assertEquals(300_000, r.size)
        val q = s.takeRequest()
        assertEquals("100-continue", q.getHeader("Expect")); assertNull(q.getHeader("Content-Length"))
        assertEquals("src/é", q.requestUrl!!.queryParameter("path")); assertEquals("a&b=c 日.bin", q.requestUrl!!.queryParameter("name"))
        assertEquals(0L, seen.first()); assertEquals(300_000L, seen.last())
    }

    @Test fun conflictAsksOnceThenAppliesToAll() = withServer(Fake("a", "b", "c", "folder")) { _, api ->
        val m = TransferManager(this)
        m.upload(api, "p", "P", "", listOf("a", "baru", "b", "c", "folder").map { Bytes(it, byteArrayOf(1)) })
        // file yang tidak bentrok tetap jalan
        val l = m.settle(TransferStatus.CONFLICT, TransferStatus.DONE)
        assertEquals(TransferStatus.DONE, l.single { it.name == "baru" }.status)
        assertFalse(l.single { it.name == "folder" }.canReplace)
        m.resolve(l.first().id, ConflictChoice.REPLACE, applyToAll = true)
        val l2 = m.items.first { x -> x.count { it.status == TransferStatus.DONE } == 4 }
        // folder tidak bisa diganti: tetap ditanyakan
        assertEquals(TransferStatus.CONFLICT, l2.single { it.name == "folder" }.status)
        m.resolve(l2.last().id, ConflictChoice.RENAME, applyToAll = false)
        assertEquals("folder (1)", m.settle().last().name)
        m.clearFinished()
        assertTrue(m.items.value.isEmpty())
    }

    @Test fun skipAndCancelQueue() = withServer(Fake("a")) { _, api ->
        val m = TransferManager(this)
        m.upload(api, "p", "P", "", listOf(Bytes("a", byteArrayOf(1))))
        m.resolve(m.settle(TransferStatus.CONFLICT).single().id, ConflictChoice.SKIP, false)
        assertEquals(TransferStatus.SKIPPED, m.settle().single().status)
        val src = Bytes("z", byteArrayOf(1))
        m.upload(api, "p", "P", "", listOf(Bytes("y", byteArrayOf(1)), src))
        m.cancel(m.items.value.last().id)
        val l = m.settle()
        assertEquals(listOf(TransferStatus.DONE, TransferStatus.CANCELLED), l.map { it.status })
        assertEquals(0, src.opened)
        m.retry(l.last().id)
        m.items.first { x -> x.all { it.status == TransferStatus.DONE } }
        assertEquals(1, src.opened)
    }

    @Test fun downloadSavesAndReportsProgress() {
        val data = ByteArray(200_000) { it.toByte() }
        withServer(Fake().apply { download = { MockResponse().setBody(Buffer().write(data)) } }) { _, api ->
            val sink = MemorySink()
            val m = TransferManager(this)
            m.download(api, "p", "P", "x/hasil.bin", zip = false, name = "hasil.bin", sink = sink)
            val i = m.settle().single()
            assertEquals(TransferStatus.DONE, i.status); assertEquals("content://x/1", i.savedUri); assertEquals(100, i.percent)
            assertArrayEquals(data, sink.out.toByteArray()); assertTrue(sink.committed); assertEquals(0, sink.aborted)
        }
    }

    @Test fun brokenDownloadIsDeletedAndCanBeRetried() {
        var n = 0
        val f = Fake().apply { download = {
            val r = MockResponse().setBody(Buffer().write(ByteArray(500_000)))
            if (n++ == 0) r.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) else r
        } }
        withServer(f) { _, api ->
            val sink = MemorySink()
            val m = TransferManager(this)
            val id = m.download(api, "p", "P", "x", zip = false, name = "x", sink = sink)
            assertEquals(TransferStatus.FAILED, m.settle().single().status)
            assertEquals(1, sink.aborted); assertFalse(sink.committed)
            m.retry(id)
            m.items.first { it.single().status == TransferStatus.DONE }
            assertTrue(sink.committed); assertEquals(500_000, sink.out.size())
        }
    }

    @Test fun cancelRunningDownloadCutsConnectionAndCleansUp() {
        val slow = Fake().apply { download = { MockResponse().setBody(Buffer().write(ByteArray(1_000_000))).throttleBody(10_000, 1, TimeUnit.SECONDS) } }
        withServer(slow) { _, api ->
            val sink = MemorySink()
            val m = TransferManager(this) { ProgressGate(0) }
            val id = m.download(api, "p", "P", "x", zip = false, name = "x", sink = sink)
            m.items.first { it.single().done > 0 }
            val t = System.nanoTime()
            m.cancel(id)
            assertEquals(TransferStatus.CANCELLED, m.items.value.single().status)
            while (sink.aborted == 0) delay(5)
            assertTrue((System.nanoTime() - t) / 1_000_000 < 2_000)
            assertFalse(sink.committed)
        }
    }

    @Test fun fullPhoneStorageIsExplained() = withServer(Fake().apply { download = { MockResponse().setBody("isi") } }) { _, api ->
        val sink = MemorySink(reusable = false, failWrite = true)
        val m = TransferManager(this)
        m.download(api, "p", "P", "x", zip = false, name = "x", sink = sink)
        val i = m.settle().single()
        assertEquals("Gagal menyimpan di HP: penyimpanan HP penuh", i.error)
        assertEquals(1, sink.aborted); assertFalse(i.canRetry)
    }

    @Test fun unreadableSourceIsExplained() = withServer(Fake()) { _, api ->
        val m = TransferManager(this)
        m.upload(api, "p", "P", "", listOf(object : UploadSource {
            override val name = "x"; override val size = 1L
            override fun open(): InputStream = throw SecurityException("Permission Denial")
        }))
        assertEquals("File di HP tidak bisa dibaca: izin aksesnya sudah berakhir, pilih ulang filenya", m.settle().single().error)
    }

    // ---------- backend asli (CS_SERVER_URL, seperti BackendIntegrationTest) ----------
    @Test fun realBackendRoundTrip(): Unit = runBlocking {
        val base = System.getenv("CS_SERVER_URL").orEmpty()
        val pw = System.getenv("CS_ADMIN_PASSWORD").orEmpty()
        assumeTrue("CS_SERVER_URL tidak diisi", base.isNotBlank() && pw.isNotBlank())
        val url = normalizeBaseUrl(base)
        val json = "application/json".toMediaType()
        val plain = OkHttpClient()
        fun call(path: String, body: String?, token: String?, method: String = "POST"): String {
            val b = Request.Builder().url(url + "api/v1/" + path).method(method, body?.toRequestBody(json))
            if (token != null) b.header("Authorization", "Bearer $token")
            return plain.newCall(b.build()).execute().use { r -> check(r.isSuccessful) { "${r.code}" }; r.body!!.string() }
        }
        val token = ApiJson.decodeFromString<TokenResponse>(
            call("auth/login", ApiJson.encodeToString(LoginRequest.serializer(), LoginRequest("admin", pw)), null)).access_token
        var refreshed = 0
        // Token pertama kedaluwarsa: server menjawab 401, Authenticator mengulang dengan token baru (seperti ApiClient).
        val http = OkHttpClient.Builder()
            .addInterceptor { c -> c.proceed(if (c.request().header("Authorization") != null) c.request() else
                c.request().newBuilder().header("Authorization", "Bearer basi").build()) }
            .authenticator(Authenticator { _, r -> refreshed++; r.request.newBuilder().header("Authorization", "Bearer $token").build() })
            .build()
        val api = TransferApi(http, url)
        val pid = ApiJson.decodeFromString<id.codingserver.android.data.api.Project>(call("projects", """{"name":"android-tr"}""", token)).id
        try {
            val data = ByteArray(3_000_000) { (it * 7 + it / 255).toByte() }
            val m = TransferManager(this)
            val src = Bytes("foto é.bin", data)
            m.upload(api, pid, "P", "aset", listOf(src))
            assertEquals(null, m.settle().single().error)
            assertEquals(1, refreshed)
            assertEquals("isi tidak dikirim sebelum token diterima", 1, src.opened)
            // bentrok diketahui tanpa membaca file dari HP
            val again = Bytes("foto é.bin", data)
            m.upload(api, pid, "P", "aset", listOf(again))
            val c = m.settle(TransferStatus.CONFLICT).single()
            assertEquals(0, again.opened)
            m.resolve(c.id, ConflictChoice.RENAME, false)
            assertEquals("foto é (1).bin", m.settle(TransferStatus.DONE).single().name)
            val one = MemorySink()
            m.download(api, pid, "P", "aset/foto é.bin", zip = false, name = "x", sink = one)
            m.settle(TransferStatus.DONE)
            assertArrayEquals(data, one.out.toByteArray())
            val zip = MemorySink()
            m.download(api, pid, "P", "", zip = true, name = "x.zip", sink = zip)
            m.settle(TransferStatus.DONE)
            // ZipInputStream = pembaca ZIP paling ketat di Android (membaca berurutan tanpa daftar isi)
            val got = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zip.out.toByteArray())).use { z ->
                while (true) { val e = z.nextEntry ?: break; got[e.name] = z.readBytes() }
            }
            assertEquals(setOf("$pid/aset/foto é.bin", "$pid/aset/foto é (1).bin"), got.keys)
            assertArrayEquals(data, got["$pid/aset/foto é.bin"])
            m.download(api, pid, "P", "tidak-ada", zip = false, name = "x", sink = MemorySink())
            assertEquals("'tidak-ada' tidak ditemukan", m.settle(TransferStatus.FAILED).single().error)
        } finally {
            call("projects/$pid", null, token, "DELETE")
        }
    }
}
