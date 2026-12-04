package id.codingserver.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.SandboxSettings
import id.codingserver.android.data.api.SandboxSettingsIn
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.ConfirmDialog
import id.codingserver.android.ui.common.TitleWithInfo
import id.codingserver.android.ui.theme.ErrRed
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

private val NUMBERS = listOf(
    "run_timeout" to "Batas waktu program (detik)",
    "build_timeout" to "Batas waktu build (detik)",
    "install_timeout" to "Batas waktu instal dependensi (detik)",
    "memory_limit_mb" to "Batas RAM per program (MB)",
)
private val SWITCHES = listOf(
    Triple("sandbox_network", "Internet untuk program",
           "Program yang dijalankan bisa mengakses internet & jaringan rumah. Matikan lagi setelah selesai menguji."),
    Triple("install_network", "Internet untuk instal dependensi", "Hanya langkah ⬇ Instal dependensi (pip/npm/go/composer)."),
    Triple("terminal_network", "Internet untuk terminal", "Perintah di Terminal bisa mengakses internet & jaringan rumah."),
)

private fun JsonElement?.asInt(): Int? = runCatching { this?.jsonPrimitive?.intOrNull }.getOrNull()
private fun JsonElement?.asBool(): Boolean? = runCatching { this?.jsonPrimitive?.booleanOrNull }.getOrNull()

/** Pengaturan sandbox & eksekusi — hanya tampil untuk admin utama (hak "system"); server juga menolak akun lain. */
@Composable
fun SandboxSettingsCard(vm: AppViewModel) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    if (user?.permissions?.contains("system") != true) return
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<SandboxSettings?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val nums = remember { mutableStateMapOf<String, String>() }
    val bools = remember { mutableStateMapOf<String, Boolean>() }
    var confirmReset by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun load(d: SandboxSettings) {
        data = d
        error = null
        NUMBERS.forEach { (k, _) -> nums[k] = d.settings[k]?.value.asInt()?.toString() ?: "" }
        SWITCHES.forEach { (k, _, _) -> bools[k] = d.settings[k]?.value.asBool() ?: false }
    }

    LaunchedEffect(client) {
        val c = client ?: return@LaunchedEffect
        apiCall { c.api.sandboxSettings() }.onSuccess { load(it) }.onFailure { error = it.message }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TitleWithInfo("Sandbox & eksekusi", "Khusus admin utama. Berlaku langsung tanpa restart server dan tetap " +
                "dipakai setelah server dinyalakan ulang. Setiap perubahan dicatat di audit log.\n\n" +
                "Mematikan sandbox (CS_SANDBOX=none) sengaja tidak bisa dari aplikasi: hanya lewat file " +
                "deployment/configuration/coding_server.env di server.")
            error?.let { Text(it, color = ErrRed, style = MaterialTheme.typography.bodySmall) }
            val d = data ?: run {
                if (error == null) Text("Memuat…", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            val st = d.status
            Text(if (st.sandbox_enabled) "Sandbox: AKTIF (bubblewrap)" else "Sandbox: TIDAK AKTIF",
                 color = if (st.sandbox_enabled) OkGreen else ErrRed, style = MaterialTheme.typography.bodyMedium)
            Text("Mode ${st.sandbox_mode} · bubblewrap ${if (st.bwrap_available) "terpasang" else "tidak ada"} · " +
                 "port pratinjau ${st.preview_port ?: "mati"} · RAM server ${st.total_memory_mb} MB",
                 style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()

            NUMBERS.forEach { (k, label) ->
                val s = d.settings[k] ?: return@forEach
                val v = nums[k] ?: ""
                val n = v.toIntOrNull()
                val bad = n == null || (s.min != null && n < s.min) || (s.max != null && n > s.max)
                OutlinedTextField(
                    v, { nums[k] = it.filter(Char::isDigit).take(6) }, label = { Text(label) }, singleLine = true,
                    isError = bad, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = {
                        Text("${s.min ?: "-"}–${s.max ?: "-"} · bawaan ${s.default.asInt() ?: "-"}" +
                             if (s.changed) " · diubah" else "")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SWITCHES.forEach { (k, label, info) ->
                val s = d.settings[k] ?: return@forEach
                val on = bools[k] ?: false
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        Text(info + " (bawaan ${if (s.default.asBool() == true) "nyala" else "mati"})",
                             style = MaterialTheme.typography.bodySmall,
                             color = if (on && k != "install_network") WarnAmber else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(on, { bools[k] = it })
                }
            }

            val invalid = NUMBERS.any { (k, _) ->
                val s = d.settings[k]
                val n = nums[k]?.toIntOrNull()
                s != null && (n == null || (s.min != null && n < s.min) || (s.max != null && n > s.max))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !invalid && !saving, onClick = {
                    val c = client ?: return@Button
                    saving = true
                    val body = SandboxSettingsIn(
                        run_timeout = nums["run_timeout"]?.toIntOrNull(), build_timeout = nums["build_timeout"]?.toIntOrNull(),
                        install_timeout = nums["install_timeout"]?.toIntOrNull(),
                        memory_limit_mb = nums["memory_limit_mb"]?.toIntOrNull(),
                        sandbox_network = bools["sandbox_network"], install_network = bools["install_network"],
                        terminal_network = bools["terminal_network"],
                    )
                    scope.launch {
                        apiCall { c.api.saveSandboxSettings(body) }
                            .onSuccess { load(it); vm.toast("Pengaturan sandbox disimpan & langsung berlaku") }
                            .onFailure { vm.toast(it.message ?: "Gagal menyimpan") }
                        saving = false
                    }
                }) { Text("Simpan") }
                OutlinedButton(enabled = !saving, onClick = { confirmReset = true }) { Text("Kembalikan bawaan") }
            }
        }
    }
    if (confirmReset) ConfirmDialog(
        "Kembalikan bawaan?", "Semua pengaturan di kartu ini kembali ke nilai di file konfigurasi server.",
        confirmText = "Kembalikan",
        onConfirm = {
            val c = client ?: return@ConfirmDialog
            scope.launch {
                apiCall { c.api.resetSandboxSettings() }
                    .onSuccess { load(it); vm.toast("Pengaturan sandbox dikembalikan ke bawaan") }
                    .onFailure { vm.toast(it.message ?: "") }
            }
        },
        onDismiss = { confirmReset = false },
    )
}
