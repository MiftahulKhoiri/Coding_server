package id.codingserver.android.ui.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.BenchCase

/** Daftar centang tes Uji Model, dikelompokkan per fungsi. [skipped] = id tes yang TIDAK dipakai. */
@Composable
internal fun BenchCasePicker(cases: List<BenchCase>, skipped: Set<String>, onChange: (Set<String>) -> Unit) {
    if (cases.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    val all = cases.map { it.id }.toSet()
    Column(Modifier.fillMaxWidth()) {
        TextButton(onClick = { open = !open }) {
            Text("Tes yang dipakai: ${all.count { it !in skipped }}/${all.size} " + if (open) "▲" else "▼")
        }
        if (!open) return@Column
        Row {
            TextButton(onClick = { onChange(emptySet()) }) { Text("Pilih semua") }
            TextButton(onClick = { onChange(all) }) { Text("Kosongkan") }
        }
        Text("Label kegunaan suatu fungsi hanya diperbarui bila semua tesnya dicentang.",
             style = MaterialTheme.typography.labelSmall)
        cases.groupBy { it.function_label.ifBlank { it.category } }.forEach { (label, group) ->
            val ids = group.map { it.id }.toSet()
            val on = ids.count { it !in skipped }
            val state = when (on) {
                ids.size -> ToggleableState.On
                0 -> ToggleableState.Off
                else -> ToggleableState.Indeterminate
            }
            val toggleGroup = { onChange(if (on == ids.size) skipped + ids else skipped - ids) }
            Row(Modifier.fillMaxWidth().clickable(onClick = toggleGroup), verticalAlignment = Alignment.CenterVertically) {
                TriStateCheckbox(state, toggleGroup)
                Text("$label ($on/${ids.size})", style = MaterialTheme.typography.titleSmall)
            }
            group.forEach { case ->
                val toggle = { onChange(if (case.id in skipped) skipped - case.id else skipped + case.id) }
                Row(Modifier.fillMaxWidth().padding(start = 20.dp).clickable(onClick = toggle),
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(case.id !in skipped, { toggle() })
                    Text(case.title, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** null = semua tes (tidak ada yang dilewati). */
internal fun pickedCases(cases: List<BenchCase>, skipped: Set<String>): List<String>? =
    if (skipped.isEmpty()) null else cases.map { it.id }.filter { it !in skipped }
