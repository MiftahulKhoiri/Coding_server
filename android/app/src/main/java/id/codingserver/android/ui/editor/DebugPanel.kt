package id.codingserver.android.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.data.api.DebugFrame
import id.codingserver.android.data.api.DebugState
import id.codingserver.android.data.api.DebugVar
import id.codingserver.android.ui.theme.ErrRed
import id.codingserver.android.ui.theme.Mono
import id.codingserver.android.ui.theme.OkGreen
import id.codingserver.android.ui.theme.WarnAmber

/**
 * Panel debugger di bawah Code Editor: tombol lanjut/step/jeda/stop, lalu tab Variabel, Stack, Output, Evaluasi.
 */
@Composable
fun DebugPanel(
    st: DebugState, file: String,
    onResume: () -> Unit, onStepOver: () -> Unit, onStepIn: () -> Unit, onStepOut: () -> Unit, onPause: () -> Unit,
    onStop: () -> Unit, onClose: () -> Unit, onFrame: (DebugFrame) -> Unit, onExpand: (Int) -> Unit,
    onEvaluate: (String) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) }
    val stopped = st.status == "stopped"
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(40.dp)) {
                val (label, color) = when (st.status) {
                    "connecting", "starting" -> "Memulai…" to MaterialTheme.colorScheme.primary
                    "compiling" -> "Kompilasi -g…" to MaterialTheme.colorScheme.primary
                    "running" -> "Berjalan" to OkGreen
                    "stopped" -> ("Berhenti" + (if (st.reason.isNotBlank()) " (${reasonLabel(st.reason)})" else "")) to WarnAmber
                    "exited" -> "Selesai (exit ${st.exitCode ?: "?"})" to MaterialTheme.colorScheme.onSurfaceVariant
                    else -> "Sesi berakhir" to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text("🐞 ", Modifier.padding(start = 6.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text(st.currentFrame?.let { "${it.name} · ${it.path ?: "?"}:${it.line}" } ?: file,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (st.active) {
                    IconButton(enabled = stopped, onClick = onResume) { Icon(Icons.Default.PlayArrow, "Lanjut") }
                    IconButton(enabled = stopped, onClick = onStepOver) { Icon(Icons.AutoMirrored.Filled.Redo, "Step over") }
                    IconButton(enabled = stopped, onClick = onStepIn) { Icon(Icons.Default.ArrowDownward, "Step into") }
                    IconButton(enabled = stopped, onClick = onStepOut) { Icon(Icons.Default.ArrowUpward, "Step out") }
                    IconButton(enabled = st.status == "running", onClick = onPause) { Icon(Icons.Default.Pause, "Jeda") }
                    IconButton(onClick = onStop) { Icon(Icons.Default.Stop, "Hentikan", tint = ErrRed) }
                } else IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Tutup panel") }
            }
            if (st.status in setOf("connecting", "starting", "compiling")) LinearProgressIndicator(Modifier.fillMaxWidth())
            st.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                                 modifier = Modifier.padding(horizontal = 8.dp)) }
            TabRow(selectedTabIndex = tab) {
                listOf("Variabel", "Stack", "Output", "Evaluasi").forEachIndexed { i, t ->
                    Tab(tab == i, { tab = i }, text = { Text(t, style = MaterialTheme.typography.labelMedium) })
                }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                when (tab) {
                    0 -> if (!stopped) Hint("Variabel tampil saat program berhenti di breakpoint.")
                         else st.scopes.forEach { sc ->
                             ScopeBlock(sc.name, sc.variables, sc.ref, st, onExpand)
                         }
                    1 -> if (st.frames.isEmpty()) Hint("Stack tampil saat program berhenti.")
                         else st.frames.forEach { f ->
                             Text((if (f.id == st.frameId) "▶ " else "   ") + f.name + "  " + (f.path ?: "?") + ":" + f.line,
                                 style = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                 color = if (f.external) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                 modifier = Modifier.fillMaxWidth().clickable(enabled = stopped) { onFrame(f) }.padding(vertical = 3.dp))
                         }
                    2 -> SelectionContainer {
                        Text(st.output.ifBlank { "(belum ada output)" }, style = Mono,
                            modifier = Modifier.horizontalScroll(rememberScrollState()))
                    }
                    else -> EvalBlock(st, stopped, onEvaluate)
                }
            }
        }
    }
}

private fun reasonLabel(r: String) = when (r) {
    "breakpoint" -> "breakpoint"; "step" -> "step"; "pause" -> "dijeda"; "exception" -> "exception"; "entry" -> "awal"
    else -> r
}

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ScopeBlock(name: String, vars: List<DebugVar>?, ref: Int, st: DebugState, onExpand: (Int) -> Unit) {
    var open by remember(name, ref) { mutableStateOf(vars != null) }
    Text((if (open) "▾ " else "▸ ") + name, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.fillMaxWidth().clickable {
            open = !open
            if (open && vars == null && ref > 0) onExpand(ref)
        }.padding(vertical = 3.dp))
    if (open) {
        val list = vars ?: st.children[ref]
        if (list == null) Hint("   memuat…") else list.forEach { v -> VarRow(v, 1, st, onExpand) }
    }
}

@Composable
private fun VarRow(v: DebugVar, depth: Int, st: DebugState, onExpand: (Int) -> Unit) {
    var open by remember(v.name, v.ref) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(enabled = v.ref > 0) {
        open = !open
        if (open && st.children[v.ref] == null) onExpand(v.ref)
    }.padding(start = (depth * 12).dp, top = 2.dp, bottom = 2.dp)) {
        Text(if (v.ref > 0) (if (open) "▾ " else "▸ ") else "   ", style = Mono)
        Text(v.name, style = Mono, color = MaterialTheme.colorScheme.primary)
        Text(" = ", style = Mono)
        Text(v.value, style = Mono, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (v.type.isNotBlank()) { Spacer(Modifier.width(6.dp)); Text(v.type, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
    }
    if (open && v.ref > 0 && depth < 6) st.children[v.ref]?.forEach { c -> VarRow(c, depth + 1, st, onExpand) }
}

@Composable
private fun EvalBlock(st: DebugState, stopped: Boolean, onEvaluate: (String) -> Unit) {
    var expr by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(expr, { expr = it }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text("Ekspresi (mis. x * 2)") }, textStyle = Mono)
        TextButton(enabled = stopped && expr.isNotBlank(), onClick = { onEvaluate(expr.trim()) }) { Text("Hitung") }
    }
    if (!stopped) Hint("Evaluasi hanya saat program berhenti.")
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        st.evals.reversed().forEach { (e, r) ->
            SelectionContainer { Text("$e  ⇒  $r", style = Mono) }
        }
    }
}
