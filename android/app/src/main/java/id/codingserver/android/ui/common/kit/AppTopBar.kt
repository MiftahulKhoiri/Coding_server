package id.codingserver.android.ui.common.kit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Perintah kerangka aplikasi untuk layar mana pun, tanpa meneruskan lambda lewat banyak lapis. */
interface AppShell {
    /** Buka layar menurut rute (lihat HomeMenu.ITEMS). */
    fun open(route: String)
    fun home()
    /** Tampilkan panel pilih proyek. */
    fun pickProject()

    /** Dipakai di pratinjau/tes tanpa kerangka. */
    object None : AppShell {
        override fun open(route: String) {}
        override fun home() {}
        override fun pickProject() {}
    }
}

val LocalAppShell = staticCompositionLocalOf<AppShell> { AppShell.None }

/** Rute layar yang sedang digambar (diisi MainActivity). */
val LocalShellRoute = staticCompositionLocalOf { "" }

data class ShellBarSpec(val title: String?, val subtitle: String?, val actions: List<KitAction>, val onBack: (() -> Unit)?)

/** Isi bilah atas yang didaftarkan layar lewat [ShellBar]. */
class ShellBarState { val specs = mutableStateMapOf<String, ShellBarSpec>() }

val LocalShellBar = staticCompositionLocalOf<ShellBarState?> { null }

/**
 * Atur bilah atas milik kerangka dari dalam layar: aksi, judul/subjudul lain, atau Kembali khusus.
 * Judul bawaan = nama menu; subjudul bawaan = nama proyek untuk layar yang butuh proyek.
 */
@Composable
fun ShellBar(actions: List<KitAction> = emptyList(), title: String? = null, subtitle: String? = null, onBack: (() -> Unit)? = null) {
    val host = LocalShellBar.current ?: return
    val route = LocalShellRoute.current
    SideEffect { host.specs[route] = ShellBarSpec(title, subtitle, actions, onBack) }
    DisposableEffect(route) { onDispose { host.specs.remove(route) } }
}

/** Ikon aksi (paling banyak dua) + tombol "Lainnya" yang membuka [ActionSheet]. */
@Composable
fun BarActions(actions: List<KitAction>, sheetTitle: String) {
    val (visible, more) = ActionSplit.split(actions)
    var open by remember { mutableStateOf(false) }
    visible.forEach { a ->
        IconButton(a.onClick, enabled = a.enabled) {
            BadgedBox(badge = { if (a.badge > 0) Badge { Text("${a.badge}") } }) { Icon(a.icon, a.label) }
        }
    }
    if (more.isNotEmpty()) IconButton({ open = true }) { Icon(Icons.Default.MoreVert, "Lainnya") }
    if (open) ActionSheet(sheetTitle, more, { open = false })
}

/**
 * Bilah atas ringkas. [onSubtitle] = subjudul bisa diketuk (mis. ganti proyek).
 * Layar di dalam aplikasi memakai [ShellBar]; panggil ini langsung hanya di luar kerangka (Server, Masuk).
 */
@Composable
fun AppTopBar(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onSubtitle: (() -> Unit)? = null,
              onBack: (() -> Unit)? = null, actions: List<KitAction> = emptyList()) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (onBack != null) Kit.xs else Kit.s, end = Kit.xs),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
        Column(
            Modifier.weight(1f).clip(Kit.controlShape)
                .then(if (onSubtitle != null) Modifier.clickable(role = Role.Button, onClickLabel = "Ganti proyek", onClick = onSubtitle) else Modifier)
                .heightIn(min = Kit.touch).padding(horizontal = Kit.s, vertical = Kit.xs),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
                 overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1,
                     overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (onSubtitle != null) Icon(Icons.Default.UnfoldMore, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
        Box { Row { BarActions(actions, title) } }
    }
}
