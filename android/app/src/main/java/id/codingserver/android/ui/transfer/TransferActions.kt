package id.codingserver.android.ui.transfer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import id.codingserver.android.data.transfer.TransferItem
import id.codingserver.android.ui.AppViewModel

private const val NO_PICKER = "HP ini tidak punya aplikasi pemilih file"

/** Pemilih file HP (banyak sekaligus, semua jenis). Panggil hasilnya dengan folder tujuan. */
@Composable
fun rememberUploadPicker(vm: AppViewModel, projectId: String, projectName: String): (folder: String) -> Unit {
    // Bertahan bila Android menutup layar ini selagi pemilih file terbuka.
    var folder by rememberSaveable(projectId) { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.transfers.upload(projectId, projectName, folder, uris)
    }
    return { f ->
        folder = f
        try { picker.launch(arrayOf("*/*")) } catch (_: ActivityNotFoundException) { vm.toast(NO_PICKER) }
    }
}

/** Mulai unduhan: langsung ke Download/CodingServer (Android 10+) atau tanya lokasinya dulu (Android 8-9). */
@Composable
fun rememberDownloader(vm: AppViewModel): (DownloadRequest) -> Unit {
    var pending by remember { mutableStateOf<DownloadRequest?>(null) }
    val creator = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val r = pending
        pending = null
        if (uri != null && r != null) vm.transfers.download(r, uri)
    }
    return { r ->
        if (!vm.transfers.needsTarget) vm.transfers.download(r)
        else {
            pending = r
            try { creator.launch(r.fileName) } catch (_: ActivityNotFoundException) { vm.toast(NO_PICKER) }
        }
    }
}

/** Buka hasil unduhan dengan aplikasi lain. false = tidak ada aplikasi yang bisa. */
fun openSaved(context: Context, item: TransferItem): Boolean {
    val uri = Uri.parse(item.savedUri ?: return false)
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.savedMime ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return start(context, view)
}

fun shareSaved(context: Context, item: TransferItem): Boolean {
    val uri = Uri.parse(item.savedUri ?: return false)
    val send = Intent(Intent.ACTION_SEND).setType(item.savedMime ?: "application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newUri(context.contentResolver, item.name, uri) // izin baca ikut lewat pemilih aplikasi
    return start(context, Intent.createChooser(send, "Bagikan ${item.name}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

private fun start(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) { // file sudah dihapus dari HP
    false
}
