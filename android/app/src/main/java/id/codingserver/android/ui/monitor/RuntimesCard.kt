package id.codingserver.android.ui.monitor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.RuntimeInfo
import id.codingserver.android.data.api.RuntimeInstall
import id.codingserver.android.data.api.RuntimeJob
import id.codingserver.android.data.api.Runtimes
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.theme.OkGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Bahasa pemrograman di server: tanda centang hijau = sudah terpasang. Admin bisa mencentang bahasa
 * yang belum ada lalu menekan Instal; pemasangan berjalan di server (latar belakang) dan log-nya tampil
 * di sini. Runtime yang dipasang dari sini (Node.js, Go, JDK, .NET, PHP) bisa dihapus lagi.
 */
@Composable
fun RuntimesCard(client: ApiClient?, isAdmin: Boolean) {
    var data by remember { mutableStateOf<Runtimes?>(null) }
    var job by remember { mutableStateOf<RuntimeJob?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmRemove by remember { mutableStateOf<RuntimeInfo?>(null) }
    val chosen = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(client, reload) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.runtimes() }
            .onSuccess { data = it; job = it.job; error = null; chosen.retainAll { id -> it.runtimes.any { r -> r.engine_id == id && !r.installed } } }
            .onFailure { error = it.message }
    }
    // Selama job berjalan: perbarui log tiap 2 detik, lalu muat ulang daftar saat selesai.
    LaunchedEffect(client, job?.id, job?.running) {
        val c = client ?: return@LaunchedEffect
        if (job?.running != true) return@LaunchedEffect
        while (true) {
            delay(2000)
            val j = apiCall { c.api.runtimeJob() }.getOrNull()?.job ?: break
            job = j
            if (!j.running) { reload++; break }
        }
    }

    val running = job?.running == true
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Bahasa pemrograman", style = MaterialTheme.typography.titleSmall)
                    data?.let { d ->
                        Text("${d.runtimes.count { it.installed }} dari ${d.runtimes.size} terpasang · ${d.arch} · RAM ${d.memory_mb} MB",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton(onClick = { reload++ }, enabled = !running) { Text("Periksa ulang") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            data?.runtimes?.forEach { r ->
                RuntimeRow(
                    r = r, isAdmin = isAdmin, enabled = !running, checked = r.engine_id in chosen,
                    onCheck = { on -> if (on) chosen.add(r.engine_id) else chosen.remove(r.engine_id) },
                    onRemove = { confirmRemove = r },
                    onTools = {
                        client?.let { c ->
                            scope.launch {
                                apiCall { c.api.installEditorTools(r.engine_id) }
                                    .onSuccess { job = it; error = null }.onFailure { error = it.message }
                            }
                        }
                    },
                )
            }

            if (isAdmin && data?.runtimes?.any { !it.installed && it.installable } == true) {
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (chosen.isEmpty()) "Centang bahasa yang mau dipasang" else "Dipilih: ${chosen.size}",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Button(enabled = chosen.isNotEmpty() && !running && client != null, onClick = {
                        val c = client ?: return@Button
                        val ids = chosen.toList()
                        scope.launch {
                            apiCall { c.api.installRuntimes(RuntimeInstall(ids)) }
                                .onSuccess { job = it; chosen.clear(); error = null }
                                .onFailure { error = it.message }
                        }
                    }) { Text("Instal") }
                }
            }

            job?.let { JobPanel(it) }
        }
    }

    confirmRemove?.let { r ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Hapus ${r.language}?") },
            text = { Text("Runtime yang dipasang dari aplikasi akan dihapus dari server. Proyek ${r.language} tidak bisa " +
                "dijalankan sampai dipasang lagi. File proyek tidak ikut terhapus.") },
            confirmButton = {
                TextButton(onClick = {
                    val c = client
                    confirmRemove = null
                    if (c != null) scope.launch {
                        apiCall { c.api.removeRuntime(r.engine_id) }.onSuccess { job = it }.onFailure { error = it.message }
                    }
                }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Batal") } },
        )
    }
}

@Composable
private fun RuntimeRow(
    r: RuntimeInfo, isAdmin: Boolean, enabled: Boolean, checked: Boolean,
    onCheck: (Boolean) -> Unit, onRemove: () -> Unit, onTools: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        when {
            r.installed -> Icon(Icons.Filled.CheckCircle, contentDescription = "Terpasang", tint = OkGreen,
                modifier = Modifier.size(22.dp))
            isAdmin && r.installable -> Checkbox(checked = checked, enabled = enabled, onCheckedChange = onCheck)
            r.installable -> Icon(Icons.Outlined.Circle, contentDescription = "Belum terpasang",
                tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(22.dp))
            else -> Icon(Icons.Outlined.Lock, contentDescription = "Tidak bisa dipasang dari aplikasi",
                tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(r.language, style = MaterialTheme.typography.bodyMedium)
            val sub = when {
                r.installed -> r.version ?: "Terpasang"
                r.installable -> buildString {
                    append("Belum terpasang")
                    r.download_mb?.let { append(" · unduh ±$it MB") }
                    r.disk_mb?.let { append(" · disk ±$it MB") }
                }
                r.apt_packages.isNotEmpty() -> "Belum terpasang · di server: sudo apt install ${r.apt_packages.joinToString(" ")}"
                else -> "Belum tersedia untuk arsitektur server ini"
            }
            Text(sub, style = MaterialTheme.typography.bodySmall,
                color = if (r.installed) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant)
            if (!r.installed && r.warning != null) {
                Text(r.warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            val t = r.editor_tools
            if (r.installed && t != null) {
                val mark = { ok: Boolean -> if (ok) "✓" else "✗" }
                Text("Editor: ${t.lsp} ${mark(t.lsp_ok)} · ${t.format} ${mark(t.format_ok)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (t.lsp_ok && t.format_ok) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.error)
            }
        }
        val tools = r.editor_tools
        if (isAdmin && r.installed && tools != null && !(tools.lsp_ok && tools.format_ok)) {
            TextButton(enabled = enabled, onClick = onTools) { Text("Pasang alat") }
        }
        if (isAdmin && r.installed && r.managed) {
            TextButton(enabled = enabled, onClick = onRemove) { Text("Hapus") }
        }
    }
}

@Composable
private fun JobPanel(j: RuntimeJob) {
    HorizontalDivider()
    val what = if (j.action == "remove") "Menghapus" else "Memasang"
    when {
        j.running -> {
            Text("$what ${j.current ?: j.engine_ids.joinToString()}…", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        else -> {
            val failed = j.results.filterValues { !it.ok }
            Text(if (failed.isEmpty()) "Selesai: ${j.engine_ids.joinToString()}" else "Selesai dengan kegagalan",
                color = if (failed.isEmpty()) OkGreen else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium)
            failed.forEach { (id, res) ->
                Text("$id: ${res.error ?: "gagal"}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val tail = j.log.takeLast(if (j.running) 8 else 4)
    if (tail.isNotEmpty()) {
        Text(tail.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
