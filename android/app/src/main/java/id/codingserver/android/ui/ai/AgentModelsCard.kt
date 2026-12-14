package id.codingserver.android.ui.ai

import androidx.compose.foundation.clickable
import id.codingserver.android.ui.theme.ErrRed
import id.codingserver.android.ui.common.ConfirmDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.AIConnection
import id.codingserver.android.data.api.AIModel
import id.codingserver.android.data.api.AgentModels
import id.codingserver.android.data.api.AgentPrompt
import id.codingserver.android.data.api.AgentPromptIn
import id.codingserver.android.data.api.AgentPromptUpdate
import id.codingserver.android.data.api.AgentRoleModel
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.ErrorCard
import id.codingserver.android.ui.common.InfoButton
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private data class RoleInfo(val key: String, val icon: String, val title: String, val hint: String, val tasks: String)

private val PLANNER = RoleInfo("planner", "🧠", "Perencana (Planner)",
    "Juga target eskalasi pertama bila model lain gagal berulang. Pilih model paling pintar.",
    "Memahami instruksi, membaca konteks proyek, menyusun rencana & langkah kerja, menentukan tool.")
private val EXECUTOR = RoleInfo("executor", "⚙️", "Pelaksana (Executor)",
    "Langkah rutin; bisa model lebih kecil & cepat. Memakai preset ⚡ cepat dari Profil Model.",
    "Membaca & mengedit file, menulis kode, menjalankan tool, build & test, memperbaiki error.")
private val REVIEWER = RoleInfo("reviewer", "🔍", "Peninjau (Reviewer)",
    "Opsional. Bila kosong, task selesai tanpa tahap peninjauan.",
    "Memeriksa hasil & perubahan kode, menilai kualitas, mendeteksi kesalahan sebelum task dinyatakan selesai.")
private val ONLINE = RoleInfo("online", "🌐", "Model eskalasi online",
    "Dipakai hanya bila model lokal (termasuk Perencana) tetap gagal DAN sakelar eskalasi online aktif.", "")

/** JSON untuk PUT /ai/agent-models: {"prompts": {role: id prompt | null}}; null = prompt asli. */
fun promptSelectJson(key: String, id: String?): JsonObject = JsonObject(
    mapOf("prompts" to JsonObject(mapOf(key to if (id.isNullOrBlank()) JsonNull else JsonPrimitive(id)))),
)

/** JSON untuk PUT /ai/agent-models: role -> {connection_id, model} atau null (kosongkan). */
fun roleJson(key: String, cid: String?, model: String?): JsonObject = JsonObject(
    mapOf(key to if (cid == null || model == null) JsonNull else
        JsonObject(mapOf("connection_id" to JsonPrimitive(cid), "model" to JsonPrimitive(model)))),
)

private fun AgentModels.role(key: String): AgentRoleModel? = when (key) {
    "planner" -> planner
    "executor" -> executor
    "reviewer" -> reviewer
    else -> online
}

private fun emptyRoleText(key: String) = when (key) {
    "online" -> "— tidak diatur"
    "reviewer" -> "— tidak dipakai"
    else -> "— memakai model aktif"
}

/** Bagian AI Agent di Model AI: model per peran, eskalasi online, dan pengelolaan RAM. */
@Composable
fun AgentModelsSection(vm: AppViewModel, hub: AiModelHubState, isAdmin: Boolean, onOpenLab: () -> Unit,
                       onOpenAgentTasks: () -> Unit) {
    var picking by remember { mutableStateOf<RoleInfo?>(null) }
    var editingPrompt by remember { mutableStateOf<RoleInfo?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(hub.conns) { if (hub.conns != null && hub.loaded == null) hub.refreshLoaded() }

    fun save(body: JsonObject, msg: String = "Pengaturan agent disimpan") {
        if (saving) return
        saving = true
        scope.launch {
            apiCall { hub.c.api.agentModelsUpdate(body) }.onSuccess { hub.agent = it; vm.toast(msg) }
                .onFailure { vm.toast(it.message ?: "Gagal menyimpan") }
            saving = false
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),
           verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pembagian tugas model AI Agent", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            InfoButton("AI Agent multi-model",
                "Atur model berbeda per peran AI Agent. Peran yang kosong memakai model aktif" +
                    (hub.agent?.default?.let { " (${it.model})" } ?: "") + ".\n\n" +
                    "Bila model gagal berulang (format salah, error, atau verifikasi gagal), langkah itu otomatis " +
                    "diambil alih Perencana (eskalasi), lalu model online bila diizinkan.")
        }
        if (!isAdmin) Text("Mode lihat saja — hanya admin yang bisa mengubah pengaturan agent.", color = WarnAmber,
                           style = MaterialTheme.typography.bodySmall)
        hub.agentError?.let { ErrorCard(it) { scope.launch { hub.loadAgent() } } }

        val a = hub.agent
        if (a == null) {
            if (hub.agentError == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            // ---- peran ----
            AiSection("🤖 Peran model",
                summary = "${listOf(PLANNER, EXECUTOR, REVIEWER).count { a.role(it.key) != null }}/3 diatur",
                info = "Setiap peran punya model DAN prompt sendiri. Prompt peran ditambahkan ke " +
                "aturan dasar agent saat peran itu bekerja (mis. Perencana fokus menyusun rencana, Peninjau bersikap " +
                "kritis).\n\nTiap peran bisa punya banyak prompt; pilih satu yang dipakai. Prompt asli (🔒) tidak bisa " +
                "dihapus atau diubah, tapi bisa disalin lalu salinannya diedit.\n\nModel eskalasi online memakai " +
                "prompt Perencana.") {
                listOf(PLANNER, EXECUTOR, REVIEWER).forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider()
                    RoleRow(r, a.role(r.key), isAdmin, promptName = a.prompt_names[r.key] ?: "${r.title.substringBefore(" (")} (asli)",
                            onEditPrompt = { editingPrompt = r }) { picking = r }
                }
            }

            // ---- izin agent ----
            AiSection("🔐 Izin agent mengubah file", summary = APPROVAL_OPTIONS.firstOrNull { it.first == a.approval_mode }?.second?.substringBefore(" ("),
                info = "Menentukan apakah agent boleh langsung menerapkan perubahan " +
                "file lalu menjalankan/menguji kode, atau harus menunggu persetujuanmu di Approval Center.\n\n" +
                "Selama ada perubahan yang menunggu persetujuan, agent BERHENTI sebelum menjalankan, build, atau test " +
                "(status \"Menunggu persetujuan\"). Pilih Otomatis/Penuh bila agent sering kamu tinggal.\n\n" +
                "Ini bawaan untuk task BARU (masih bisa diubah per task saat membuat task). Semua perubahan tetap " +
                "tercatat dan bisa dibatalkan di Approval Center. Agent tidak pernah diberi izin menghapus file.") {
                APPROVAL_OPTIONS.forEach { (key, title, desc) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .selectable(selected = a.approval_mode == key, enabled = isAdmin && !saving, role = Role.RadioButton,
                                        onClick = { save(JsonObject(mapOf("approval_mode" to JsonPrimitive(key))), "Izin agent: $title") })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = a.approval_mode == key, onClick = null, enabled = isAdmin && !saving)
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(title, style = MaterialTheme.typography.bodyMedium,
                                 fontWeight = if (a.approval_mode == key) FontWeight.Bold else null)
                            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (a.approval_mode == "penuh") Text("⚠ Perubahan berisiko tinggi (skrip shell, akses jaringan, konfigurasi, " +
                    "dll.) juga langsung diterapkan tanpa kamu baca dulu.", color = WarnAmber, style = MaterialTheme.typography.labelSmall)
            }

            // ---- konteks model ----
            ModelContextSection(vm, hub.c, hub.conns, isAdmin)

            // ---- RAM ----
            AiSection("🧠 Pengelolaan RAM", summary = "maks ${a.max_loaded_models} model",
                info = "Batas model lokal yang boleh ada di RAM sekaligus (termasuk model chat). Bila " +
                "penuh, model yang paling lama tidak dipakai dibongkar dulu. Pi 16 GB: 2 cukup untuk model 9B + 4B. Model yang " +
                "sedang dipakai agent / Uji Model tidak pernah dibongkar.") {
                Stepper("Model lokal termuat bersamaan", "model (RAM Pi)", a.max_loaded_models, 1..4, isAdmin && !saving,
                        info = "Makin besar makin jarang bongkar-muat (lebih cepat), tapi butuh RAM lebih banyak. " +
                            "Bila RAM tidak cukup, llama-server gagal memuat model.") {
                    save(JsonObject(mapOf("max_loaded_models" to JsonPrimitive(it))))
                }
                Text("Efek: dengan batas ${a.max_loaded_models}, Perencana & Pelaksana " +
                         (if (a.max_loaded_models >= 2) "bisa tetap di RAM bersamaan." else "bergantian dimuat (lebih lambat, hemat RAM)."),
                     style = MaterialTheme.typography.bodySmall)
                hub.status?.settings?.let {
                    Text("Bongkar otomatis model chat bila idle: " +
                             (if (it.idle_unload_minutes > 0) "${it.idle_unload_minutes} menit" else "tidak pernah") +
                             " (atur di Konfigurasi → Parameter Chat)", style = MaterialTheme.typography.labelSmall)
                }
                val loaded = hub.loaded
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        loaded == null -> "Memeriksa model di RAM…"
                        !hub.loadedSupported -> "Status RAM tidak dilaporkan koneksi lokal."
                        loaded.isEmpty() -> "Tidak ada model lokal di RAM."
                        else -> "Di RAM sekarang (${loaded.size}/${a.max_loaded_models}):"
                    }, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    TextButton(enabled = !hub.loadedChecking, onClick = { scope.launch { hub.refreshLoaded() } }) { Text("Periksa") }
                }
                loaded?.forEach { Text("• ${it.model} (${it.connection.name})", style = MaterialTheme.typography.bodySmall) }
                if (isAdmin) UnloadAllButton(vm, hub)
            }

            // ---- eskalasi online ----
            AiSection("🌐 Eskalasi online", summary = if (a.allow_online) "Nyala" else "Mati",
                info = "Mati (bawaan): 100% lokal, model online tidak pernah dipakai.\n\nNyala: bila model " +
                "lokal (termasuk Perencana) tetap gagal, langkah itu dikirim ke model eskalasi online. Isi kode proyek ikut " +
                "terkirim ke penyedia online dan bisa berbayar.") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Izinkan eskalasi ke API online", style = MaterialTheme.typography.bodyMedium)
                        Text(if (a.allow_online) "Diizinkan — dipakai hanya setelah model lokal gagal" else "Mati — 100% lokal",
                             style = MaterialTheme.typography.labelSmall, color = if (a.allow_online) WarnAmber else OkGreen)
                    }
                    Switch(checked = a.allow_online, enabled = isAdmin && !saving,
                           onCheckedChange = { save(JsonObject(mapOf("allow_online" to JsonPrimitive(it)))) })
                }
                if (a.allow_online && a.online == null) Text("⚠ Model online belum diatur — eskalasi online tidak akan terjadi.",
                                                             color = WarnAmber, style = MaterialTheme.typography.labelSmall)
                HorizontalDivider()
                RoleRow(ONLINE, a.online, isAdmin) { picking = ONLINE }
                HorizontalDivider()
                Stepper("Eskalasi setelah verifikasi gagal", "kali berturut-turut", a.escalate_after_failures, 1..10,
                        isAdmin && !saving,
                        info = "Berapa kali build/test boleh gagal berturut-turut sebelum langkah perbaikan diambil alih " +
                            "model yang lebih kuat (Perencana). Kecil = cepat minta bantuan, besar = Pelaksana dicoba lebih lama.") {
                    save(JsonObject(mapOf("escalate_after_failures" to JsonPrimitive(it))))
                }
                HorizontalDivider()
                Stepper("Batas langkah per task", "langkah (task baru)", a.max_steps,
                        10..a.max_steps_limit.coerceAtLeast(10), isAdmin && !saving, step = 5,
                        info = "Jumlah maksimum langkah (balasan model yang menjalankan tool) untuk setiap task baru. " +
                            "Task yang sedang berjalan tidak berubah. Model lokal di Pi butuh ±1–3 menit per langkah, " +
                            "jadi 30 langkah ≈ 30–90 menit. Menyusun isi file dan memperbarui rencana tidak dihitung. " +
                            "Bila habis, tekan \"Ulangi\" di task untuk menambah 10 langkah.") {
                    save(JsonObject(mapOf("max_steps" to JsonPrimitive(it))))
                }
            }

            // ---- cadangan model online (kuota habis) ----
            OnlineFallbackSection(vm, hub, isAdmin)

            // ---- rekomendasi & task ----
            AiSection("⭐ Rekomendasi model", info = "Laboratorium Model menguji model dengan kasus yang meniru kerja agent, lalu " +
                "merekomendasikan model terbaik untuk tiap peran (dapat diterapkan dengan satu ketukan).") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onOpenLab, modifier = Modifier.weight(1f)) { Text("🧪 Laboratorium") }
                    OutlinedButton(onClick = onOpenAgentTasks, modifier = Modifier.weight(1f)) { Text("🤖 Task agent") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    picking?.let { r ->
        ModelPickerDialog(
            title = "${r.icon} ${r.title}", c = hub.c, conns = hub.connections,
            onlyOnline = r.key == "online", current = hub.agent?.role(r.key),
            clearLabel = if (r.key == "online") "Tidak diatur" else if (r.key == "reviewer") "Tanpa peninjau" else "Pakai model aktif",
            onDismiss = { picking = null },
        ) { cid, model -> picking = null; save(roleJson(r.key, cid, model), "Peran ${r.title} disimpan") }
    }

    editingPrompt?.let { r ->
        PromptLibraryDialog(vm, hub, r, selectedId = hub.agent?.prompts?.get(r.key), isAdmin = isAdmin,
                            onDismiss = { editingPrompt = null }) { id, name ->
            save(promptSelectJson(r.key, id), "Prompt ${r.title.substringBefore(" (")}: $name")
        }
    }
}

/** Mode editor prompt: baru, salinan (termasuk "edit" prompt asli), atau ubah prompt buatan pengguna. */
private data class PromptEdit(val base: AgentPrompt?, val name: String, val text: String, val asCopy: Boolean)

/** Pustaka prompt satu peran: pilih yang dipakai, buat baru, salin, ubah, hapus. */
@Composable
private fun PromptLibraryDialog(vm: AppViewModel, hub: AiModelHubState, r: RoleInfo, selectedId: String?, isAdmin: Boolean,
                                onDismiss: () -> Unit, onSelect: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<AgentPrompt>?>(null) }
    var dir by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<PromptEdit?>(null) }
    var deleting by remember { mutableStateOf<AgentPrompt?>(null) }
    var busy by remember { mutableStateOf(false) }
    val roleName = r.title.substringBefore(" (")

    suspend fun reload() {
        apiCall { hub.c.api.agentPrompts(r.key) }.onSuccess { items = it.prompts; dir = it.dir; err = null }
            .onFailure { err = it.message }
    }
    LaunchedEffect(r.key) { reload() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${r.icon} Prompt $roleName") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ketuk lingkaran untuk memilih prompt yang dipakai $roleName.",
                     style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val list = items
                if (list == null && err == null) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                list?.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider()
                    val selected = p.id == (selectedId ?: "prompt_${r.key}_asli")
                    Row(verticalAlignment = Alignment.Top) {
                        RadioButton(selected = selected, enabled = isAdmin && !busy,
                                    onClick = { if (!selected) onSelect(p.id, p.name) })
                        Column(Modifier.weight(1f).padding(top = 12.dp)) {
                            Text((if (p.builtin) "🔒 " else "") + p.name, style = MaterialTheme.typography.bodyMedium,
                                 fontWeight = if (selected) FontWeight.Bold else null)
                            Text(p.text, style = MaterialTheme.typography.labelSmall, maxLines = 2,
                                 overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(p.file, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            Row {
                                TextButton(onClick = {
                                    editing = if (p.builtin) PromptEdit(p, "$roleName (salinan)", p.text, asCopy = true)
                                              else PromptEdit(p, p.name, p.text, asCopy = false)
                                }) { Text(if (!isAdmin) "Lihat" else "Edit") }
                                if (isAdmin) TextButton(onClick = {
                                    editing = PromptEdit(p, "${p.name.removeSuffix(" (asli)")} (salinan)", p.text, asCopy = true)
                                }) { Text("Salin") }
                                if (isAdmin && !p.builtin) TextButton(onClick = { deleting = p }) { Text("Hapus", color = ErrRed) }
                            }
                        }
                    }
                }
                if (dir.isNotBlank()) Text("Folder: $dir", style = MaterialTheme.typography.labelSmall,
                                           color = MaterialTheme.colorScheme.outline)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
        dismissButton = {
            if (isAdmin) TextButton(onClick = { editing = PromptEdit(null, "", "", asCopy = true) }) { Text("+ Prompt baru") }
        },
    )

    editing?.let { e ->
        PromptEditorDialog(e, roleName, editable = isAdmin, busy = busy, onDismiss = { editing = null }) { name, text ->
            busy = true
            scope.launch {
                val res = if (e.asCopy) apiCall { hub.c.api.agentPromptCreate(AgentPromptIn(r.key, name, text)) }
                          else apiCall { hub.c.api.agentPromptUpdate(e.base!!.id, AgentPromptUpdate(name, text)) }
                res.onSuccess { saved ->
                    editing = null
                    reload()
                    if (e.asCopy) onSelect(saved.id, saved.name)  // prompt baru/salinan langsung dipakai peran ini
                    else vm.toast("Prompt \"${saved.name}\" disimpan")
                }.onFailure { vm.toast(it.message ?: "Gagal menyimpan prompt") }
                busy = false
            }
        }
    }
    deleting?.let { p ->
        ConfirmDialog("Hapus prompt?",
            "\"${p.name}\" (${p.file}) dihapus. Bila sedang dipakai $roleName, peran itu kembali ke prompt asli.",
            "Hapus", onConfirm = {
                scope.launch {
                    apiCall { hub.c.api.agentPromptDelete(p.id) }.onSuccess {
                        vm.toast("Prompt \"${p.name}\" dihapus")
                        reload()
                        hub.loadAgent()
                    }.onFailure { vm.toast(it.message ?: "Gagal menghapus") }
                }
            }, onDismiss = { deleting = null })
    }
}

@Composable
private fun PromptEditorDialog(e: PromptEdit, roleName: String, editable: Boolean, busy: Boolean,
                               onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf(e.name) }
    var text by remember { mutableStateOf(e.text) }
    val fromBuiltin = e.base?.builtin == true
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(when { !editable -> e.base?.name ?: "Prompt"; e.base == null -> "Prompt baru · $roleName"
                              e.asCopy -> "Salin prompt"; else -> "Edit prompt" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (editable && fromBuiltin) Text("🔒 Prompt asli tidak diubah — yang kamu simpan menjadi salinan baru " +
                    "dan langsung dipakai $roleName.", color = WarnAmber, style = MaterialTheme.typography.labelSmall)
                if (editable) OutlinedTextField(value = name, onValueChange = { if (it.length <= 60) name = it },
                                                singleLine = true, label = { Text("Nama prompt") },
                                                modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = text, onValueChange = { if (it.length <= 8000) text = it }, readOnly = !editable,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp), minLines = 6,
                    label = { Text("Instruksi peran") },
                    supportingText = { Text("${text.length}/8000") },
                )
                Text("Ditambahkan ke aturan dasar agent (format JSON tool, daftar tool, dll. tetap berlaku), " +
                         "jadi cukup tulis gaya & fokus kerja peran ini.",
                     style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            if (editable) TextButton(enabled = !busy && name.isNotBlank() && text.isNotBlank(),
                                     onClick = { onSave(name.trim(), text.trim()) }) {
                Text(if (e.asCopy) "Simpan & pakai" else "Simpan")
            } else TextButton(onClick = onDismiss) { Text("Tutup") }
        },
        dismissButton = { if (editable) TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

private val APPROVAL_OPTIONS = listOf(
    Triple("manual", "Manual", "Semua perubahan file menunggu persetujuanmu. Agent berhenti sampai kamu setujui."),
    Triple("otomatis", "Otomatis (disarankan)", "Perubahan risiko rendah/sedang langsung diterapkan. Risiko TINGGI tetap menunggu."),
    Triple("penuh", "Penuh — tanpa berhenti", "Semua perubahan langsung diterapkan, termasuk risiko TINGGI. Agent jalan terus sampai selesai."),
)

/** Tombol "Lepas semua model dari RAM" + konfirmasi; dipakai di Ringkasan dan Pengelolaan RAM. */
@Composable
fun UnloadAllButton(vm: AppViewModel, hub: AiModelHubState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var offerForce by remember { mutableStateOf<List<String>?>(null) }  // model yang dilewati karena dipakai
    var confirmForce by remember { mutableStateOf(false) }

    fun run(force: Boolean) = scope.launch {
        hub.unloadAll(force).onSuccess { r ->
            vm.toast(buildString {
                append(if (r.unloaded.isEmpty()) "Tidak ada model yang perlu dilepas" else "${r.unloaded.size} model dilepas dari RAM")
                if (r.paused_tasks.isNotEmpty()) append(" · ${r.paused_tasks.size} task agent dijeda")
                if (r.cancelled_bench.isNotEmpty()) append(" · Uji Model dihentikan")
                if (r.errors.isNotEmpty()) append(" · ${r.errors.size} gagal")
            })
            if (!force && r.skipped.isNotEmpty()) offerForce = r.skipped
        }.onFailure { vm.toast(it.message ?: "Gagal melepas model") }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(onClick = { confirm = true }, enabled = !hub.unloadingAll, modifier = Modifier.fillMaxWidth(),
                       colors = ButtonDefaults.outlinedButtonColors(contentColor = ErrRed)) {
            if (hub.unloadingAll) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else Text("⏏ Lepas semua model dari RAM")
        }
        TextButton(onClick = { confirmForce = true }, enabled = !hub.unloadingAll, modifier = Modifier.fillMaxWidth()) {
            Text("⛔ Paksa lepas (Pi macet / proses terlalu berat)", color = ErrRed)
        }
    }
    if (confirm) ConfirmDialog("Lepas semua model?",
        "Semua model lokal (chat, agent, Uji Model) dibongkar dari RAM Pi sekarang. Model yang sedang dipakai task " +
            "agent / Uji Model dilewati agar pekerjaannya tidak terputus. Model dimuat lagi otomatis saat dipakai.",
        "Lepas semua", onConfirm = { run(false) }, onDismiss = { confirm = false })
    offerForce?.let { models ->
        ConfirmDialog("Model masih dipakai",
            "${models.joinToString()} tidak dilepas karena sedang dipakai task AI Agent / Uji Model.\n\n" +
                "Paksa lepas? Task agent DIJEDA dari checkpoint terakhir (hasil kerja tetap aman; langkah yang belum " +
                "selesai diulang saat kamu tekan Lanjutkan) dan Uji Model dihentikan.",
            "Paksa lepas", onConfirm = { run(true) }, onDismiss = { offerForce = null })
    }
    if (confirmForce) ConfirmDialog("Paksa lepas semua model?",
        "Untuk Pi yang macet karena model terlalu berat. Yang terjadi:\n" +
            "• Task AI Agent yang berjalan DIJEDA dari checkpoint terakhir — file & langkah yang sudah selesai tetap " +
            "aman, langkah yang sedang dikerjakan diulang saat kamu tekan Lanjutkan.\n" +
            "• Build/test/instal yang sedang berjalan dihentikan.\n" +
            "• Uji Model dihentikan.\n" +
            "• Semua model lokal dilepas dari RAM, termasuk yang sedang dipakai.",
        "Paksa lepas", onConfirm = { run(true) }, onDismiss = { confirmForce = false })
}

@Composable
private fun RoleRow(r: RoleInfo, t: AgentRoleModel?, isAdmin: Boolean, promptName: String? = null,
                   onEditPrompt: (() -> Unit)? = null, onEdit: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.icon} ${r.title}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                InfoButton(r.title, (if (r.tasks.isNotBlank()) "Tugas: ${r.tasks}\n\n" else "") + r.hint)
            }
            if (r.tasks.isNotBlank()) Text(r.tasks, style = MaterialTheme.typography.labelSmall,
                                           color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                                           overflow = TextOverflow.Ellipsis)
            Text(
                if (t != null) "${t.model} · ${t.connection_name}${if (t.location == "online") " (online)" else ""}"
                else emptyRoleText(r.key),
                color = if (t != null) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, fontWeight = if (t != null) FontWeight.Bold else null,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (promptName != null) Text("📝 Prompt: $promptName", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                         color = if (promptName.endsWith("(asli)")) MaterialTheme.colorScheme.onSurfaceVariant else WarnAmber,
                                         style = MaterialTheme.typography.labelSmall)
        }
        Column(horizontalAlignment = Alignment.End) {
            if (isAdmin) TextButton(onClick = onEdit) { Text("Model") }
            if (onEditPrompt != null) TextButton(onClick = onEditPrompt) { Text("Prompt") }
        }
    }
}

@Composable
private fun Stepper(label: String, unit: String, value: Int, range: IntRange, enabled: Boolean, info: String,
                    step: Int = 1, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
                InfoButton(label, info)
            }
            Text("$value $unit", style = MaterialTheme.typography.labelSmall)
        }
        TextButton(enabled = enabled && value > range.first,
                   onClick = { onChange((value - step).coerceAtLeast(range.first)) }) { Text("−") }
        Text("$value", style = MaterialTheme.typography.titleMedium)
        TextButton(enabled = enabled && value < range.last,
                   onClick = { onChange((value + step).coerceAtMost(range.last)) }) { Text("+") }
    }
}

/** Pilih koneksi lalu model; onPick(null, null) = kosongkan. */
@Composable
fun ModelPickerDialog(
    title: String, c: ApiClient, conns: List<AIConnection>, onlyOnline: Boolean, current: AgentRoleModel?,
    clearLabel: String, onDismiss: () -> Unit, onPick: (String?, String?) -> Unit,
) {
    var location by remember { mutableStateOf(current?.location ?: if (onlyOnline) "online" else "local") }
    var selConn by remember { mutableStateOf(current?.connection_id) }
    var models by remember { mutableStateOf<List<AIModel>?>(null) }
    var selModel by remember { mutableStateOf(current?.model) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selConn) {
        val id = selConn ?: return@LaunchedEffect
        loading = true; models = null; err = null
        apiCall { c.api.aiModels(id) }.onSuccess { models = it.models }.onFailure { err = it.message }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(location == "local", { location = "local"; selConn = null; models = null }, label = { Text("Lokal") })
                    FilterChip(location == "online", { location = "online"; selConn = null; models = null }, label = { Text("Online") })
                }
                val list = conns.filter { it.location == location }
                if (list.isEmpty()) Text("Belum ada koneksi ${locationLabel(location)}. Tambahkan di AI Pengaturan → Model & Koneksi.",
                                         style = MaterialTheme.typography.bodySmall)
                list.forEach { cn ->
                    Row(Modifier.fillMaxWidth().clickable { selConn = cn.id; selModel = null }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selConn == cn.id, { selConn = cn.id; selModel = null })
                        Text(cn.name, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (selConn != null) {
                    HorizontalDivider()
                    if (loading) CircularProgressIndicator(Modifier.heightIn(max = 24.dp))
                    err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    models?.let { ms -> if (ms.isEmpty()) Text("Penyedia tidak mengembalikan model.", style = MaterialTheme.typography.bodySmall) }
                    models?.forEach { m ->
                        Row(Modifier.fillMaxWidth().clickable { selModel = m.id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selModel == m.id, { selModel = m.id })
                            Text(m.id, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selConn != null && selModel != null, onClick = { onPick(selConn, selModel) }) { Text("Simpan") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(null, null) }) { Text(clearLabel) }
                TextButton(onClick = onDismiss) { Text("Batal") }
            }
        },
    )
}
