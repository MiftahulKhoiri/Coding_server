package id.codingserver.android.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Satu tombol di baris tombol tambahan terminal. */
internal sealed interface TermKey { val label: String }
/** Tombol khusus (dikirim lewat CS_TERM.press); [repeat] = diulang selama ditahan (panah, PgUp/PgDn). */
internal data class SpecialKey(override val label: String, val key: String, val repeat: Boolean = false) : TermKey
/** Karakter biasa (CTRL/ALT yang aktif ikut diterapkan). */
internal data class TextKey(override val label: String, val text: String) : TermKey
/** CTRL atau ALT sekali pakai: berlaku untuk satu tombol/ketikan berikutnya. */
internal data class ModifierKey(override val label: String, val ctrl: Boolean) : TermKey

/** Tata letak bawaan Termux (2 baris × 7 tombol). */
internal val TERMUX_KEYS: List<List<TermKey>> = listOf(
    listOf(SpecialKey("ESC", "ESC"), TextKey("/", "/"), TextKey("—", "-"), SpecialKey("HOME", "HOME"),
           SpecialKey("↑", "UP", repeat = true), SpecialKey("END", "END"), SpecialKey("PGUP", "PGUP", repeat = true)),
    listOf(SpecialKey("⇆", "TAB"), ModifierKey("CTRL", ctrl = true), ModifierKey("ALT", ctrl = false),
           SpecialKey("←", "LEFT", repeat = true), SpecialKey("↓", "DOWN", repeat = true),
           SpecialKey("→", "RIGHT", repeat = true), SpecialKey("PGDN", "PGDN", repeat = true)),
)

/**
 * Baris tombol tambahan gaya Termux: lebar tombol sama, tanpa geser, warna mengikuti tema terminal.
 * Ketuk CTRL lalu ketik huruf di keyboard HP (mis. CTRL lalu c = Ctrl+C); tombol CTRL/ALT yang aktif disorot
 * dan mati sendiri setelah dipakai. Panah & PgUp/PgDn diulang selama ditahan.
 */
@Composable
internal fun TermuxKeys(term: TerminalController, theme: String) {
    val ctrl by term.ctrl.collectAsState()
    val alt by term.alt.collectAsState()
    val th = TERMINAL_THEMES.firstOrNull { it.key == theme } ?: TERMINAL_THEMES[0]
    val haptic = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().background(th.bg)) {
        TERMUX_KEYS.forEach { row ->
            Row(Modifier.fillMaxWidth().height(44.dp)) {
                row.forEach { k ->
                    val active = k is ModifierKey && (if (k.ctrl) ctrl else alt)
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .background(if (active) th.accent.copy(alpha = 0.22f) else Color.Transparent)
                            .keyPress(repeat = k is SpecialKey && k.repeat) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                when (k) {
                                    is SpecialKey -> term.press(k.key)
                                    is TextKey -> term.pressText(k.text)
                                    is ModifierKey -> if (k.ctrl) term.toggleCtrl() else term.toggleAlt()
                                }
                                term.focus()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        // Tujuh tombol sebaris: pada teks "Sangat besar" ukurannya ditahan supaya HOME/PGUP tidak terpotong.
                        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                        Text(k.label, color = if (active) th.accent else th.fg, fontSize = (15f * minOf(scale, 1.05f) / scale).sp, maxLines = 1,
                             fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

/** Aksi saat jari menyentuh tombol; bila [repeat], diulang setiap 60 ms setelah ditahan 400 ms. */
private fun Modifier.keyPress(repeat: Boolean, onPress: () -> Unit): Modifier = pointerInput(repeat) {
    coroutineScope {
        detectTapGestures(onPress = {
            onPress()
            if (repeat) {
                val job = launch {
                    delay(400)
                    while (isActive) { onPress(); delay(60) }
                }
                tryAwaitRelease()
                job.cancel()
            }
        })
    }
}
