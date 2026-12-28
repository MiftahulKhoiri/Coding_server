package id.codingserver.android.ui.monitor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.CompatCheck
import id.codingserver.android.data.api.CompatReport
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.common.kit.ErrorState
import id.codingserver.android.ui.common.kit.KitTextButton
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.common.kit.toneColors

/**
 * Kompatibilitas mesin server: OS, arsitektur, Python, RAM, disk, sandbox, debugger, dll. Pemeriksaan yang
 * bermasalah ditampilkan lebih dulu, lengkap dengan fitur yang terdampak dan perintah perbaikan (bisa disalin).
 * Laporan yang sama dengan `python3 -m backend.core.compat` di server / akhir install.sh.
 */
@Composable
fun CompatCard(client: ApiClient?) {
    var data by remember { mutableStateOf<CompatReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var showAll by remember { mutableStateOf(false) }

    LaunchedEffect(client, reload) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.compat(refresh = reload > 0) }
            .onSuccess { data = it; error = null }
            .onFailure { error = it.message }
    }

    val verdict = data?.summary?.let { s ->
        when (s.verdict) {
            "ready" -> "Semua fitur bisa dipakai" to Tone.OK
            "limited" -> "${s.warn} fitur terbatas" to Tone.WARN
            "blocked" -> "${s.fail} fitur terblokir" to Tone.ERROR
            else -> null
        }
    }
    SectionCard("Kompatibilitas mesin", action = { KitTextButton("Periksa ulang", { reload++ }) }) {
        verdict?.let { (text, tone) -> StatusPill(text, tone) }
        error?.let { ErrorState(it) { reload++ } }
        val checks = data?.checks.orEmpty().sortedBy { when (it.status) { "fail" -> 0; "warn" -> 1; else -> 2 } }
        val problems = checks.filter { it.status != "ok" }
        (if (showAll) checks else problems).forEach { CompatRow(it) }
        if (checks.isNotEmpty() && checks.size != problems.size)
            KitTextButton(if (showAll) "Sembunyikan yang lolos" else "Tampilkan ${checks.size - problems.size} yang lolos", { showAll = !showAll })
    }
}

@Composable
private fun CompatRow(c: CompatCheck) {
    val (icon, tint) = when (c.status) {
        "fail" -> Icons.Filled.Error to toneColors(Tone.ERROR).fg
        "warn" -> Icons.Filled.Warning to toneColors(Tone.WARN).fg
        else -> Icons.Filled.CheckCircle to toneColors(Tone.OK).fg
    }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = c.status, tint = tint, modifier = Modifier.size(18.dp).padding(top = 2.dp))
        Column(Modifier.weight(1f)) {
            Text(c.label, style = MaterialTheme.typography.bodyMedium)
            Text(c.detail, style = MaterialTheme.typography.bodySmall)
            if (c.status != "ok" && c.affects.isNotBlank()) {
                Text("Berpengaruh pada: ${c.affects}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (c.status != "ok" && c.fix.isNotBlank()) {
                SelectionContainer {
                    Text("Perbaikan: ${c.fix}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
