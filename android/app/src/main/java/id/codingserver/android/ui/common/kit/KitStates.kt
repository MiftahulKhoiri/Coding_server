package id.codingserver.android.ui.common.kit

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Layar/daftar kosong: satu kalimat tentang keadaannya + tombol untuk mulai. */
@Composable
fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier, actionLabel: String? = null,
               onAction: () -> Unit = {}, secondLabel: String? = null, onSecond: () -> Unit = {}) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Kit.xl, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Kit.l),
    ) {
        IconTile(icon, Tone.NEUTRAL, 56.dp)
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 320.dp))
        if (actionLabel != null) Column(Modifier.widthIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            PrimaryButton(actionLabel, onAction, Modifier.fillMaxWidth())
            if (secondLabel != null) SecondaryButton(secondLabel, onSecond, Modifier.fillMaxWidth())
        }
    }
}

/** Layar yang butuh proyek, tetapi belum ada yang dibuka. Tombolnya membuka panel pilih proyek. */
@Composable
fun NoProjectState(modifier: Modifier = Modifier) {
    val shell = LocalAppShell.current
    EmptyState(Icons.Default.FolderOpen, "Belum ada proyek yang dibuka.", modifier, "Pilih proyek", shell::pickProject)
}

/** Kerangka daftar selama data pertama dimuat. Untuk muat ulang, biarkan data lama tetap tampil. */
@Composable
fun LoadingState(modifier: Modifier = Modifier, rows: Int = 4) {
    val t = rememberInfiniteTransition(label = "muat")
    val a by t.animateFloat(0.9f, 0.45f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "muat")
    val c = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier.fillMaxWidth().padding(Kit.inset).semantics { contentDescription = "Memuat" }.graphicsLayer { alpha = a },
           verticalArrangement = Arrangement.spacedBy(Kit.l)) {
        repeat(rows) { i ->
            Row(horizontalArrangement = Arrangement.spacedBy(Kit.m), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(Kit.tile).clip(RoundedCornerShape(Kit.tile / 3)).background(c))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
                    Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.6f else 0.45f).height(14.dp).clip(Kit.wellShape).background(c))
                    Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.8f else 0.7f).height(10.dp).clip(Kit.wellShape).background(c))
                }
            }
        }
    }
}

/** Gagal memuat: pesan asli server + tombol coba lagi. Tampilkan di atas data lama bila data lama masih ada. */
@Composable
fun ErrorState(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    val c = toneColors(Tone.ERROR)
    Column(modifier.fillMaxWidth().clip(Kit.cardShape).background(c.bg).padding(start = Kit.inset, end = Kit.s, top = Kit.m, bottom = Kit.m)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Kit.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ErrorOutline, null, tint = c.fg, modifier = Modifier.size(22.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = c.fg, modifier = Modifier.weight(1f))
            if (onRetry != null) KitTextButton("Coba lagi", onRetry)
        }
    }
}
