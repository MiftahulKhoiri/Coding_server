package id.codingserver.android.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import id.codingserver.android.data.api.ModelContext
import id.codingserver.android.data.api.apiCall
import kotlinx.coroutines.launch

/**
 * Sumber konteks asli untuk layar Live: [rev] = penanda revisi dari server (null = server lama / belum ada panggilan
 * model), [load] = ambil konteks lengkap (GET …/context). Konteks hanya diambil ulang saat [rev] berubah.
 */
class ContextSource(val rev: Int?, val load: suspend () -> ModelContext)

/** Konteks yang sudah diambil (cache per revisi) + apakah pengambilan terakhir gagal. */
class ContextState(val ctx: ModelContext?, val failed: Boolean, val rev: Int?)

@Composable
fun rememberModelContext(src: ContextSource?): ContextState {
    val cache = remember { mutableStateMapOf<Int, ModelContext>() }
    var failed by remember { mutableStateOf(false) }
    val rev = src?.rev
    LaunchedEffect(rev) {
        if (src == null || rev == null || cache.containsKey(rev)) return@LaunchedEffect
        apiCall { src.load() }
            .onSuccess {
                // simpan beberapa revisi terakhir saja (konteks bisa ratusan KB)
                cache.keys.filter { k -> k < rev - 2 }.forEach { k -> cache.remove(k) }
                cache[rev] = it
                failed = false
            }
            .onFailure { failed = true }
    }
    return ContextState(rev?.let { cache[it] }, failed, rev)
}

private val PaperBg = Color(0xFFF7F3E8)
private val PaperDim = Color(0xFFE9E2CF)
private val InkText = Color(0xFF2B2B2B)
private val InkDim = Color(0xFF6D6656)
private val CutBg = Color(0xFFFFE0B2)
private val DropBg = Color(0xFFFFCDD2)

/**
 * Konteks penuh layar: satu lembar catatan per pesan (label, peran, ±token, tanda pemangkasan, tombol salin),
 * isi UTUH dirender per blok di LazyColumn agar teks panjang tetap lancar digulir.
 */
@Composable
fun ContextViewer(sheets: List<LiveSheet>, meta: String, reconstructed: Boolean, initial: Int = 0, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose,
           properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val fc = liveFrameColors()
        val clipboard = LocalClipboardManager.current
        val scope = rememberCoroutineScope()
        // indeks item LazyColumn awal tiap lembar: 1 (judul) + blok + 1 (jarak)
        val blocks = remember(sheets) { sheets.map { contextBlocks(it.text) } }
        val starts = remember(blocks) {
            var acc = 0
            blocks.map { b -> acc.also { acc += b.size + 2 } }
        }
        val state = rememberLazyListState(starts.getOrElse(initial) { 0 })
        var copied by remember { mutableStateOf<Int?>(null) }
        Column(Modifier.fillMaxSize().background(fc.background).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().background(fc.bar).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(LiveIcons.Read, null, tint = fc.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (reconstructed) "Konteks (rekonstruksi dari log)" else "Konteks yang dikirim ke model",
                         color = fc.onBar, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    val sub = meta.ifBlank { if (reconstructed) "Server lama / konteks asli tidak tersedia" else "" }
                    if (sub.isNotBlank()) Text(sub, color = fc.dim, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Tutup", tint = fc.onBar) }
            }
            // Daftar lembar: ketuk untuk melompat
            LazyRow(Modifier.fillMaxWidth().background(fc.bar).padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(sheets) { i, sh ->
                    val bg = when { sh.dropped -> DropBg; sh.compacted -> CutBg; else -> fc.chip }
                    val col = if (sh.dropped || sh.compacted) InkText else fc.onBar
                    Row(Modifier.clip(RoundedCornerShape(50)).background(bg)
                            .clickable { scope.launch { state.scrollToItem(starts[i]) } }
                            .padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. ${sh.title}", color = col, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
            if (sheets.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("Konteks belum tersedia", color = fc.dim)
                }
                return@Column
            }
            LazyColumn(state = state, modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)) {
                sheets.forEachIndexed { i, sh ->
                    val bl = blocks[i]
                    item(key = "h$i") {
                        Column(Modifier.fillMaxWidth().padding(top = 10.dp)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(when { sh.dropped -> DropBg; sh.compacted -> CutBg; else -> PaperDim })
                            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Description, null, tint = InkDim, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("${i + 1}. ${sh.title}", color = InkText, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                     modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!sh.dropped) IconButton(onClick = {
                                    // Teks sangat besar bisa ditolak papan klip Android: abaikan dengan aman.
                                    runCatching { clipboard.setText(AnnotatedString(sh.text)) }.onSuccess { copied = i }
                                }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.ContentCopy, "Salin lembar", tint = InkDim, modifier = Modifier.size(16.dp))
                                }
                            }
                            val cap = sheetCaption(sh) + if (copied == i) " · disalin" else ""
                            if (cap.isNotBlank()) Text(cap, color = InkDim, fontSize = 11.sp)
                        }
                    }
                    itemsIndexed(bl, key = { j, _ -> "b$i:$j" }) { _, block ->
                        Box(Modifier.fillMaxWidth().background(PaperBg).padding(horizontal = 12.dp)) {
                            SelectionContainer {
                                Text(block.ifEmpty { " " }, color = InkText, fontSize = 11.5.sp, lineHeight = 15.sp,
                                     fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                    item(key = "f$i") {
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp))
                            .background(PaperBg).height(if (bl.isEmpty()) 28.dp else 10.dp)) {
                            if (bl.isEmpty()) Text(if (sh.dropped) "(isi tidak dikirim ke model)" else "(kosong)",
                                                   color = InkDim, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, top = 6.dp))
                        }
                    }
                }
            }
        }
    }
}
