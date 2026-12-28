package id.codingserver.android.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.CodingServerApp
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.data.api.normalizeBaseUrl
import id.codingserver.android.data.api.validateBaseUrl
import id.codingserver.android.data.settings.ServerProfile
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.kit.ActionSheet
import id.codingserver.android.ui.common.kit.AppTopBar
import id.codingserver.android.ui.common.kit.ButtonRow
import id.codingserver.android.ui.common.kit.ConfirmSheet
import id.codingserver.android.ui.common.kit.EmptyState
import id.codingserver.android.ui.common.kit.IconTile
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.KitAction
import id.codingserver.android.ui.common.kit.KitSheet
import id.codingserver.android.ui.common.kit.ListRow
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.SecondaryButton
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.common.kit.dangerText
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Hasil uji sambungan satu server. */
private data class Probe(val tone: Tone, val label: String, val detail: String = "")

/**
 * Daftar server: tambah, ubah, hapus, uji koneksi, hubungkan, putuskan.
 * Saat aplikasi dibuka tidak ada sambungan otomatis — pengguna memilih server yang aktif di sini.
 */
@Composable
fun ServersScreen(vm: AppViewModel, onBack: (() -> Unit)? = null, onConnected: () -> Unit) {
    val servers by vm.servers.collectAsState()
    val activeClient by vm.client.collectAsState()
    val lastId by vm.lastServerId.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val tokens = (ctx.applicationContext as CodingServerApp).tokens
    val status = remember { mutableStateMapOf<String, Probe>() }
    var editing by remember { mutableStateOf<ServerProfile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ServerProfile?>(null) }
    var menuFor by remember { mutableStateOf<ServerProfile?>(null) }
    var connecting by remember { mutableStateOf<String?>(null) }
    // Batasi uji koneksi paralel agar banyak server tidak membebani HP/jaringan sekaligus.
    val probeLimit = remember { Semaphore(3) }

    fun test(p: ServerProfile) {
        status[p.id] = Probe(Tone.NEUTRAL, "Memeriksa…")
        scope.launch {
            probeLimit.withPermit {
                // Pembuatan klien ikut di dalam apiCall: alamat rusak jadi pesan, bukan crash.
                apiCall { ApiClient(p, tokens) {}.health() }
                    .onSuccess {
                        status[p.id] = Probe(Tone.OK, "Aktif", "${it.name} versi ${it.version}" + if (it.sandbox) "" else ", sandbox mati")
                    }
                    .onFailure { status[p.id] = Probe(Tone.ERROR, "Tidak aktif", it.message.orEmpty()) }
            }
        }
    }

    // Uji server baru/yang belum dicek; ikut berjalan ulang bila alamat diubah.
    LaunchedEffect(servers) { servers.forEach { if (status[it.id] == null) test(it) } }

    fun connect(s: ServerProfile) {
        val isActive = activeClient?.server?.id == s.id
        connecting = s.id
        scope.launch {
            val ok = isActive || vm.activate(s, restoreProject = true)
            connecting = null
            if (ok) onConnected()
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppTopBar("Pilih server", subtitle = if (servers.isEmpty()) null else "Ketuk Hubungkan pada server yang aktif", onBack = onBack,
            actions = if (servers.isEmpty()) emptyList()
                      else listOf(KitAction("Periksa semua server", Icons.Default.Refresh, pinned = true) { servers.forEach { test(it) } }))
        if (servers.isEmpty()) {
            EmptyState(Icons.Default.Dns, "Tambahkan alamat server CODING_SERVER di jaringanmu.",
                       actionLabel = "Tambah server", onAction = { adding = true })
        } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(Kit.gutter), verticalArrangement = Arrangement.spacedBy(Kit.m)) {
            items(servers.sortedByDescending { it.id == lastId }, key = { it.id }) { s ->
                ServerCard(s, status[s.id], isActive = activeClient?.server?.id == s.id, isLast = s.id == lastId,
                           busy = connecting == s.id, enabled = connecting == null, onConnect = { connect(s) }, onMenu = { menuFor = s })
            }
            item { SecondaryButton("Tambah server", { adding = true }, Modifier.fillMaxWidth(), icon = Icons.Default.Add) }
        }
    }

    menuFor?.let { s ->
        ActionSheet(s.name, listOfNotNull(
            KitAction("Periksa sambungan", Icons.Default.Refresh) { test(s) },
            KitAction("Ubah nama atau alamat", Icons.Default.Edit) { editing = s },
            if (activeClient?.server?.id == s.id) KitAction("Putuskan", Icons.Default.LinkOff) { vm.disconnect() } else null,
            KitAction("Hapus dari HP ini", Icons.Default.Delete, danger = true) { deleting = s },
        ), { menuFor = null }, supporting = s.baseUrl)
    }
    if (adding || editing != null) ServerSheet(editing, onDismiss = { adding = false; editing = null }) { p ->
        scope.launch { vm.serverStore.upsert(p); test(p) }
    }
    deleting?.let { s ->
        ConfirmSheet("Hapus \"${s.name}\"?", "Hanya dihapus dari HP ini. Data di server tidak terhapus.", "Hapus server",
            onConfirm = {
                scope.launch {
                    tokens.clear(s.id)
                    if (activeClient?.server?.id == s.id) vm.disconnect()
                    vm.serverStore.delete(s.id)
                    status.remove(s.id)
                }
            }, onDismiss = { deleting = null })
    }
}

@Composable
private fun ServerCard(s: ServerProfile, probe: Probe?, isActive: Boolean, isLast: Boolean, busy: Boolean, enabled: Boolean,
                       onConnect: () -> Unit, onMenu: () -> Unit) {
    val urlError = validateBaseUrl(s.baseUrl)
    val p = probe ?: Probe(Tone.NEUTRAL, "Memeriksa…")
    SectionCard(padded = false) {
        ListRow(s.name, supporting = if (urlError == null) normalizeBaseUrl(s.baseUrl) else s.baseUrl, titleLines = 1,
                leading = { IconTile(Icons.Default.Dns, if (urlError != null) Tone.ERROR else p.tone, 44.dp) },
                trailing = { IconButton(onMenu) { Icon(Icons.Default.MoreVert, "Aksi untuk ${s.name}") } })
        Column(Modifier.padding(start = Kit.inset, end = Kit.inset, bottom = Kit.s), verticalArrangement = Arrangement.spacedBy(Kit.m)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Kit.s)) {
                if (urlError == null) StatusPill(if (isActive) "Sedang dipakai" else p.label, p.tone)
                Text(when {
                    urlError != null -> "Alamat tidak valid: $urlError"
                    p.detail.isNotBlank() -> p.detail
                    isLast -> "Terakhir dipakai"
                    else -> ""
                }, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                   color = if (urlError != null) dangerText() else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val label = if (isActive) "Buka" else "Hubungkan"
            // Hanya server yang bisa dihubungi yang tombolnya menonjol; yang lain tetap boleh dicoba.
            if (p.tone == Tone.OK && urlError == null) PrimaryButton(label, onConnect, Modifier.fillMaxWidth(), enabled = enabled || busy, busy = busy)
            else SecondaryButton(label, onConnect, Modifier.fillMaxWidth(), enabled = urlError == null && (enabled || busy), busy = busy)
        }
    }
}

@Composable
private fun ServerSheet(initial: ServerProfile?, onDismiss: () -> Unit, onSave: (ServerProfile) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "Raspberry Pi") }
    var url by remember { mutableStateOf(initial?.baseUrl ?: "") }
    val urlError = if (url.isBlank()) null else validateBaseUrl(url)
    KitSheet(onDismiss, if (initial == null) "Tambah server" else "Ubah server") { close ->
        Column(Modifier.padding(horizontal = Kit.xl), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            OutlinedTextField(url, { url = it }, label = { Text("Alamat") }, placeholder = { Text("192.168.1.10:8800") },
                singleLine = true, isError = urlError != null, shape = Kit.controlShape,
                supportingText = { Text(urlError ?: "IP atau nama host. Port 8800 boleh tidak ditulis; pakai https:// bila server memakai TLS.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(name, { name = it }, label = { Text("Nama") }, singleLine = true, shape = Kit.controlShape,
                modifier = Modifier.fillMaxWidth())
            ButtonRow(Modifier.padding(vertical = Kit.s)) {
                SecondaryButton("Batal", { close {} }, Modifier.weight(1f))
                PrimaryButton("Simpan", {
                    val p = (initial ?: ServerProfile(name = name, baseUrl = url)).copy(name = name.trim(), baseUrl = url.trim())
                    close { onSave(p) }
                }, Modifier.weight(1f), enabled = name.isNotBlank() && url.isNotBlank() && urlError == null)
            }
        }
    }
}
