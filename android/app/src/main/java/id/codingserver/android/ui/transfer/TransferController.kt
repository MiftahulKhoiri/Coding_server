package id.codingserver.android.ui.transfer

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.transfer.ContentUploadSource
import id.codingserver.android.data.transfer.DocumentSink
import id.codingserver.android.data.transfer.MediaStoreSink
import id.codingserver.android.data.transfer.TransferApi
import id.codingserver.android.data.transfer.TransferDirection
import id.codingserver.android.data.transfer.TransferItem
import id.codingserver.android.data.transfer.TransferManager
import id.codingserver.android.data.transfer.TransferNames
import id.codingserver.android.data.transfer.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Permintaan unduh; [path] kosong + [zip] = seluruh proyek. */
data class DownloadRequest(
    val projectId: String,
    val projectName: String,
    val path: String,
    val zip: Boolean,
    val size: Long = -1,
    val share: Boolean = false,
) {
    val fileName: String get() = if (zip) TransferNames.forZip(projectName, path) else TransferNames.forDevice(path.substringAfterLast('/'))
}

/** Ringkasan satu kelompok transfer yang sudah selesai semua; null = tidak ada yang perlu diberitahukan. */
fun batchSummary(items: List<TransferItem>): String? {
    if (items.isEmpty() || items.any { it.status.active }) return null
    val ok = items.filter { it.status == TransferStatus.DONE }
    val failed = items.filter { it.status == TransferStatus.FAILED }
    if (ok.isEmpty() && failed.isEmpty()) return null // hanya dibatalkan/dilewati oleh pengguna sendiri
    if (items.first().direction == TransferDirection.DOWNLOAD)
        return ok.firstOrNull()?.let { "${it.name} tersimpan di HP" } ?: "Unduhan gagal: ${failed.first().error}"
    val parts = mutableListOf<String>()
    if (ok.isNotEmpty()) parts += (if (ok.size == 1) ok.first().name else "${ok.size} file") + " terunggah ke ${items.first().place}"
    if (failed.isNotEmpty()) parts += if (items.size == 1) "Unggahan gagal: ${failed.first().error}" else "${failed.size} gagal"
    return parts.joinToString(", ")
}

/** Jembatan antara layar dan [TransferManager]; hidup di ViewModel sehingga transfer lanjut saat pindah layar. */
class TransferController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val client: () -> ApiClient?,
    private val toast: (String) -> Unit,
) {
    val manager = TransferManager(scope)

    /** File yang dibagikan aplikasi lain dan belum dipilihkan proyek/folder tujuannya. */
    private val _shared = MutableStateFlow<List<Uri>>(emptyList())
    val shared: StateFlow<List<Uri>> = _shared.asStateFlow()

    private var apiFor: Pair<ApiClient, TransferApi>? = null

    init {
        scope.launch {
            manager.finished.collect { it -> batchSummary(manager.items.value.filter { i -> i.batchId == it.batchId })?.let(toast) }
        }
    }

    private fun api(): TransferApi? {
        val c = client() ?: run { toast("Tidak terhubung ke server"); return null }
        apiFor?.let { (k, v) -> if (k === c) return v }
        return TransferApi(c.http, c.baseUrl).also { apiFor = c to it }
    }

    fun upload(projectId: String, projectName: String, folder: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val api = api() ?: return
        scope.launch {
            val sources = withContext(Dispatchers.IO) { uris.map { ContentUploadSource.of(app, it) } }
            manager.upload(api, projectId, projectName, folder, sources)
        }
    }

    /** true = lokasi simpan harus dipilih pengguna dulu (Android 8-9), lalu dikirim lewat `target`. */
    val needsTarget: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun download(r: DownloadRequest, target: Uri? = null) {
        val api = api() ?: return
        val sink = when {
            target != null -> DocumentSink(app, target, r.fileName)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> MediaStoreSink(app, r.fileName)
            else -> return
        }
        manager.download(api, r.projectId, r.projectName, r.path, r.zip, r.fileName, sink, r.size, r.share)
    }

    // ---------- dibagikan dari aplikasi lain ----------
    /** Terima ACTION_SEND / ACTION_SEND_MULTIPLE. Hanya URI content:// (file:// bisa menunjuk data privat aplikasi ini). */
    fun receive(intent: Intent) {
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> return
        }.filter { it.scheme == "content" }.distinct()
        if (uris.isEmpty()) { toast("Tidak ada file yang bisa diunggah dari aplikasi itu"); return }
        _shared.value = uris
        if (client() == null) toast("${uris.size} file siap diunggah. Pilih server lalu masuk")
    }

    fun dismissShared() { _shared.value = emptyList() }
}
