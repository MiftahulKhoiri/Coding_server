package id.codingserver.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import id.codingserver.android.ui.theme.LocalMenuIconStyle

/** Ikon Material untuk tiap rute menu (sama dengan ikon menu samping versi lama). */
fun menuIcon(route: String): ImageVector = when (route) {
    "dashboard" -> Icons.Default.Dashboard
    "projects" -> Icons.Default.Folder
    "explorer" -> Icons.Default.FolderOpen
    "editor" -> Icons.Default.Code
    "terminal" -> Icons.Default.Terminal
    "output" -> Icons.AutoMirrored.Filled.Article
    "tests" -> Icons.Default.Science
    "ai_chat" -> Icons.Default.SmartToy
    "agent" -> Icons.Default.AutoFixHigh
    "ai_models" -> Icons.Default.Psychology
    "git" -> Icons.Default.AccountTree
    "database" -> Icons.Default.Storage
    "http" -> Icons.Default.Http
    "monitor" -> Icons.Default.Monitor
    "servers" -> Icons.Default.Dns
    "settings" -> Icons.Default.Settings
    else -> Icons.Default.Apps
}

/** true bila tema aktif gelap (dibaca dari warna latar skema, jadi ikut mode Sistem/AMOLED). */
@Composable
fun isDarkScheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Warna ikon kelompok sesuai pilihan Pengaturan › Tampilan › Warna ikon menu (berubah live). */
@Composable
fun iconColors(group: MenuGroup): IconColors {
    val cs = MaterialTheme.colorScheme
    return MenuColors.forGroup(group, LocalMenuIconStyle.current, isDarkScheme(), cs.primary, cs.surface)
}

/** Kotak ikon membulat (squircle) berwarna kelompok. */
@Composable
fun MenuSquircle(icon: ImageVector, colors: IconColors, size: Dp = 60.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size / 3)).background(colors.bg),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = colors.fg, modifier = Modifier.size(size * 0.46f)) }
}

/** Pratinjau kecil ikon menu (dipakai di Pengaturan › Tampilan). */
@Composable
fun MenuIconPreview(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(MenuGroup.WORKSPACE to "editor", MenuGroup.DEVELOPMENT to "terminal", MenuGroup.AI to "ai_chat",
               MenuGroup.TOOLS to "database", MenuGroup.SYSTEM to "settings").forEach { (g, r) ->
            MenuSquircle(menuIcon(r), iconColors(g), 40.dp)
        }
    }
}
