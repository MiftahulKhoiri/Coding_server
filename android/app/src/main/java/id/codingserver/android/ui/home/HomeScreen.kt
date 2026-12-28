package id.codingserver.android.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.BuildConfig
import id.codingserver.android.data.api.Resources
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.UserAvatar
import id.codingserver.android.ui.common.kit.EmptyState
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.PollEffect
import id.codingserver.android.ui.common.kit.SearchField
import id.codingserver.android.ui.common.kit.SectionLabel
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.common.kit.Tone
import id.codingserver.android.ui.settings.SettingsPage

/** Keadaan sambungan server dalam kata (dipakai beranda, panel cepat, ringkasan). */
fun serverState(online: Boolean?): Pair<String, Tone> = when (online) {
    true -> "Terhubung" to Tone.OK
    false -> "Terputus" to Tone.ERROR
    null -> "Menyambung…" to Tone.NEUTRAL
}

/** Beban server sebaris: "CPU 12%, RAM 41%, 48 °C". */
fun loadLine(r: Resources): String = listOfNotNull("CPU ${r.cpu.percent.toInt()}%", "RAM ${r.memory.percent.toInt()}%",
    r.temperature_c?.let { "${it.toInt()} °C" }).joinToString(", ")

/**
 * Beranda gaya launcher: sapaan & keadaan server, kartu Lanjutkan, proses yang berjalan, cari, grid ikon per
 * kelompok, dan panel cepat (tarik kepala layar ke bawah / tombol ▼). Back di beranda → [onExit].
 */
@Composable
fun HomeScreen(vm: AppViewModel, onOpen: (String) -> Unit, onExit: () -> Unit, modifier: Modifier = Modifier) {
    val user by vm.user.collectAsState()
    val perms = user?.permissions.orEmpty()
    var query by rememberSaveable { mutableStateOf("") }
    var panelOpen by rememberSaveable { mutableStateOf(false) }

    BackHandler { if (panelOpen) panelOpen = false else if (query.isNotEmpty()) query = "" else onExit() }

    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            HomeHeader(vm, onOpen, onPanel = { panelOpen = true })
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Kit.gutter),
                verticalArrangement = Arrangement.spacedBy(Kit.m),
            ) {
                // Selama mencari, hanya hasil pencarian yang tampil.
                if (query.isBlank()) {
                    ContinueCard(vm, onOpen)
                    RunningStrip(vm, onOpen, onAll = { panelOpen = true })
                }
                SearchField(query, { query = it }, "Cari menu")

                val items = HomeMenu.search(HomeMenu.visible(perms), query)
                val showExit = HomeMenu.EXIT_LABEL.contains(query.trim(), ignoreCase = true)
                val groups = HomeMenu.grouped(items).toMutableList()
                if (showExit && groups.none { it.first == MenuGroup.SYSTEM }) groups += MenuGroup.SYSTEM to emptyList()
                if (groups.isEmpty()) EmptyState(Icons.Default.Search, "Tidak ada menu bernama \"${query.trim()}\".",
                                                 actionLabel = "Hapus pencarian", onAction = { query = "" })
                groups.forEach { (g, list) ->
                    MenuSection(g, list.map { Tile(it.label, menuIcon(it.route)) { onOpen(it.route) } } +
                        if (g == MenuGroup.SYSTEM && showExit) listOf(Tile("Keluar", Icons.AutoMirrored.Filled.ExitToApp, onExit)) else emptyList())
                }
                Text("Versi ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                     style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                     textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = Kit.m))
            }
        }

        // ---- panel cepat (turun dari atas, seperti Quick Settings) ----
        AnimatedVisibility(panelOpen, enter = fadeIn(tween(Kit.NORMAL)), exit = fadeOut(tween(Kit.NORMAL))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Tutup panel") { panelOpen = false })
        }
        AnimatedVisibility(panelOpen, enter = slideInVertically(tween(Kit.NORMAL)) { -it } + fadeIn(tween(Kit.NORMAL)),
                           exit = slideOutVertically(tween(Kit.NORMAL)) { -it } + fadeOut(tween(Kit.NORMAL))) {
            QuickPanel(vm, onOpen = { r -> panelOpen = false; onOpen(r) }, onClose = { panelOpen = false })
        }
    }
}

/** Sapaan, keadaan server, tombol panel cepat, foto profil. Ditarik ke bawah = buka panel cepat. */
@Composable
private fun HomeHeader(vm: AppViewModel, onOpen: (String) -> Unit, onPanel: () -> Unit) {
    val client by vm.client.collectAsState()
    val user by vm.user.collectAsState()
    val online by vm.online.collectAsState()
    var res by remember { mutableStateOf<Resources?>(null) }
    PollEffect(client, everyMs = 10_000) { client?.let { c -> res = apiCall { c.api.resources() }.getOrNull() } }
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(onDragStart = { total = 0f }) { change, dy ->
                    total += dy
                    if (total > threshold) { onPanel(); total = 0f }
                    change.consume()
                }
            }
            .padding(start = Kit.gutter, end = Kit.s, top = Kit.m, bottom = Kit.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Halo, ${user?.shownName ?: user?.username ?: "…"}", style = MaterialTheme.typography.headlineSmall,
                 fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Ketuk: rincian server; saat terputus langsung ke daftar server.
            Row(
                Modifier.clip(Kit.wellShape).clickable(role = Role.Button) { onOpen(if (online == false) "servers" else "dashboard") }
                    .heightIn(min = 40.dp).padding(end = Kit.s),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Kit.s),
            ) {
                val name = client?.server?.name ?: "Server"
                val (state, tone) = serverState(online)
                StatusPill(if (online == true) name else "$name ${state.lowercase()}", tone, Modifier.weight(1f, fill = false))
                res?.takeIf { online == true }?.let {
                    Text(loadLine(it), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1,
                         overflow = TextOverflow.Ellipsis)
                }
            }
        }
        IconButton(onPanel) { Icon(Icons.Default.KeyboardArrowDown, "Buka panel cepat") }
        IconButton({ onOpen("settings"); vm.selectSettingsPage(SettingsPage.ACCOUNT.key) }) {
            Box(Modifier.clip(CircleShape)) { UserAvatar(client, user, 40.dp) }
        }
    }
}

private data class Tile(val label: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
private fun MenuSection(group: MenuGroup, tiles: List<Tile>) {
    val colors = iconColors(group)
    Column {
        SectionLabel(group.title)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // 4 kolom di HP; layar lebar memuat lebih banyak tanpa meregangkan ikon.
            val columns = (maxWidth / 96.dp).toInt().coerceIn(4, 10)
            Column {
                tiles.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { t ->
                            Column(
                                Modifier.weight(1f).clip(Kit.controlShape).clickable(role = Role.Button, onClick = t.onClick).padding(vertical = Kit.s),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                MenuSquircle(t.icon, colors, 54.dp)
                                Text(t.label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1,
                                     overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
