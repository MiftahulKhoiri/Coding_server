package id.codingserver.android.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.FallbackIn
import id.codingserver.android.data.api.FallbackItem
import id.codingserver.android.data.api.FallbackState
import id.codingserver.android.data.api.FallbackTarget
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber
import kotlinx.coroutines.launch

private fun waktu(detik: Int): String = when {
    detik >= 3600 -> "${detik / 3600} j ${(detik % 3600) / 60} m"
    detik >= 60 -> "${detik / 60} m"
    else -> "$detik dtk"
}

/** Cadangan model ONLINE: saat kuota/token gratis habis, AI Chat & AI Agent pindah ke model berikutnya lalu lanjut. */
@Composable
fun OnlineFallbackSection(vm: AppViewModel, hub: AiModelHubState, isAdmin: Boolean) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<FallbackState?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }

    LaunchedEffect(hub.c) {
        apiCall { hub.c.api.aiFallback() }.onSuccess { state = it; error = null }.onFailure { error = it.message }
    }

    fun save(body: FallbackIn, msg: String) {
        if (saving) return
        saving = true
        scope.launch {
            apiCall { hub.c.api.saveAiFallback(body) }.onSuccess { state = it; vm.toast(msg) }
                .onFailure { vm.toast(it.message ?: "Gagal menyimpan") }
            saving = false
        }
    }

    fun saveChain(chain: List<FallbackItem>, msg: String) =
        save(FallbackIn(chain = chain.map { FallbackTarget(it.connection_id, it.model) }), msg)

    AiSection("🔁 Ganti model online saat kuota habis",
        summary = state?.let { if (it.enabled) "Nyala · ${it.chain.size} cadangan" else "Mati" },
        info = "Khusus model ONLINE (Groq, Gemini, OpenRouter, dll.). Bila model yang dipakai kehabisan kuota/token gratis " +
            "(HTTP 429/402, \"quota\", \"credits\"), model itu diistirahatkan dan pekerjaan yang SAMA langsung " +
            "dilanjutkan model cadangan berikutnya:\n\n" +
            "• AI Chat: jawaban yang terputus dilanjutkan model cadangan dari titik terakhir.\n" +
            "• AI Agent: langkah yang gagal diulang dengan model cadangan; riwayat task tetap, jadi task berlanjut.\n\n" +
            "Kuota harian/kredit diistirahatkan 1 jam, batas per menit sesuai waktu tunggu dari penyedia. Model " +
            "lokal tidak pernah diganti.") {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        val st = state ?: return@AiSection
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ganti otomatis", style = MaterialTheme.typography.bodyMedium)
                Text(when {
                    !st.enabled -> "Mati — error kuota langsung ditampilkan"
                    st.chain.isEmpty() -> "Nyala, tapi belum ada model cadangan"
                    else -> "Nyala — ${st.chain.size} model cadangan"
                }, style = MaterialTheme.typography.labelSmall,
                     color = if (st.enabled && st.chain.isNotEmpty()) OkGreen else WarnAmber)
            }
            Switch(checked = st.enabled, enabled = isAdmin && !saving,
                   onCheckedChange = { save(FallbackIn(enabled = it), if (it) "Ganti model otomatis dinyalakan" else "Ganti model otomatis dimatikan") })
        }
        HorizontalDivider()
        Text("Urutan cadangan (dipakai setelah model utama habis, jumlahnya bebas; satu koneksi boleh " +
             "menyumbang banyak model):", style = MaterialTheme.typography.labelMedium)
        if (st.chain.isEmpty()) Text("Belum ada. Tambahkan model online dari koneksi lain (mis. Groq → Gemini → OpenRouter).",
                                     style = MaterialTheme.typography.bodySmall)
        st.chain.forEachIndexed { i, item ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${i + 1}. ${item.model}", style = MaterialTheme.typography.bodyMedium)
                    Text(item.connection_name, style = MaterialTheme.typography.labelSmall)
                }
                if (isAdmin) {
                    TextButton(enabled = !saving && i > 0, onClick = {
                        val l = st.chain.toMutableList(); l.add(i - 1, l.removeAt(i)); saveChain(l, "Urutan disimpan")
                    }) { Text("▲") }
                    TextButton(enabled = !saving && i < st.chain.size - 1, onClick = {
                        val l = st.chain.toMutableList(); l.add(i + 1, l.removeAt(i)); saveChain(l, "Urutan disimpan")
                    }) { Text("▼") }
                    TextButton(enabled = !saving, onClick = {
                        saveChain(st.chain.filterIndexed { j, _ -> j != i }, "Cadangan ${item.model} dihapus")
                    }) { Text("✕") }
                }
            }
        }
        if (isAdmin) OutlinedButton(enabled = !saving, onClick = { adding = true }) {
            Text("+ Tambah model cadangan")
        }
        if (st.exhausted.isNotEmpty()) {
            HorizontalDivider()
            Text("Sedang diistirahatkan (kuota habis):", style = MaterialTheme.typography.labelMedium, color = WarnAmber)
            st.exhausted.forEach { e ->
                Text("• ${e.model} (${e.connection_name}) — dicoba lagi ±${waktu(e.seconds_left)}",
                     style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    scope.launch { apiCall { hub.c.api.aiFallback() }.onSuccess { state = it } }
                }) { Text("Perbarui") }
                if (isAdmin) TextButton(enabled = !saving, onClick = {
                    scope.launch {
                        apiCall { hub.c.api.resetAiFallback() }.onSuccess { state = it; vm.toast("Semua model online dicoba lagi") }
                            .onFailure { vm.toast(it.message ?: "") }
                    }
                }) { Text("Coba lagi semua") }
            }
        }
    }

    if (adding) ModelPickerDialog(
        title = "Tambah model cadangan (online)", c = hub.c, conns = hub.connections.filter { it.location == "online" },
        onlyOnline = true, current = null, clearLabel = "Tutup", onDismiss = { adding = false },
    ) { cid, model ->
        adding = false
        val st = state
        if (cid != null && model != null && st != null) {
            if (st.chain.any { it.connection_id == cid && it.model == model }) {
                vm.toast("$model dari koneksi ini sudah ada di daftar cadangan")
                return@ModelPickerDialog
            }
            val name = hub.connections.firstOrNull { it.id == cid }?.name.orEmpty()
            saveChain(st.chain + FallbackItem(cid, model, name), "Cadangan $model ditambahkan")
        }
    }
}
