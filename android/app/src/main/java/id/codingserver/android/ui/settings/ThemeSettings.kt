package id.codingserver.android.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.kit.ChoiceChips
import id.codingserver.android.ui.common.kit.FieldLabel
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.common.kit.ToggleRow
import id.codingserver.android.ui.home.MenuIconPreview
import id.codingserver.android.ui.theme.AccentPalette
import id.codingserver.android.ui.theme.BackgroundTone
import id.codingserver.android.ui.theme.MenuIconStyle
import id.codingserver.android.ui.theme.ThemeMode
import id.codingserver.android.ui.theme.colorSchemeFor
import id.codingserver.android.ui.theme.isAppDark

/** Pengaturan › Tampilan: mode terang/gelap, warna aksen & latar, AMOLED, warna ikon menu. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeSettingsCard(vm: AppViewModel) {
    val theme by vm.appTheme.collectAsState()
    val dark = isAppDark(theme)
    ThemePreview()
    SectionCard("Mode", padded = false) {
        ChoiceChips(ThemeMode.entries, theme.mode, { vm.setAppTheme(theme.copy(mode = it)) }, Modifier.padding(horizontal = Kit.inset, vertical = Kit.xs)) {
            Text(it.label)
        }
        ToggleRow("Hitam pekat (AMOLED)", theme.amoled, { vm.setAppTheme(theme.copy(amoled = it)) }, enabled = dark,
                  supporting = "Latar hitam murni di mode gelap, lebih hemat baterai")
    }
    SectionCard("Warna") {
        FieldLabel("Warna tema", if (AccentPalette.dynamicSupported) null else "\"Dinamis\" (warna wallpaper) butuh Android 12 ke atas")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Kit.xs), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            AccentPalette.entries.forEach { p ->
                val enabled = p != AccentPalette.DYNAMIC || AccentPalette.dynamicSupported
                AccentSwatch(p, dark, selected = theme.accent == p, enabled = enabled) { vm.setAppTheme(theme.copy(accent = p)) }
            }
        }
        FieldLabel("Warna latar", "Berlaku di mode terang maupun gelap")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Kit.xs), verticalArrangement = Arrangement.spacedBy(Kit.s)) {
            BackgroundTone.entries.forEach { t ->
                BackgroundSwatch(t, theme.accent, dark, selected = theme.background == t) { vm.setAppTheme(theme.copy(background = t)) }
            }
        }
    }
    SectionCard("Ikon menu", supporting = "Warna tetap per kelompok, atau mengikuti warna tema") {
        MenuIconPreview()
        ChoiceChips(MenuIconStyle.entries, theme.menuIcons, { vm.setAppTheme(theme.copy(menuIcons = it)) }) { Text(it.label) }
    }
}

@Composable
private fun AccentSwatch(p: AccentPalette, dark: Boolean, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val primary = if (dark) p.darkPrimary else p.lightPrimary
    val fill = if (p == AccentPalette.DYNAMIC)
        Brush.sweepGradient(listOf(Color(0xFFEF5350), Color(0xFFFFCA28), Color(0xFF66BB6A), Color(0xFF42A5F5), Color(0xFFAB47BC), Color(0xFFEF5350)))
    else Brush.linearGradient(listOf(primary, if (dark) p.darkSecondary else p.lightSecondary))
    Column(
        Modifier.width(72.dp).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = "Warna ${p.label}" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(fill)
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Default.Check, null, tint = if (p == AccentPalette.DYNAMIC) Color.White else contrastOn(primary))
        }
        Text(p.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 1)
    }
}

private fun contrastOn(c: Color) = if (0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue > 0.5f) Color(0xFF111111) else Color.White

/** Contoh kecil tampilan dengan tema saat ini: latar, kartu, teks, dan tombol aksen. */
@Composable
private fun ThemePreview() {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.background)
        .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp)).padding(10.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Contoh kartu", color = cs.onSurface, style = MaterialTheme.typography.titleSmall)
            Text("Teks biasa di atas warna latar pilihanmu.", color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(cs.primary).padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text("Tombol", color = cs.onPrimary, style = MaterialTheme.typography.labelMedium)
                }
                Box(Modifier.clip(RoundedCornerShape(50)).background(cs.secondaryContainer).padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text("Chip", color = cs.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun BackgroundSwatch(t: BackgroundTone, accent: AccentPalette, dark: Boolean, selected: Boolean, onClick: () -> Unit) {
    val s = colorSchemeFor(if (accent == AccentPalette.DYNAMIC) AccentPalette.BLUE else accent, dark, amoled = false, background = t)
    Column(
        Modifier.width(80.dp).clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = "Latar ${t.label}" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(width = 52.dp, height = 40.dp).clip(RoundedCornerShape(10.dp)).background(s.background)
                .border(if (selected) 3.dp else 1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(width = 34.dp, height = 22.dp).clip(RoundedCornerShape(6.dp)).background(s.surfaceContainerHighest),
                contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = s.primary)
            }
        }
        Text(t.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, maxLines = 1)
    }
}
