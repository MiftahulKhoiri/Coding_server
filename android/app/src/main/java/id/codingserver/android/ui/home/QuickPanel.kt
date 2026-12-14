package id.codingserver.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.AIStatus
import id.codingserver.android.data.api.Resources
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.RunningProcess
import id.codingserver.android.ui.common.UsageBar
import id.codingserver.android.ui.common.formatBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Panel cepat (seperti Quick Settings Android). Semua angka/status dari API yang sama dengan layar aslinya:
 * status server = health loop AppViewModel, model AI = /ai/status (sekali saat panel dibuka), CPU/RAM =
 * /system/resources (seperti Server Monitor, diperbarui tiap 3 dtk HANYA selama panel terbuka), proses =
 * [AppViewModel.runningProcesses] (diperbarui tiap 5 dtk selama terbuka). Data yang tidak bisa dimuat disembunyikan.
 */
@Composable
fun QuickPanel(vm: AppViewModel, onOpen: (String) -> Unit, onClose: () -> Unit) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    val online by vm.online.collectAsState()
    val tabs by vm.tabs.collectAsState()
    val activeId by vm.activeTab.collectAsState()
    val perms = user?.permissions.orEmpty()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    var res by remember { mutableStateOf<Resources?>(null) }
    var ai by remember { mutableStateOf<AIStatus?>(null) }
    var aiTried by remember { mutableStateOf(false) }
    var procs by remember { mutableStateOf<List<RunningProcess>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var confirmStop by remember { mutableStateOf<RunningProcess?>(null) }

    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.aiStatus() }.onSuccess { ai = it }
        aiTried = true
    }
    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        while (true) {
            apiCall { c.api.resources() }.onSuccess { res = it }.onFailure { res = null }
            delay(3000)
        }
    }
    LaunchedEffect(client, refresh) {
        while (true) {
            procs = vm.runningProcesses()
            delay(5000)
        }
    }

    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    Surface(
        shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
        color = cs.surface, tonalElevation = 6.dp, shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Judul (geser ke atas untuk menutup)
            Row(
                Modifier.fillMaxWidth().pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(onDragStart = { total = 0f }) { change, dy ->
                        total += dy
                        if (total < -threshold) { onClose(); total = 0f }
                        change.consume()
                    }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Panel cepat", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                     modifier = Modifier.weight(1f))
                IconButton(onClick = { refresh++ }) { Icon(Icons.Default.Refresh, "Muat ulang") }
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Tutup panel") }
            }

            // ---- ubin 2 kolom ----
            val green = MenuGroup.DEVELOPMENT
            val purple = MenuGroup.AI
            val tiles = buildList {
                add(QsTile("Server", "${client?.server?.name ?: "-"} · " +
                    when (online) { true -> "online"; false -> "offline"; null -> "…" },
                    Icons.Default.Dns, if (online == true) green else null) { onOpen("monitor") })
                val aiSub = ai?.let { st ->
                    when (st.status) {
                        "ready" -> st.model ?: "Siap"
                        "loading" -> "Memuat ${st.target ?: ""}".trim()
                        "error" -> "Gagal"
                        else -> "Tidak ada model dimuat"
                    }
                } ?: if (aiTried) "Buka" else "…"
                add(QsTile("Model AI", aiSub, Icons.Default.Psychology, if (ai?.status == "ready") green else null) { onOpen("ai_models") })
                if (HomeMenu.isAllowed("agent", perms)) {
                    val n = procs?.count { it.kind == RunningProcess.Kind.AGENT }
                    add(QsTile("AI Agent", when { n == null -> "…"; n > 0 -> "Berjalan ($n)"; else -> "Diam" },
                        Icons.Default.AutoFixHigh, if ((n ?: 0) > 0) purple else null) { onOpen("agent") })
                }
                if (HomeMenu.isAllowed("terminal", perms))
                    add(QsTile("Terminal", "Buka", Icons.Default.Terminal, null) { onOpen("terminal") })
                val file = tabs.firstOrNull { it.id == activeId }?.name
                add(QsTile("Jalankan", file ?: "Tidak ada file aktif", Icons.Default.PlayArrow, null) { onOpen("editor") })
                add(QsTile("Ganti server", "Koneksi Server", Icons.Default.SwapHoriz, null) { onOpen("servers") })
            }
            tiles.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { t -> QsTileView(t, Modifier.weight(1f)) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            // ---- beban server ----
            res?.let { r ->
                Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Beban server", style = MaterialTheme.typography.titleSmall)
                        UsageBar("CPU", r.cpu.percent, "${r.cpu.percent}%")
                        UsageBar("RAM", r.memory.percent, "${formatBytes(r.memory.used)} / ${formatBytes(r.memory.total)}")
                    }
                }
            }

            // ---- proses berjalan ----
            Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Proses berjalan", style = MaterialTheme.typography.titleSmall)
                    val list = procs
                    when {
                        list == null -> Text("Memuat…", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        list.isEmpty() -> Text("Tidak ada proses berjalan", style = MaterialTheme.typography.bodySmall,
                                               color = cs.onSurfaceVariant)
                        else -> list.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (p.detail.isNotBlank()) Text(p.detail, style = MaterialTheme.typography.labelSmall,
                                                                    color = cs.onSurfaceVariant, maxLines = 1)
                                }
                                TextButton(onClick = {
                                    if (p.kind == RunningProcess.Kind.AGENT) vm.openAgentTask(p.targetId)
                                    onOpen(p.route)
                                }) { Text("Lihat") }
                                TextButton(onClick = { confirmStop = p }) { Text("Hentikan", color = cs.error) }
                            }
                        }
                    }
                }
            }
            // pegangan
            Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(CircleShape)
                .background(cs.onSurfaceVariant.copy(alpha = 0.4f)))
        }
    }

    confirmStop?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmStop = null },
            title = { Text("Hentikan proses?") },
            text = { Text(p.title) },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = null
                    scope.launch {
                        vm.stopProcess(p).onSuccess { vm.toast("Dihentikan: ${p.title}") }
                            .onFailure { vm.toast(it.message ?: "Gagal menghentikan") }
                        refresh++
                    }
                }) { Text("Hentikan") }
            },
            dismissButton = { TextButton(onClick = { confirmStop = null }) { Text("Batal") } },
        )
    }
}

private data class QsTile(val title: String, val subtitle: String, val icon: ImageVector, val activeGroup: MenuGroup?,
                          val onClick: () -> Unit)

/** Ubin panel cepat: aktif = warna penuh (warna kelompok / primary bila "Ikut tema"), nonaktif = surface2. */
@Composable
private fun QsTileView(t: QsTile, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val group = t.activeGroup
    val active = group != null
    // Ubin aktif berwarna penuh: warna ikon kelompok (atau primary bila "Ikut tema"); nonaktif = surface2.
    val bg = if (group != null) iconColors(group).fg else cs.surfaceContainerHigh
    val fg = if (active) (if (bg.luminance() > 0.4f) Color(0xFF0F1115) else Color.White) else cs.onSurface
    Row(
        modifier.height(72.dp).clip(RoundedCornerShape(24.dp)).background(bg).clickable(onClick = t.onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (active) fg.copy(alpha = 0.12f) else cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center) {
            Icon(t.icon, null, tint = if (active) fg else cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(t.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg,
                 maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.subtitle, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.8f),
                 maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
