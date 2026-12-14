package id.codingserver.android.ui.ai

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.InfoButton
import kotlinx.coroutines.delay

/**
 * Aturan dropdown (accordion) Model AI — logika murni, diuji di unit test.
 * Peta kunci tab → kunci bagian yang terbuka; tab tanpa entri = semua bagian tertutup (bawaan).
 */
object Accordion {
    /** Bagian yang terbuka setelah [key] diketuk: menutup bila sudah terbuka, selain itu hanya [key] yang terbuka. */
    fun toggle(open: String?, key: String): String? = if (open == key) null else key

    /** Ketukan pada bagian [key] di tab [tab]; tab lain tidak berubah. */
    fun tap(state: Map<String, String>, tab: String, key: String): Map<String, String> =
        set(state, tab, toggle(state[tab], key))

    /** Paksa [key] terbuka di tab [tab] (mis. dari tombol akses cepat). */
    fun open(state: Map<String, String>, tab: String, key: String): Map<String, String> = set(state, tab, key)

    fun isOpen(state: Map<String, String>, tab: String, key: String): Boolean = state[tab] == key

    private fun set(state: Map<String, String>, tab: String, open: String?): Map<String, String> =
        if (open == null) state - tab else state + (tab to open)
}

/** Disediakan layar tab ke semua [AiSection] di dalamnya; null = kartu biasa (tidak bisa dilipat). */
class AccordionScope(val openKey: String?, val onToggle: (String) -> Unit)

val LocalAiAccordion = compositionLocalOf<AccordionScope?> { null }

/** Jadikan semua [AiSection] di [content] dropdown satu-terbuka untuk [tab]. */
@Composable
fun AiAccordionHost(vm: AppViewModel, tab: AiModelTab, content: @Composable () -> Unit) {
    val state by vm.aiOpenSections.collectAsState()
    CompositionLocalProvider(
        LocalAiAccordion provides AccordionScope(state[tab.key]) { vm.toggleAiSection(tab.key, it) },
        content = content,
    )
}

/** Baris judul dropdown: judul, ringkasan nilai di kanan, tombol ⓘ, panah ▸/▾. */
@Composable
fun AccordionHeader(title: String, info: String?, summary: String?, open: Boolean, onClick: () -> Unit) {
    val angle by animateFloatAsState(if (open) 0f else -90f, label = "panah")
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .semantics { stateDescription = if (open) "terbuka" else "tertutup" }
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Default.KeyboardArrowDown, null, Modifier.rotate(angle))
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
             maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.labelMedium,
                                           color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                                           overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
        if (info != null) InfoButton(title, info)
    }
}

/**
 * Isi bagian dropdown. Isi TETAP tersusun walau tertutup (tinggi 0, disembunyikan dari pembaca layar), jadi isian
 * yang belum disimpan tidak hilang saat bagian lain dibuka. Saat dibuka, kartu digulir supaya terlihat.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ColumnScope.AccordionBody(open: Boolean, requester: BringIntoViewRequester, content: @Composable ColumnScope.() -> Unit) {
    LaunchedEffect(open) { if (open) { delay(280); requester.bringIntoView() } }
    CompositionLocalProvider(LocalAiAccordion provides null) {  // AiSection bersarang = kartu biasa
        Column(
            Modifier.fillMaxWidth().animateContentSize()
                .then(if (open) Modifier else Modifier.height(0.dp).clearAndSetSemantics {})
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

/** Pengingat gulir untuk satu kartu dropdown. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberSectionRequester(): BringIntoViewRequester = remember { BringIntoViewRequester() }

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.sectionRequester(r: BringIntoViewRequester): Modifier = bringIntoViewRequester(r)
