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
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.AIStatus
import id.codingserver.android.data.api.Resources
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.RunningProcess
import id.codingserver.android.ui.common.formatBytes
import id.codingserver.android.ui.common.kit.ConfirmSheet
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.ListRow
import id.codingserver.android.ui.common.kit.Meter
import id.codingserver.android.ui.common.kit.PollEffect
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.dangerText
import kotlinx.coroutines.launch

/**
 * Panel cepat (seperti Quick Settings Android). Semua angka/status dari API yang sama dengan layar aslinya:
 * status server = health loop AppViewModel, model AI = /ai/status (sekali saat panel dibuka), CPU/RAM =
 * /system/resources (diperbarui tiap 3 dtk HANYA selama panel terbuka), proses =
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

    LaunchedEffect(client, refresh) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.aiStatus() }.onSuccess { ai = it }
        aiTried = true
    }
    PollEffect(client, everyMs = 3_000) { client?.let { c -> res = apiCall { c.api.resources() }.getOrNull() } }
    PollEffect(client, refresh, everyMs = 5_000) { procs = vm.runningProcesses() }

    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    Surface(
        shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp), color = cs.surfaceContainerLow, shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Kit.gutter).padding(bottom = Kit.m),
               verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            // Judul (geser ke atas untuk menutup)
            Row(
                Modifier.fillMaxWidth().padding(top = Kit.xs).pointerInput(Unit) {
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
                     modifier = Modifier.weight(1f).padding(start = Kit.xs))
                IconButton(onClick = { refresh++ }) { Icon(Icons.Default.Refresh, "Muat ulang") }
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Tutup panel") }
            }

            // ---- ubin 2 kolom ----
            val tiles = buildList {
                add(QsTile("Server", "${client?.server?.name ?: "-"} ${serverState(online).first.lowercase()}",
                    Icons.Default.Dns, online == true) { onOpen("monitor") })
                val aiSub = ai?.let { st ->
                    when (st.status) {
                        "ready" -> st.model ?: "Siap"
                        "loading" -> "Memuat ${st.target ?: ""}".trim()
                        "error" -> "Gagal dimuat"
                        else -> "Belum ada model"
                    }
                } ?: if (aiTried) "Buka" else "…"
                add(QsTile("Model AI", aiSub, Icons.Default.Psychology, ai?.status == "ready") { onOpen("ai_models") })
                if (HomeMenu.isAllowed("agent", perms)) {
                    val n = procs?.count { it.kind == RunningProcess.Kind.AGENT }
                    add(QsTile("AI Agent", when { n == null -> "…"; n > 0 -> "$n berjalan"; else -> "Tidak ada tugas" },
                        Icons.Default.AutoFixHigh, (n ?: 0) > 0) { onOpen("agent") })
                }
                if (HomeMenu.isAllowed("terminal", perms)) add(QsTile("Terminal", "Buka", Icons.Default.Terminal, false) { onOpen("terminal") })
                val file = tabs.firstOrNull { it.id == activeId }?.name
                add(QsTile("Editor", file ?: "Belum ada file", Icons.Default.Code, false) { onOpen("editor") })
                add(QsTile("Ganti server", "Daftar server", Icons.Default.SwapHoriz, false) { onOpen("servers") })
            }
            tiles.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Kit.s)) {
                    row.forEach { t -> QsTileView(t, Modifier.weight(1f)) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            res?.let { r ->
                SectionCard("Beban server") {
                    Meter("CPU", r.cpu.percent, "${r.cpu.percent}%")
                    Meter("RAM", r.memory.percent, "${formatBytes(r.memory.used)} dari ${formatBytes(r.memory.total)}")
                }
            }

            val list = procs
            SectionCard("Proses berjalan", padded = false,
                        supporting = when { list == null -> "Memuat…"; list.isEmpty() -> "Tidak ada"; else -> null }) {
                list.orEmpty().forEach { p ->
                    ListRow(processTitle(p), supporting = p.detail, titleLines = 1, supportingLines = 1, leading = { ProcessTile(p) },
                            trailing = { IconButton({ confirmStop = p }) { Icon(Icons.Default.StopCircle, "Hentikan", tint = dangerText()) } },
                            onClick = { openProcess(vm, p, onOpen) })
                }
                if (list.isNullOrEmpty()) Spacer(Modifier.height(Kit.s))
            }
            // pegangan
            Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(CircleShape)
                .background(cs.onSurfaceVariant.copy(alpha = 0.4f)))
        }
    }

    confirmStop?.let { p ->
        ConfirmSheet("Hentikan proses?", processTitle(p), "Hentikan", onDismiss = { confirmStop = null }, onConfirm = {
            scope.launch {
                vm.stopProcess(p).onSuccess { vm.toast("Dihentikan: ${processTitle(p)}") }
                    .onFailure { vm.toast(it.message ?: "Gagal menghentikan") }
                refresh++
            }
        })
    }
}

private data class QsTile(val title: String, val subtitle: String, val icon: ImageVector, val active: Boolean, val onClick: () -> Unit)

/** Ubin panel cepat. Aktif (tersambung, siap, berjalan) = wadah aksen; lainnya = permukaan biasa. */
@Composable
private fun QsTileView(t: QsTile, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val fg = if (t.active) cs.onPrimaryContainer else cs.onSurface
    Row(
        modifier.heightIn(min = 64.dp).clip(Kit.cardShape).background(if (t.active) cs.primaryContainer else cs.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = t.onClick).padding(horizontal = 14.dp, vertical = Kit.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(t.icon, null, tint = if (t.active) fg else cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.padding(start = Kit.m)) {
            Text(t.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg,
                 maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.subtitle, style = MaterialTheme.typography.bodySmall, color = if (t.active) fg else cs.onSurfaceVariant,
                 maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
