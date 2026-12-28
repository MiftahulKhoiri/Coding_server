package id.codingserver.android.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import id.codingserver.android.data.api.Dashboard
import id.codingserver.android.data.api.Project
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.UserAvatar
import id.codingserver.android.ui.common.formatBytes
import id.codingserver.android.ui.common.formatDuration
import id.codingserver.android.ui.common.formatTime
import id.codingserver.android.ui.common.kit.DetailLine
import id.codingserver.android.ui.common.kit.EmptyState
import id.codingserver.android.ui.common.kit.ErrorState
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.KitTextButton
import id.codingserver.android.ui.common.kit.LangTile
import id.codingserver.android.ui.common.kit.ListRow
import id.codingserver.android.ui.common.kit.LoadingState
import id.codingserver.android.ui.common.kit.Meter
import id.codingserver.android.ui.common.kit.PollEffect
import id.codingserver.android.ui.common.kit.ProjectList
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.home.serverState
import id.codingserver.android.ui.settings.SettingsPage

/** Ringkasan server: mesin, beban, yang sedang berjalan, dan proyek terakhir. Rincian teknis ada di Monitor. */
@Composable
fun DashboardScreen(vm: AppViewModel, onOpen: (String) -> Unit = {}, onOpenProject: (Project) -> Unit) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    val online by vm.online.collectAsState()
    var data by remember { mutableStateOf<Dashboard?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    PollEffect(client, reload, everyMs = 5_000) {
        client?.let { c -> apiCall { c.api.dashboard() }.onSuccess { data = it; error = null }.onFailure { error = it.message } }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Kit.gutter, vertical = Kit.s),
           verticalArrangement = Arrangement.spacedBy(Kit.m)) {
        error?.let { ErrorState(it) { reload++ } }
        val d = data
        val (state, tone) = serverState(online)
        SectionCard(client?.server?.name ?: "Server", supporting = client?.baseUrl, action = { StatusPill(state, tone) }) {
            if (d != null) {
                DetailLine("Mesin", listOfNotNull(d.info.board ?: d.info.hostname, d.info.architecture).joinToString(", "))
                d.info.os?.let { DetailLine("Sistem", it) }
                DetailLine("Alamat IP", d.resources.network.interfaces.flatMap { it.ipv4 }.joinToString().ifBlank { "-" })
                DetailLine("Menyala", formatDuration(d.info.uptime_seconds))
            }
        }
        if (d == null) { if (error == null) LoadingState(); return@Column }

        val r = d.resources
        SectionCard("Beban", action = { KitTextButton("Lihat rincian", { onOpen("monitor") }) }) {
            Meter("CPU", r.cpu.percent, "${r.cpu.percent}%, beban ${r.cpu.load_avg.joinToString(" ")}")
            Meter("RAM", r.memory.percent, "${formatBytes(r.memory.used)} dari ${formatBytes(r.memory.total)}")
            Meter("Disk", r.disk.percent, "${formatBytes(r.disk.used)} dari ${formatBytes(r.disk.total)}")
            r.temperature_c?.let { DetailLine("Suhu CPU", "$it °C") }
        }
        SectionCard("Sedang berjalan") {
            DetailLine("Program", "${d.jobs.running} dari ${d.jobs.max_concurrent}" + if (d.jobs.waiting > 0) ", ${d.jobs.waiting} antre" else "")
            DetailLine("Terminal", "${d.terminal_sessions} sesi")
            d.active_executions.forEach { j -> DetailLine(j.file, "${j.language}, ${j.status.lowercase()}") }
        }
        SectionCard("Proyek terakhir", padded = false, action = { KitTextButton("Semua (${d.projects_count})", { onOpen("projects") }) }) {
            if (d.recent_projects.isEmpty()) EmptyState(Icons.Default.Folder, "Belum ada proyek.", actionLabel = "Buat proyek",
                                                        onAction = { onOpen("projects") })
            d.recent_projects.forEach { p ->
                ListRow(p.name, supporting = ProjectList.describe(p), titleLines = 1, chevron = true,
                        leading = { LangTile(p.language, Icons.Default.Folder) }, onClick = { onOpenProject(p) })
            }
        }
        SectionCard(padded = false) {
            ListRow(user?.shownName ?: "Akun", titleLines = 1, chevron = true, leading = { UserAvatar(client, user, Kit.tile) },
                supporting = listOfNotNull("@${user?.username ?: "-"}", user?.role, user?.last_login_at?.let { "masuk ${formatTime(it)}" }).joinToString(", "),
                onClick = { vm.selectSettingsPage(SettingsPage.ACCOUNT.key); onOpen("settings") })
        }
    }
}
