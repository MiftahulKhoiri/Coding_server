package id.codingserver.android.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import id.codingserver.android.BuildConfig
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.UserAvatar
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

/**
 * Beranda gaya launcher: header sapaan, kartu status server, cari menu, grid ikon per kelompok, dock pintasan,
 * dan panel cepat (tarik header ke bawah / tombol ▼). Back di beranda → [onExit] (dialog keluar).
 */
@Composable
fun HomeScreen(vm: AppViewModel, onOpen: (String) -> Unit, onExit: () -> Unit, modifier: Modifier = Modifier) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    val online by vm.online.collectAsState()
    val project by vm.project.collectAsState()
    val perms = user?.permissions.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var panelOpen by rememberSaveable { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    BackHandler { if (panelOpen) panelOpen = false else onExit() }

    Box(modifier.fillMaxSize().background(cs.background)) {
        Column(Modifier.fillMaxSize()) {
            // ---- header (gesture tarik ke bawah membuka panel cepat; tidak bentrok dengan scroll grid) ----
            val threshold = with(LocalDensity.current) { 48.dp.toPx() }
            Row(
                Modifier.fillMaxWidth()
                    .pointerInput(Unit) {
                        var total = 0f
                        detectVerticalDragGestures(onDragStart = { total = 0f }) { change, dy ->
                            total += dy
                            if (total > threshold) { panelOpen = true; total = 0f }
                            change.consume()
                        }
                    }
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("CODING_SERVER", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                         letterSpacing = MaterialTheme.typography.labelSmall.letterSpacing * 1.5f)
                    Text("Halo, ${user?.shownName ?: user?.username ?: "…"}", style = MaterialTheme.typography.headlineSmall,
                         fontWeight = FontWeight.SemiBold, color = cs.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("@${user?.username ?: "-"} · ${user?.role ?: "-"}", style = MaterialTheme.typography.labelSmall,
                         color = cs.onSurfaceVariant, maxLines = 1)
                }
                IconButton(onClick = { panelOpen = true }) { Icon(Icons.Default.KeyboardArrowDown, "Buka panel cepat") }
                Box(Modifier.clip(CircleShape).clickable { onOpen("settings") }) { UserAvatar(client, user, 44.dp) }
            }

            // ---- isi yang bisa di-scroll ----
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ServerStatusCard(
                    name = client?.server?.name ?: "-", address = client?.baseUrl.orEmpty(), online = online,
                    projectName = project?.name, onClick = { onOpen("servers") },
                )
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    placeholder = { Text("Cari menu…") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, "Hapus pencarian") } },
                    shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = cs.surfaceContainer, focusedContainerColor = cs.surfaceContainer,
                        unfocusedBorderColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                val items = HomeMenu.search(HomeMenu.visible(perms), query)
                val showExit = HomeMenu.EXIT_LABEL.contains(query.trim(), ignoreCase = true)
                val groups = HomeMenu.grouped(items).toMutableList()
                if (showExit && groups.none { it.first == MenuGroup.SYSTEM }) groups += MenuGroup.SYSTEM to emptyList()
                if (groups.isEmpty()) Text("Tidak ada menu yang cocok dengan \"${query.trim()}\".",
                                           color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                                           modifier = Modifier.padding(8.dp))
                groups.forEach { (g, list) ->
                    val tiles = list.map { Tile(it.label, menuIcon(it.route)) { onOpen(it.route) } } +
                        if (g == MenuGroup.SYSTEM && showExit) listOf(Tile(HomeMenu.EXIT_LABEL, Icons.AutoMirrored.Filled.ExitToApp, onExit))
                        else emptyList()
                    MenuSection(g, tiles)
                }
                Text("Aplikasi v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                     style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                     textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            }

            // ---- dock bawah ----
            val dock = HomeMenu.dock(perms)
            if (dock.isNotEmpty()) Surface(
                shape = RoundedCornerShape(28.dp), color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(Modifier.padding(vertical = 10.dp, horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    dock.forEach { d ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { onOpen(d.route) }.padding(vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            MenuSquircle(menuIcon(d.route), iconColors(d.group), 48.dp)
                            Text(d.label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                                 maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }

        // ---- panel cepat (turun dari atas, seperti Quick Settings) ----
        AnimatedVisibility(panelOpen, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { panelOpen = false })
        }
        AnimatedVisibility(panelOpen, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            QuickPanel(vm, onOpen = { r -> panelOpen = false; onOpen(r) }, onClose = { panelOpen = false })
        }
    }
}

private data class Tile(val label: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
private fun MenuSection(group: MenuGroup, tiles: List<Tile>) {
    val colors = iconColors(group)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(group.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
             color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
        tiles.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { t ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = t.onClick)
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        MenuSquircle(t.icon, colors)
                        Text(t.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onBackground,
                             textAlign = TextAlign.Center, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
                             modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp))
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Warna chip status server (hijau ONLINE / merah OFFLINE / abu-abu menghubungkan). */
internal fun statusColor(online: Boolean?): Color = when (online) {
    true -> Color(0xFF34A853)
    false -> Color(0xFFE53935)
    null -> Color(0xFF8A8F98)
}

@Composable
private fun ServerStatusCard(name: String, address: String, online: Boolean?, projectName: String?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sys = iconColors(MenuGroup.SYSTEM)
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            MenuSquircle(Icons.Default.Dns, sys, 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                val state = when (online) { true -> "terhubung"; false -> "offline"; null -> "menghubungkan…" }
                Text("$name · $state", style = MaterialTheme.typography.titleSmall, color = cs.onSurface,
                     maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Proyek: ${projectName ?: "-"} · $address", style = MaterialTheme.typography.bodySmall,
                     color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val c = statusColor(online)
            Box(Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(c))
                    Spacer(Modifier.width(6.dp))
                    Text(when (online) { true -> "ONLINE"; false -> "OFFLINE"; null -> "…" },
                         style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = c)
                }
            }
        }
    }
}

/** Pratinjau kecil ikon menu (dipakai di Pengaturan › Tampilan). */
@Composable
fun MenuIconPreview(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(MenuGroup.WORKSPACE to "editor", MenuGroup.DEVELOPMENT to "terminal", MenuGroup.AI to "ai_chat",
               MenuGroup.TOOLS to "git", MenuGroup.SYSTEM to "settings").forEach { (g, r) ->
            MenuSquircle(menuIcon(r), iconColors(g), 40.dp)
        }
    }
}
