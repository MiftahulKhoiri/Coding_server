package id.codingserver.android.ui.common.kit

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.codingserver.android.ui.common.InfoButton
import id.codingserver.android.ui.home.MenuGroup
import id.codingserver.android.ui.home.MenuSquircle
import id.codingserver.android.ui.home.iconColors

/** Judul kelompok di luar kartu (mis. nama kelompok menu, "Terakhir dibuka"). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = Kit.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
             modifier = Modifier.weight(1f).padding(vertical = Kit.xs).semantics { heading() })
        if (action != null) KitTextButton(action, onAction)
    }
}

/**
 * Kartu bagian. [padded] = false bila isinya [ListRow]/[ToggleRow] (baris punya jarak sendiri dan area sentuh
 * selebar kartu). [status] = keadaan di kanan judul; [action] = tombol di kanan judul ([KitTextButton]).
 */
@Composable
fun SectionCard(
    title: String? = null, modifier: Modifier = Modifier, info: String? = null, supporting: String? = null,
    padded: Boolean = true, onClick: (() -> Unit)? = null, status: Pair<String, Tone>? = null,
    action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val body: @Composable () -> Unit = {
        // Tombol di judul setinggi 48dp: jarak atas dikurangi supaya judul tetap sebaris dengan kartu lain.
        val top = if (title == null) (if (padded) Kit.m else Kit.xs) else if (action != null) 2.dp else Kit.m
        Column(Modifier.fillMaxWidth().padding(top = top, bottom = if (padded) 14.dp else Kit.xs)) {
            if (title != null) Row(
                Modifier.fillMaxWidth().heightIn(min = 32.dp)
                    .padding(start = Kit.inset, end = if (action != null) Kit.xs else Kit.inset),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                             modifier = Modifier.weight(1f, fill = false).semantics { heading() })
                        if (info != null) InfoButton(title, info)
                    }
                    if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall,
                                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (status != null) StatusPill(status.first, status.second, Modifier.padding(end = if (action != null) Kit.s else 0.dp))
                action?.invoke()
            }
            Column(
                if (padded) Modifier.fillMaxWidth().padding(start = Kit.inset, end = Kit.inset, top = if (title == null || action != null) 0.dp else Kit.s)
                else Modifier.fillMaxWidth(),
                verticalArrangement = if (padded) Arrangement.spacedBy(Kit.s) else Arrangement.Top,
                content = content,
            )
        }
    }
    val m = modifier.fillMaxWidth()
    val color = MaterialTheme.colorScheme.surfaceContainer
    if (onClick != null) Surface(onClick = onClick, modifier = m, shape = Kit.cardShape, color = color, content = body)
    else Surface(modifier = m, shape = Kit.cardShape, color = color, content = body)
}

/**
 * Satu baris daftar: ikon di awal, judul, teks pendukung, isi akhir. Pakai untuk semua daftar yang bisa diketuk.
 * [trailing] kosong + [chevron] = panah masuk ke halaman lain.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(
    title: String, modifier: Modifier = Modifier, supporting: String? = null, leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null, chevron: Boolean = false, enabled: Boolean = true, danger: Boolean = false,
    titleLines: Int = 2, supportingLines: Int = 2, onLongClick: (() -> Unit)? = null, onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val click = if (onClick != null || onLongClick != null)
        Modifier.combinedClickable(enabled = enabled, role = Role.Button, onLongClick = onLongClick) { onClick?.invoke() }
    else Modifier
    Row(
        modifier.fillMaxWidth().then(click).heightIn(min = 56.dp).alpha(if (enabled) 1f else 0.45f)
            .padding(start = Kit.inset, end = if (trailing != null) Kit.s else Kit.inset, top = Kit.s, bottom = Kit.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Kit.m),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (danger) dangerText() else cs.onSurface,
                 maxLines = titleLines, overflow = TextOverflow.Ellipsis)
            if (!supporting.isNullOrBlank()) Text(supporting, style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant, maxLines = supportingLines, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing()
        else if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** Baris sakelar: seluruh baris bisa diketuk. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier,
              supporting: String? = null, info: String? = null, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp).padding(horizontal = Kit.inset, vertical = Kit.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.45f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!supporting.isNullOrBlank()) Text(supporting, style = MaterialTheme.typography.bodySmall,
                                                  color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (info != null) InfoButton(title, info)
        Switch(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(start = Kit.m))
    }
}

/** Pilihan pendek yang semuanya terlihat (2–8 pilihan). Lebih banyak → [ChoiceSheet]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceChips(options: List<T>, selected: T, onPick: (T) -> Unit, modifier: Modifier = Modifier,
                    label: @Composable (T) -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Kit.s)) {
        options.forEach { o ->
            FilterChip(o == selected, { onPick(o) }, label = { label(o) }, shape = Kit.wellShape)
        }
    }
}

/** Nama pengaturan di atas pilihannya, di dalam kartu ber-[SectionCard] padded. */
@Composable
fun FieldLabel(text: String, supporting: String? = null) {
    Column(Modifier.padding(top = Kit.xs)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall,
                                     color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Kotak ikon membulat berwarna kelompok menu (ikut sakelar Warna-warni / Ikut tema). */
@Composable
fun IconTile(icon: ImageVector, group: MenuGroup, size: Dp = Kit.tile) = MenuSquircle(icon, iconColors(group), size)

/** Kotak ikon membulat berwarna status. */
@Composable
fun IconTile(icon: ImageVector, tone: Tone, size: Dp = Kit.tile) {
    val c = toneColors(tone)
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3)).background(c.bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = c.fg, modifier = Modifier.size(size * 0.5f))
    }
}

/** Singkatan bahasa pemrograman seperti nama berkasnya: python → "py", kosong → null (pakai ikon folder). */
fun langMark(language: String): String? = when (language.lowercase()) {
    "" -> null
    "python" -> "py"; "javascript" -> "js"; "typescript" -> "ts"; "rust" -> "rs"; "csharp" -> "c#"; "cpp" -> "c++"
    "kotlin" -> "kt"; "ruby" -> "rb"; "perl" -> "pl"; "shell", "bash" -> "sh"; "markdown" -> "md"
    else -> language.lowercase().take(4)
}

/** Nama bahasa untuk dibaca: cpp → "C++". */
fun langName(language: String): String = when (language.lowercase()) {
    "" -> "Tanpa bahasa"
    "javascript" -> "JavaScript"; "typescript" -> "TypeScript"; "cpp" -> "C++"; "csharp" -> "C#"
    "php" -> "PHP"; "sql" -> "SQL"
    else -> language.replaceFirstChar { it.uppercase() }
}

/** Kotak bertulisan singkatan bahasa, untuk proyek & file. */
@Composable
fun LangTile(language: String, fallback: ImageVector, size: Dp = Kit.tile, group: MenuGroup = MenuGroup.WORKSPACE) {
    val mark = langMark(language)
    if (mark == null) { IconTile(fallback, group, size); return }
    val c = iconColors(group)
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3)).background(c.bg), contentAlignment = Alignment.Center) {
        // Ukuran mengikuti kotak (bukan skala teks) supaya tidak terpotong pada teks "Sangat besar".
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        Text(mark, color = c.fg, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, maxLines = 1,
             fontSize = ((if (mark.length > 3) size.value * 0.28f else size.value * 0.36f) / scale).sp)
    }
}

/** Status pendek: "Terhubung", "Gagal", "3 berjalan". */
@Composable
fun StatusPill(text: String, tone: Tone, modifier: Modifier = Modifier, dot: Boolean = true) {
    val c = toneColors(tone)
    Row(modifier.clip(Kit.pillShape).background(c.bg).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot) Box(Modifier.size(7.dp).clip(CircleShape).background(c.fg))
        Text(text, style = MaterialTheme.typography.labelMedium, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Pemberitahuan tipis selebar layar (offline, pembaruan). */
@Composable
fun NoticeBar(text: String, tone: Tone, modifier: Modifier = Modifier, actionLabel: String? = null, onClick: (() -> Unit)? = null) {
    val c = toneColors(tone)
    Row(
        modifier.fillMaxWidth().background(c.bg)
            .then(if (onClick != null) Modifier.combinedClickableCompat(onClick).heightIn(min = Kit.touch) else Modifier.heightIn(min = 32.dp))
            .padding(horizontal = Kit.gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = c.fg, modifier = Modifier.weight(1f))
        if (actionLabel != null) Text(actionLabel, style = MaterialTheme.typography.labelLarge, color = c.fg,
                                      modifier = Modifier.padding(start = Kit.m))
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(role = Role.Button, onClick = onClick)

/** Pemakaian sumber daya. Warna berubah di 70% (kuning) dan 90% (merah). */
fun usageTone(percent: Double): Tone = when {
    percent >= 90 -> Tone.ERROR
    percent >= 70 -> Tone.WARN
    else -> Tone.ACCENT
}

@Composable
fun Meter(label: String, percent: Double, detail: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { (percent / 100.0).toFloat().coerceIn(0f, 1f) }, color = toneColors(usageTone(percent)).fg,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, strokeCap = StrokeCap.Round, gapSize = 0.dp,
            drawStopIndicator = {}, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(6.dp),
        )
    }
}

/** Pasangan nama–nilai (rincian). Nilai boleh membungkus baris. */
@Composable
fun DetailLine(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Kit.m)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
             modifier = Modifier.weight(0.36f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.64f))
    }
}
