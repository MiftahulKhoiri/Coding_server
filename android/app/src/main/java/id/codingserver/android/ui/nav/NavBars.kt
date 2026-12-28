package id.codingserver.android.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.ui.common.kit.Kit

fun navIcon(tab: NavTab): ImageVector = when (tab) {
    NavTab.HOME -> Icons.Default.Home
    NavTab.FILE -> Icons.Default.Folder
    NavTab.EDITOR -> Icons.Default.Code
    NavTab.TERMINAL -> Icons.Default.Terminal
    NavTab.AI -> Icons.Default.SmartToy
}

/**
 * Bilah bawah. Biasa: ikon + nama. [compact] (editor & terminal): satu baris 48dp, nama hanya di tujuan aktif.
 * Tekan lama AI = pilih Chat / Agent / Model.
 */
@Composable
fun AppBottomBar(tabs: List<NavTab>, selected: NavTab, compact: Boolean, onSelect: (NavTab) -> Unit, onLongPress: (NavTab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainer) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = cs.outlineVariant)
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .then(if (compact) Modifier.height(Kit.touch) else Modifier.heightIn(min = 60.dp))
                    .padding(horizontal = Kit.xs).selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { t ->
                    val on = t == selected
                    NavCell(t, on, inline = compact, Modifier.weight(if (compact && on) 1.7f else 1f), { onSelect(t) }, { onLongPress(t) })
                }
            }
        }
    }
}

/** Bilah samping untuk layar lebar atau HP mendatar. */
@Composable
fun AppNavRail(tabs: List<NavTab>, selected: NavTab, onSelect: (NavTab) -> Unit, onLongPress: (NavTab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainer, modifier = Modifier.fillMaxHeight()) {
        Row {
            Column(
                Modifier.fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                    .width(76.dp).selectableGroup(),
                verticalArrangement = Arrangement.Center,
            ) {
                tabs.forEach { t ->
                    NavCell(t, t == selected, inline = false, Modifier.weight(1f, fill = false).heightIn(max = 72.dp).fillMaxWidth(),
                            { onSelect(t) }, { onLongPress(t) })
                }
            }
            VerticalDivider(thickness = 1.dp, color = cs.outlineVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NavCell(tab: NavTab, on: Boolean, inline: Boolean, modifier: Modifier, onClick: () -> Unit, onLongPress: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val pill by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainer, tween(Kit.FAST), label = "tujuan")
    val fg = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant
    val click = Modifier.combinedClickable(
        role = Role.Tab, onClick = onClick, onLongClick = if (tab == NavTab.AI) onLongPress else null,
        onLongClickLabel = if (tab == NavTab.AI) "Pilih Chat, Agent, atau Model" else null,
    ).semantics { selected = on; contentDescription = tab.label }
    if (inline) Box(modifier.fillMaxHeight().clip(Kit.controlShape).then(click), contentAlignment = Alignment.Center) {
        Row(Modifier.clip(Kit.pillShape).background(pill).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(navIcon(tab), null, tint = fg, modifier = Modifier.size(20.dp))
            if (on) Text(tab.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = fg,
                         maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else Column(modifier.heightIn(min = Kit.touch).clip(Kit.controlShape).then(click).padding(vertical = 6.dp),
                  horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.clip(Kit.pillShape).background(pill).padding(horizontal = 18.dp, vertical = 4.dp)) {
            Icon(navIcon(tab), null, tint = fg, modifier = Modifier.size(22.dp))
        }
        Text(tab.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
             fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) cs.onSurface else cs.onSurfaceVariant,
             modifier = Modifier.padding(top = 2.dp))
    }
}
