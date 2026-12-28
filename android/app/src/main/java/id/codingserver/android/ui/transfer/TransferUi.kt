package id.codingserver.android.ui.transfer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.transfer.ConflictChoice
import id.codingserver.android.data.transfer.TransferDirection
import id.codingserver.android.data.transfer.TransferItem
import id.codingserver.android.data.transfer.TransferManager
import id.codingserver.android.data.transfer.TransferStatus
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.AuthState
import id.codingserver.android.ui.common.formatBytes

/** Teks progres: "12.0 MB / 80.0 MB · 15%"; tanpa total (ZIP) hanya jumlah yang sudah diterima. */
fun progressText(item: TransferItem): String = when (item.status) {
    TransferStatus.QUEUED -> "Menunggu giliran"
    TransferStatus.RUNNING -> when {
        item.total > 0 && item.done >= item.total && item.direction == TransferDirection.UPLOAD -> "Menyimpan di server…"
        item.total > 0 -> "${formatBytes(item.done)} / ${formatBytes(item.total)} · ${item.percent}%"
        else -> formatBytes(item.done)
    }
    TransferStatus.CONFLICT -> "Nama sudah ada di server"
    TransferStatus.DONE -> formatBytes(item.done)
    TransferStatus.FAILED -> item.error ?: "Gagal"
    TransferStatus.CANCELLED -> "Dibatalkan"
    TransferStatus.SKIPPED -> "Dilewati"
}

/** Judul kartu ringkas untuk sekumpulan transfer. */
fun cardTitle(items: List<TransferItem>): String {
    val now = items.firstOrNull { it.status == TransferStatus.RUNNING }
    if (now != null) {
        val batch = items.filter { it.batchId == now.batchId }
        val verb = if (now.direction == TransferDirection.UPLOAD) "Mengunggah" else "Mengunduh"
        val nth = if (batch.size > 1) " ${batch.indexOf(now) + 1}/${batch.size}" else ""
        return "$verb$nth · ${now.name}"
    }
    if (items.any { it.status == TransferStatus.CONFLICT }) return "Menunggu pilihanmu"
    if (items.any { it.status == TransferStatus.QUEUED }) return "Menyiapkan transfer…"
    val failed = items.count { it.status == TransferStatus.FAILED }
    if (failed > 0) return if (items.size == 1) "Gagal · ${items[0].name}" else "$failed dari ${items.size} transfer gagal"
    return if (items.size == 1) items[0].name else "${items.size} transfer selesai"
}

/** Kartu transfer ringkas; ketuk untuk daftar lengkap. Tidak menggambar apa pun bila tidak ada transfer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferCard(vm: AppViewModel, modifier: Modifier = Modifier) {
    val manager = vm.transfers.manager
    val items by manager.items.collectAsState()
    var sheet by remember { mutableStateOf(false) }
    if (items.isEmpty()) return
    val now = items.firstOrNull { it.status == TransferStatus.RUNNING }
    val active = items.any { it.status.active }
    Surface(modifier.fillMaxWidth(), tonalElevation = 3.dp, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.clickable(onClickLabel = "Lihat semua transfer") { sheet = true }) {
            Row(Modifier.padding(start = 12.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusIcon(now ?: items.last())
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(cardTitle(items), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    (now ?: items.singleOrNull())?.let {
                        Text(progressText(it), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                             color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (active) IconButton(onClick = { manager.cancelAll() }) { Icon(Icons.Default.Close, "Batalkan semua transfer") }
                else {
                    items.singleOrNull()?.let { ItemActions(vm, manager, it) }
                    IconButton(onClick = { manager.clearFinished() }) { Icon(Icons.Default.Close, "Tutup") }
                }
            }
            if (now != null) Progress(now)
        }
    }
    if (sheet) ModalBottomSheet(onDismissRequest = { sheet = false }) {
        Text("Transfer file", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.padding(top = 8.dp, bottom = 24.dp)) { items(items, key = { it.id }) { TransferRow(vm, manager, it) } }
    }
}

@Composable
private fun Progress(item: TransferItem) {
    val p = item.percent
    val m = Modifier.fillMaxWidth()
    if (p != null) LinearProgressIndicator(progress = { p / 100f }, modifier = m) else LinearProgressIndicator(m)
}

@Composable
private fun StatusIcon(item: TransferItem) {
    val (icon: ImageVector, tint) = when (item.status) {
        TransferStatus.DONE -> Icons.Default.CheckCircle to MaterialTheme.colorScheme.primary
        TransferStatus.FAILED, TransferStatus.CONFLICT -> Icons.Default.ErrorOutline to MaterialTheme.colorScheme.error
        else -> (if (item.direction == TransferDirection.UPLOAD) Icons.Default.Upload else Icons.Default.Download) to
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    Icon(icon, null, tint = tint)
}

@Composable
private fun TransferRow(vm: AppViewModel, manager: TransferManager, item: TransferItem) {
    Column(Modifier.padding(start = 16.dp, end = 4.dp)) {
        Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusIcon(item)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(progressText(item), maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                     color = if (item.status == TransferStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(item.place, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.labelSmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ItemActions(vm, manager, item)
            if (item.status.active) IconButton(onClick = { manager.cancel(item.id) }) { Icon(Icons.Default.Close, "Batalkan ${item.name}") }
        }
        if (item.status == TransferStatus.RUNNING) Progress(item)
    }
}

@Composable
private fun ItemActions(vm: AppViewModel, manager: TransferManager, item: TransferItem) {
    val context = LocalContext.current
    val noApp = { vm.toast("Tidak ada aplikasi untuk membuka ${item.name}, atau filenya sudah dihapus") }
    if (item.status == TransferStatus.DONE && item.savedUri != null) {
        IconButton(onClick = { if (!openSaved(context, item)) noApp() }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Buka") }
        IconButton(onClick = { if (!shareSaved(context, item)) noApp() }) { Icon(Icons.Default.Share, "Bagikan") }
    }
    if ((item.status == TransferStatus.FAILED || item.status == TransferStatus.CANCELLED) && item.canRetry)
        IconButton(onClick = { manager.retry(item.id) }) { Icon(Icons.Default.Refresh, "Ulangi") }
}

/** Bagian transfer yang harus muncul di layar mana pun: pertanyaan nama bentrok, file kiriman aplikasi lain, bagikan. */
@Composable
fun TransferOverlays(vm: AppViewModel) {
    val manager = vm.transfers.manager
    val items by manager.items.collectAsState()
    val shared by vm.transfers.shared.collectAsState()
    val auth by vm.auth.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(manager) {
        manager.finished.collect { if (it.status == TransferStatus.DONE && it.shareWhenDone) shareSaved(context, it) }
    }
    items.firstOrNull { it.status == TransferStatus.CONFLICT }?.let { c ->
        val rest = items.count { it.batchId == c.batchId && it.id != c.id && it.status.active }
        ConflictDialog(c, rest, onChoose = { choice, all -> manager.resolve(c.id, choice, all) }, onDismiss = { manager.cancel(c.id) })
    }
    if (shared.isNotEmpty() && auth == AuthState.LOGGED_IN) UploadTargetSheet(vm, shared, onDismiss = { vm.transfers.dismissShared() })
}

@Composable
private fun ConflictDialog(item: TransferItem, rest: Int, onChoose: (ConflictChoice, Boolean) -> Unit, onDismiss: () -> Unit) {
    var all by remember(item.batchId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (item.canReplace) "File sudah ada" else "Nama dipakai folder") },
        text = {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text("\"${item.name}\" sudah ada di ${item.place}.")
                if (item.canReplace) Text("Bila diganti, versi lama masuk riwayat file (maks. 10 MB).",
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                if (rest > 0) Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)
                        .toggleable(all, role = Role.Checkbox) { all = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(all, null)
                    Text("Terapkan ke semua ($rest file lain)", Modifier.padding(start = 12.dp))
                }
            }
        },
        // Tiga pilihan bertumpuk: teksnya terlalu panjang untuk sebaris di layar HP.
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { onChoose(ConflictChoice.RENAME, all) }) { Text("Simpan dengan nama baru") }
                if (item.canReplace) TextButton(onClick = { onChoose(ConflictChoice.REPLACE, all) }) { Text("Ganti") }
                TextButton(onClick = { onChoose(ConflictChoice.SKIP, all) }) { Text("Lewati") }
            }
        },
    )
}
