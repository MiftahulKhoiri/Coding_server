package id.codingserver.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.agent.LiveFrameColors
import id.codingserver.android.ui.agent.ThinkAnimation
import id.codingserver.android.ui.agent.thoughtNotes
import id.codingserver.android.ui.theme.ThinkRotate
import id.codingserver.android.ui.theme.ThinkStyle
import kotlinx.coroutines.delay

/** Pengaturan › Tampilan: gaya animasi berpikir di layar Live (AI Agent, AI Chat, Uji Model). */
@Composable
fun ThinkStyleSettingsCard(vm: AppViewModel) {
    val theme by vm.appTheme.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Animasi berpikir (layar Live)", style = MaterialTheme.typography.titleMedium)
            Text("Animasi saat AI berpikir di layar Live (AI Agent, AI Chat, Uji Model). Panel \"Isi pikiran\" tetap " +
                 "tampil di bawah. Bila \"Hapus animasi\" di sistem aktif, animasi tampil diam.",
                 style = MaterialTheme.typography.bodySmall)
            ThinkStylePreview(theme.thinkStyle)
            Column(Modifier.selectableGroup()) {
                ThinkStyle.entries.forEach { s ->
                    val selected = theme.thinkStyle == s
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .selectable(selected, role = Role.RadioButton) { vm.setAppTheme(theme.copy(thinkStyle = s)) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected, onClick = null, modifier = Modifier.padding(horizontal = 8.dp))
                        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            Text(s.label, style = MaterialTheme.typography.bodyLarge)
                            Text(s.subtitle, style = MaterialTheme.typography.bodySmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (theme.thinkStyle == ThinkStyle.AUTO) {
                Text("Ganti gaya", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ThinkRotate.entries.forEachIndexed { i, r ->
                        SegmentedButton(selected = theme.thinkRotate == r,
                                        onClick = { vm.setAppTheme(theme.copy(thinkRotate = r)) },
                                        shape = SegmentedButtonDefaults.itemShape(i, ThinkRotate.entries.size)) {
                            Text(r.label, maxLines = 1, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

private const val SAMPLE_THOUGHT = "Pengguna meminta perbaikan pada parser. Saya akan membaca main.py terlebih dahulu. " +
    "Fungsi parse_config() tampaknya tidak menangani komentar. Perbaiki lalu jalankan test_parser.py. " +
    "Periksa juga ConfigLoader agar konsisten."

/** Pratinjau kecil: gaya terpilih (Berganti otomatis → bergiliran tiap 3 dtk) dengan isi pikiran contoh yang "di-stream". */
@Composable
private fun ThinkStylePreview(style: ThinkStyle) {
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            shown = 0
            while (shown < SAMPLE_THOUGHT.length) { delay(60); shown = minOf(SAMPLE_THOUGHT.length, shown + 4) }
            delay(3000)
        }
    }
    var autoIdx by remember { mutableIntStateOf(0) }
    if (style == ThinkStyle.AUTO) LaunchedEffect(Unit) { while (true) { delay(3000); autoIdx++ } }
    val actual = if (style == ThinkStyle.AUTO) ThinkStyle.concrete[autoIdx % ThinkStyle.concrete.size] else style
    val text = SAMPLE_THOUGHT.substring(0, shown)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(LiveFrameColors.STAGE)) {
        Box(Modifier.fillMaxWidth().height(150.dp)) {
            ThinkAnimation(actual, text, remember(text) { thoughtNotes(text).size }, "pratinjau", Modifier.fillMaxSize())
        }
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Pratinjau: ${actual.label}", color = Color(0xFF9AA3B8), fontSize = 11.sp)
            Spacer(Modifier.width(6.dp))
        }
    }
}
