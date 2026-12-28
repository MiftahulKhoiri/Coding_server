package id.codingserver.android.ui.common.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

@Composable
private fun RowScope.ButtonBody(text: String, icon: ImageVector?, busy: Boolean) {
    if (busy) CircularProgressIndicator(Modifier.padding(end = Kit.s).size(18.dp), strokeWidth = 2.dp,
                                        color = androidx.compose.material3.LocalContentColor.current)
    else if (icon != null) Icon(icon, null, Modifier.padding(end = Kit.s).size(18.dp))
    Text(text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Aksi utama layar atau panel. Paling banyak satu per kelompok. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null,
                  enabled: Boolean = true, busy: Boolean = false, danger: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Button(onClick, modifier.heightIn(min = Kit.touch), enabled = enabled && !busy, shape = Kit.controlShape,
           contentPadding = ButtonPadding,
           colors = if (danger) ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError)
                    else ButtonDefaults.buttonColors()) { ButtonBody(text, icon, busy) }
}

/** Aksi pendamping. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null,
                    enabled: Boolean = true, busy: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    FilledTonalButton(onClick, modifier.heightIn(min = Kit.touch), enabled = enabled && !busy, shape = Kit.controlShape,
        contentPadding = ButtonPadding,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = cs.surfaceContainerHighest, contentColor = cs.onSurface),
    ) { ButtonBody(text, icon, busy) }
}

/** Aksi ringan di judul kartu atau akhir baris. */
@Composable
fun KitTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false) {
    TextButton(onClick, modifier.heightIn(min = Kit.touch), enabled = enabled, shape = Kit.controlShape,
        contentPadding = PaddingValues(horizontal = Kit.m),
        colors = ButtonDefaults.textButtonColors(contentColor = if (danger) dangerText() else accentText())) {
        Text(text, maxLines = 1)
    }
}

/** Tombol ikon di atas teks; dipakai berjajar (2–4) untuk aksi yang setara. Tetap muat pada teks besar. */
@Composable
fun TileButton(text: String, icon: ImageVector, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true,
               onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val fg = if (primary) cs.onPrimary else cs.onSurface
    androidx.compose.material3.Surface(onClick, modifier.heightIn(min = 60.dp).alpha(if (enabled) 1f else 0.5f), enabled = enabled,
        shape = Kit.controlShape, color = if (primary) cs.primary else cs.surfaceContainerHigh, contentColor = fg) {
        Column(Modifier.padding(horizontal = Kit.xs, vertical = Kit.s), horizontalAlignment = Alignment.CenterHorizontally,
               verticalArrangement = Arrangement.Center) {
            Icon(icon, null, Modifier.size(22.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                 modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** Dua tombol sama lebar. Tombol utama di kanan (dekat ibu jari). */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Kit.s),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/** Kolom cari. Tombol hapus muncul saat terisi; Enter menutup keyboard. */
@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = { if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Default.Clear, "Hapus pencarian") } },
        shape = Kit.controlShape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = cs.surfaceContainer, focusedContainerColor = cs.surfaceContainer,
            unfocusedBorderColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Pindah antar 2–4 bagian dalam satu layar. Lebih dari 4 → daftar atau tab yang bisa digeser. */
@Composable
fun SegmentedTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(Kit.touch).selectableGroup().padding(vertical = 3.dp)
            .clip(Kit.controlShape).background(cs.surfaceContainerHigh).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, tween(Kit.FAST), label = "segmen")
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(bg)
                    .selectable(on, role = Role.Tab) { onSelect(i) }.padding(horizontal = Kit.xs),
                contentAlignment = Alignment.Center,
            ) {
                Text(o, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                     fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                     color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant)
            }
        }
    }
}
