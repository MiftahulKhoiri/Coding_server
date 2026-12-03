package id.codingserver.android.ui.monitor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import id.codingserver.android.ui.theme.ErrRed
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber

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

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Kompatibilitas mesin", style = MaterialTheme.typography.titleSmall)
                    data?.summary?.let { s ->
                        val (text, color) = when (s.verdict) {
                            "ready" -> "Siap — semua fitur bisa dipakai" to OkGreen
                            "limited" -> "Bisa dipakai — ${s.warn} fitur terbatas" to WarnAmber
                            "blocked" -> "${s.fail} masalah memblokir fitur" to ErrRed
                            else -> "-" to MaterialTheme.colorScheme.onSurface
                        }
                        Text(text, color = color, style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton(onClick = { reload++ }) { Text("Periksa ulang") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            val checks = data?.checks.orEmpty().sortedBy { when (it.status) { "fail" -> 0; "warn" -> 1; else -> 2 } }
            val problems = checks.filter { it.status != "ok" }
            (if (showAll) checks else problems).forEach { CompatRow(it) }
            if (checks.isNotEmpty() && checks.size != problems.size) {
                TextButton(onClick = { showAll = !showAll }) {
                    Text(if (showAll) "Sembunyikan yang OK" else "Tampilkan semua (${checks.size - problems.size} OK)")
                }
            }
        }
    }
}

@Composable
private fun CompatRow(c: CompatCheck) {
    val (icon, tint) = when (c.status) {
        "fail" -> Icons.Filled.Error to ErrRed
        "warn" -> Icons.Filled.Warning to WarnAmber
        else -> Icons.Filled.CheckCircle to OkGreen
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
