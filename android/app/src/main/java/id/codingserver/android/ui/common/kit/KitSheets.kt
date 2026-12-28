package id.codingserver.android.ui.common.kit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Satu aksi untuk bilah atas ([AppTopBar]/[ShellBar]) dan panel aksi ([ActionSheet]).
 * [pinned] = tampil sebagai ikon di bilah atas (paling banyak dua, sisanya masuk "Lainnya").
 */
data class KitAction(
    val label: String, val icon: ImageVector, val supporting: String? = null, val pinned: Boolean = false,
    val danger: Boolean = false, val enabled: Boolean = true, val badge: Int = 0, val onClick: () -> Unit,
)

/** Pembagian aksi: ikon yang terlihat dan isi panel "Lainnya" (fungsi murni; diuji di KitTest). */
object ActionSplit {
    const val MAX_VISIBLE = 2

    fun split(actions: List<KitAction>): Pair<List<KitAction>, List<KitAction>> {
        val visible = actions.filter { it.pinned }.take(MAX_VISIBLE)
        val rest = actions.filter { it !in visible }
        // Satu aksi sisa yang tidak berbahaya tidak perlu disembunyikan di balik panel.
        if (rest.size == 1 && visible.size < MAX_VISIBLE && !rest[0].danger) return visible + rest to emptyList()
        return visible to rest
    }

    /** Aksi biasa dulu, aksi berbahaya di bawah garis pemisah. */
    fun sections(actions: List<KitAction>): Pair<List<KitAction>, List<KitAction>> = actions.partition { !it.danger }
}

/**
 * Dasar semua panel bawah. [content] menerima fungsi tutup: panggil `close { … }` agar panel turun dulu,
 * baru aksinya dijalankan.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KitSheet(onDismiss: () -> Unit, title: String? = null, supporting: String? = null, scroll: Boolean = true,
             content: @Composable ColumnScope.(close: (() -> Unit) -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close(after: () -> Unit) {
        scope.launch { state.hide() }.invokeOnCompletion { onDismiss(); after() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, shape = Kit.sheetShape,
                     containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().imePadding().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                   .padding(bottom = Kit.m)) {
            if (title != null) Column(Modifier.padding(start = Kit.xl, end = Kit.xl, bottom = Kit.s)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                     maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodyMedium,
                                             color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content(::close)
        }
    }
}

/** Pengganti menu tarik-turun: aksi berlabel dengan ikon, aksi berbahaya terpisah di bawah. */
@Composable
fun ActionSheet(title: String, actions: List<KitAction>, onDismiss: () -> Unit, supporting: String? = null) {
    KitSheet(onDismiss, title, supporting) { close ->
        val (normal, danger) = ActionSplit.sections(actions)
        @Composable
        fun row(a: KitAction) = ListRow(
            a.label + if (a.badge > 0) " (${a.badge})" else "", Modifier.padding(horizontal = Kit.s), supporting = a.supporting,
            leading = { Icon(a.icon, null, tint = if (a.danger) dangerText() else MaterialTheme.colorScheme.onSurfaceVariant,
                             modifier = Modifier.size(24.dp)) },
            enabled = a.enabled, danger = a.danger, onClick = { close(a.onClick) },
        )
        normal.forEach { row(it) }
        if (normal.isNotEmpty() && danger.isNotEmpty())
            HorizontalDivider(Modifier.padding(horizontal = Kit.xl, vertical = Kit.xs), color = MaterialTheme.colorScheme.outlineVariant)
        danger.forEach { row(it) }
    }
}

data class Choice<T>(val value: T, val label: String, val supporting: String? = null)

/** Pilih satu dari banyak pilihan; langsung diterapkan saat diketuk. */
@Composable
fun <T> ChoiceSheet(title: String, options: List<Choice<T>>, selected: T?, onPick: (T) -> Unit, onDismiss: () -> Unit) {
    KitSheet(onDismiss, title) { close ->
        options.forEach { o ->
            ListRow(o.label, Modifier.padding(horizontal = Kit.s), supporting = o.supporting, onClick = { close { onPick(o.value) } },
                    trailing = if (o.value == selected) ({ Icon(Icons.Default.Check, "Dipilih", tint = accentText(),
                                                                modifier = Modifier.padding(end = Kit.s)) }) else null)
        }
    }
}

/** Minta kepastian sebelum aksi yang sulit dibatalkan. [confirmText] menyebut aksinya ("Hapus proyek"), bukan "Ya". */
@Composable
fun ConfirmSheet(title: String, message: String, confirmText: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
                 danger: Boolean = true) {
    KitSheet(onDismiss, title, message) { close ->
        ButtonRow(Modifier.padding(horizontal = Kit.xl, vertical = Kit.m)) {
            SecondaryButton("Batal", { close {} }, Modifier.weight(1f))
            PrimaryButton(confirmText, { close(onConfirm) }, Modifier.weight(1f), danger = danger)
        }
    }
}

/** Isian satu kolom (nama file, URL, pesan). */
@Composable
fun InputSheet(title: String, label: String, confirmText: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit,
               initial: String = "", supporting: String? = null, placeholder: String? = null, password: Boolean = false,
               validate: (String) -> String? = { null }) {
    var text by remember { mutableStateOf(initial) }
    val problem = if (text.isBlank()) null else validate(text.trim())
    val ok = text.isNotBlank() && problem == null
    KitSheet(onDismiss, title, supporting) { close ->
        OutlinedTextField(
            text, { text = it }, label = { Text(label) }, singleLine = true, isError = problem != null,
            placeholder = placeholder?.let { { Text(it) } }, supportingText = problem?.let { { Text(it) } }, shape = Kit.controlShape,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ok) close { onConfirm(text.trim()) } }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Kit.xl),
        )
        ButtonRow(Modifier.padding(horizontal = Kit.xl, vertical = Kit.m)) {
            SecondaryButton("Batal", { close {} }, Modifier.weight(1f))
            PrimaryButton(confirmText, { close { onConfirm(text.trim()) } }, Modifier.weight(1f), enabled = ok)
        }
    }
}
