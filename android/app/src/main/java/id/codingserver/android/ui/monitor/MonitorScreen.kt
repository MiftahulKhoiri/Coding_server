package id.codingserver.android.ui.monitor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.Processes
import id.codingserver.android.data.api.Resources
import id.codingserver.android.data.api.SystemInfo
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.formatBytes
import id.codingserver.android.ui.common.formatDuration
import id.codingserver.android.ui.common.kit.DetailLine
import id.codingserver.android.ui.common.kit.ErrorState
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.LoadingState
import id.codingserver.android.ui.common.kit.Meter
import id.codingserver.android.ui.common.kit.PollEffect
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.settings.BackupCard

/** Monitor server: beban langsung, mesin, jaringan, kompatibilitas, bahasa terpasang, proses teratas. */
@Composable
fun MonitorScreen(vm: AppViewModel) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    var info by remember { mutableStateOf<SystemInfo?>(null) }
    var res by remember { mutableStateOf<Resources?>(null) }
    var procs by remember { mutableStateOf<Processes?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val isAdmin = user?.permissions?.contains("system") == true

    LaunchedEffect(client, reload) { client?.let { c -> apiCall { c.api.info() }.onSuccess { info = it } } }
    PollEffect(client, isAdmin, reload, everyMs = 3_000) {
        val c = client ?: return@PollEffect
        apiCall { c.api.resources() }.onSuccess { res = it; error = null }.onFailure { error = it.message }
        if (isAdmin) apiCall { c.api.processes() }.onSuccess { procs = it }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Kit.gutter, vertical = Kit.s),
           verticalArrangement = Arrangement.spacedBy(Kit.m)) {
        error?.let { ErrorState(it) { reload++ } }
        val r = res
        if (r == null && error == null) LoadingState(rows = 3)
        if (r != null) SectionCard("Beban sekarang", status = r.temperature_c?.let { "$it °C" to temperatureTone(it) }) {
            Meter("CPU", r.cpu.percent, "${r.cpu.percent}%" + (r.cpu.freq_mhz?.let { ", ${it.toInt()} MHz" } ?: ""))
            if (r.cpu.per_cpu.size > 1) Text("Tiap inti: " + r.cpu.per_cpu.joinToString(" ") { "${it.toInt()}%" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Meter("RAM", r.memory.percent, "${formatBytes(r.memory.used)} dari ${formatBytes(r.memory.total)}")
            Meter("Disk", r.disk.percent, "${formatBytes(r.disk.free)} kosong")
            r.jobs?.let { j -> DetailLine("Program", "${j.running} dari ${j.max_concurrent} berjalan, ${j.waiting} antre") }
        }
        info?.let { i ->
            SectionCard(i.board ?: i.hostname) {
                DetailLine("Sistem", listOfNotNull(i.os, i.architecture, "${i.cpu_count} inti").joinToString(", "))
                DetailLine("Kernel", i.kernel)
                DetailLine("Server", "versi ${i.server_version}, Python ${i.python}")
                DetailLine("Berjalan", formatDuration(i.server_uptime_seconds) + (r?.let { ", mesin ${formatDuration(it.uptime_seconds)}" } ?: ""))
                i.resource_profile?.let { p ->
                    DetailLine("Batas", "${p.max_concurrent_jobs} program, ${p.memory_limit_mb} MB per program, ${p.max_terminal_sessions} terminal")
                }
                val (up, down) = r?.network?.interfaces.orEmpty().partition { it.up }
                up.forEach { n -> DetailLine(n.`interface`, n.ipv4.joinToString().ifBlank { "aktif, tanpa alamat" }) }
                if (down.isNotEmpty()) DetailLine("Jaringan mati", down.joinToString { it.`interface` })
            }
        }
        // Fitur yang jalan / terbatas / diblokir di server ini + cara memperbaiki.
        CompatCard(client)
        // Bahasa pemrograman: tanda terpasang + pilih & instal (admin).
        RuntimesCard(client, isAdmin)
        procs?.let { p ->
            SectionCard("Proses pemakai RAM terbesar", supporting = "${p.terminals} terminal aktif") {
                p.processes.forEach { pr ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pr.name ?: "-", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                             modifier = Modifier.weight(1f))
                        Text("${pr.rss_mb} MB", style = MaterialTheme.typography.bodyMedium)
                        Text("${pr.pid}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                             textAlign = TextAlign.End, modifier = Modifier.width(72.dp))
                    }
                }
            }
        }
        // Cadangan server (khusus admin utama); juga ada di Pengaturan.
        BackupCard(vm)
    }
}

/** Raspberry Pi mulai menurunkan kecepatan di 80 °C. */
private fun temperatureTone(c: Double): Tone = when { c >= 80 -> Tone.ERROR; c >= 70 -> Tone.WARN; else -> Tone.OK }
