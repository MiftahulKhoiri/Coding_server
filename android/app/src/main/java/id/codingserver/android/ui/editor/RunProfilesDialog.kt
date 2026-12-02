package id.codingserver.android.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.ApiClient
import id.codingserver.android.data.api.RunProfile
import id.codingserver.android.data.api.RunProfiles
import id.codingserver.android.data.api.apiCall
import kotlinx.coroutines.launch

/** Run profile yang sudah dimuat untuk satu proyek (agar profil proyek lain tidak terpakai). */
data class LoadedProfiles(val projectId: String, val data: RunProfiles)

/** Pisah argumen seperti shell sederhana: spasi memisah, "…" / '…' mengelompokkan, \ meloloskan satu karakter. */
fun splitArgs(s: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    var quote: Char? = null
    var has = false
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        when {
            quote != null && ch == quote -> quote = null
            quote == null && (ch == '"' || ch == '\'') -> { quote = ch; has = true }
            ch == '\\' && i + 1 < s.length && quote != '\'' -> { cur.append(s[i + 1]); has = true; i++ }
            quote == null && ch.isWhitespace() -> { if (has) { out += cur.toString(); cur.clear(); has = false } }
            else -> { cur.append(ch); has = true }
        }
        i++
    }
    if (has) out += cur.toString()
    return out
}

fun joinArgs(args: List<String>): String = args.joinToString(" ") { a ->
    if (a.isEmpty() || a.any { it.isWhitespace() || it == '"' || it == '\'' || it == '\\' })
        "\"" + a.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" else a
}

fun parseEnv(text: String): Map<String, String> = text.lines().map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") && '=' in it }
    .associate { it.substringBefore('=').trim() to it.substringAfter('=') }

/**
 * Daftar run profile proyek: pilih profil aktif (dipakai tombol ▶ Jalankan & Build), tambah/ubah/hapus.
 * Disimpan di server sebagai .codingserver/run.json di dalam proyek.
 */
@Composable
fun RunProfilesDialog(
    client: ApiClient?, projectId: String, initial: RunProfiles, activeFile: String?, canWrite: Boolean,
    onSaved: (RunProfiles) -> Unit, onDismiss: () -> Unit,
) {
    var data by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf<Pair<Int, RunProfile>?>(null) }  // indeks -1 = baru
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun persist(next: RunProfiles) {
        val c = client ?: return
        saving = true
        scope.launch {
            apiCall { c.api.saveRunProfiles(projectId, next) }
                .onSuccess { data = it; error = null; onSaved(it); editing = null }
                .onFailure { error = it.message }
            saving = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Run profile") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Profil aktif dipakai tombol ▶ Jalankan & Build. Tersimpan di .codingserver/run.json (ikut Git).",
                    style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                    .clickable(enabled = canWrite && !saving) { persist(data.copy(active = null)) }) {
                    RadioButton(selected = data.active == null, enabled = canWrite && !saving,
                        onClick = { persist(data.copy(active = null)) })
                    Text("Tanpa profil (jalankan file aktif apa adanya)")
                }
                data.profiles.forEachIndexed { i, p ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        RadioButton(selected = data.active == p.name, enabled = canWrite && !saving,
                            onClick = { persist(data.copy(active = p.name)) })
                        Column(Modifier.weight(1f).clickable(enabled = canWrite) { editing = i to p }) {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium)
                            Text(buildString {
                                append(p.file.ifBlank { "(file aktif)" })
                                if (p.args.isNotEmpty()) append(" " + joinArgs(p.args))
                                if (p.env.isNotEmpty()) append(" · env ${p.env.size}")
                                if (p.cwd.isNotBlank()) append(" · cwd ${p.cwd}")
                                if (p.stdin != null) append(" · stdin")
                                p.timeout?.let { append(" · ${it}s") }
                            }, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                        if (canWrite) TextButton(enabled = !saving, onClick = {
                            persist(RunProfiles(active = data.active.takeIf { it != p.name },
                                                profiles = data.profiles.filterIndexed { j, _ -> j != i }))
                        }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (canWrite) TextButton(enabled = !saving && data.profiles.size < 30, onClick = {
                editing = -1 to RunProfile(name = "profil${data.profiles.size + 1}", file = activeFile.orEmpty())
            }) { Text("Tambah") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )

    editing?.let { (index, p) ->
        RunProfileEditor(p, index < 0, activeFile, saving, error, onDismiss = { editing = null; error = null }) { edited ->
            val list = data.profiles.toMutableList()
            if (index < 0) list += edited else list[index] = edited
            val active = when {
                index >= 0 && data.active == p.name -> edited.name  // ganti nama profil aktif
                data.active == null && index < 0 -> edited.name      // profil pertama langsung aktif
                else -> data.active
            }
            persist(RunProfiles(active = active, profiles = list))
        }
    }
}

@Composable
private fun RunProfileEditor(
    initial: RunProfile, isNew: Boolean, activeFile: String?, saving: Boolean, error: String?,
    onDismiss: () -> Unit, onSave: (RunProfile) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var file by remember { mutableStateOf(initial.file) }
    var args by remember { mutableStateOf(joinArgs(initial.args)) }
    var env by remember { mutableStateOf(initial.env.entries.joinToString("\n") { "${it.key}=${it.value}" }) }
    var cwd by remember { mutableStateOf(initial.cwd) }
    var useStdin by remember { mutableStateOf(initial.stdin != null) }
    var stdin by remember { mutableStateOf(initial.stdin.orEmpty()) }
    var timeout by remember { mutableStateOf(initial.timeout?.toString().orEmpty()) }
    var interactive by remember { mutableStateOf(initial.interactive) }
    var local by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Profil baru" else "Ubah profil") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Nama") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(file, { file = it.trim() }, label = { Text("File (kosong = file aktif)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (activeFile != null && file != activeFile) TextButton(onClick = { file = activeFile }) { Text("Pakai $activeFile") }
                OutlinedTextField(args, { args = it }, label = { Text("Argumen") }, placeholder = { Text("--port 8000 \"teks berspasi\"") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(env, { env = it }, label = { Text("Env (KUNCI=nilai per baris)") }, minLines = 2,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(cwd, { cwd = it.trim() }, label = { Text("Folder kerja (relatif proyek)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(useStdin, { useStdin = it }); Text("Kirim stdin tetap")
                }
                if (useStdin) OutlinedTextField(stdin, { stdin = it }, label = { Text("Isi stdin") }, minLines = 2,
                    modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(interactive, { interactive = it }); Text("Interaktif (ketik input saat berjalan)")
                }
                OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit).take(4) }, label = { Text("Batas waktu (detik, kosong = bawaan)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth())
                (local ?: error)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                val t = timeout.toIntOrNull()
                val envMap = parseEnv(env)
                local = when {
                    name.isBlank() || name.any { it == '/' || it == '\\' } -> "Nama profil tidak valid"
                    t != null && (t < 1 || t > 3600) -> "Batas waktu 1–3600 detik"
                    envMap.keys.any { !Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(it) } -> "Nama variabel env tidak valid"
                    else -> null
                }
                if (local == null) onSave(RunProfile(name = name.trim(), file = file, args = splitArgs(args), env = envMap,
                    cwd = cwd, stdin = if (useStdin) stdin else null, timeout = t, interactive = interactive))
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
