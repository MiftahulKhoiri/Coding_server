package id.codingserver.android.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.Folder
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import id.codingserver.android.ui.common.kit.LocalAppShell
import id.codingserver.android.data.api.ApiException
import id.codingserver.android.data.api.FileEntry
import id.codingserver.android.data.api.FileCreate
import id.codingserver.android.data.api.FileWrite
import id.codingserver.android.data.api.FormatRequest
import id.codingserver.android.data.api.HistoryEntry
import id.codingserver.android.data.api.RestoreRequest
import id.codingserver.android.data.api.apiCall
import id.codingserver.android.data.api.DebugSession
import id.codingserver.android.data.api.DebugState
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.EditorTab
import id.codingserver.android.ui.common.InputDialog
import id.codingserver.android.ui.common.formatTime
import kotlinx.coroutines.launch

/** Code editor: tab, simpan, simpan sebagai, jalankan, build, cari/ganti, undo/redo, simbol, riwayat. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(vm: AppViewModel, editor: EditorController, onRunStarted: () -> Unit) {
    val client by vm.client.collectAsState()
    val tabs by vm.tabs.collectAsState()
    val activeId by vm.activeTab.collectAsState()
    val prefs by vm.editorPrefs.collectAsState()
    val cursor by editor.cursorFlow.collectAsState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf<EditorTab?>(null) }
    var saveAs by remember { mutableStateOf(false) }
    var gotoLine by remember { mutableStateOf(false) }
    var symbols by remember { mutableStateOf<List<OutlineItem>?>(null) }
    var snippetList by remember { mutableStateOf<List<SnippetItem>?>(null) }
    var projectSearch by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf<List<HistoryEntry>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var newFile by remember { mutableStateOf(false) }
    var quickOpen by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var refs by remember { mutableStateOf<ReferenceResult?>(null) }
    var renameFrom by remember { mutableStateOf<String?>(null) }
    var problemList by remember { mutableStateOf<List<Problem>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var codeActionList by remember { mutableStateOf<List<CodeActionItem>?>(null) }
    var symbolSearch by remember { mutableStateOf(false) }
    var symbolResults by remember { mutableStateOf<List<WorkspaceSymbolItem>?>(null) }
    var debug by remember { mutableStateOf<DebugSession?>(null) }
    val idleDebug = remember { kotlinx.coroutines.flow.MutableStateFlow(DebugState(status = "ended")) }
    val dbg by (debug?.state ?: idleDebug).collectAsState()
    var pendingDebugLine by remember { mutableStateOf<Pair<String, Int>?>(null) }
    DisposableEffect(Unit) { onDispose { debug?.stop() } }  // keluar dari editor = sesi debug dihentikan
    val problems by editor.problems.collectAsState()
    val breadcrumb by editor.breadcrumb.collectAsState()
    val imeVisible = WindowInsets.isImeVisible
    fun toggleKeyboard() = scope.launch { if (imeVisible) editor.hideKeyboard() else editor.showKeyboard() }
    val autoSaveJobs = remember { mutableMapOf<String, kotlinx.coroutines.Job>() }
    var colorDialog by remember { mutableStateOf(false) }
    var textColorInput by remember(prefs) { mutableStateOf(prefs.textColor) }
    var backgroundColorInput by remember(prefs) { mutableStateOf(prefs.backgroundColor) }
    var colorError by remember { mutableStateOf<String?>(null) }
    val project by vm.project.collectAsState()
    val active = tabs.firstOrNull { it.id == activeId }
    val me by vm.user.collectAsState()
    val perms = me?.permissions.orEmpty().toSet()
    val canWrite = "write" in perms  // Runner/Viewer: tombol simpan & file baru disembunyikan
    var runProfiles by remember { mutableStateOf<LoadedProfiles?>(null) }
    var showProfiles by remember { mutableStateOf(false) }
    LaunchedEffect(client, project?.id) {
        val c = client ?: return@LaunchedEffect
        val pid = project?.id ?: return@LaunchedEffect
        runProfiles = apiCall { c.api.runProfiles(pid) }.getOrNull()?.let { LoadedProfiles(pid, it) }
    }

    suspend fun save(tab: EditorTab, force: Boolean = false, quiet: Boolean = false): Boolean {
        val c = client ?: return false
        val content = editor.getDoc(tab.id) ?: return false
        val res = apiCall { c.api.write(FileWrite(tab.projectId, tab.path, content, if (force) null else tab.sha256)) }
        res.onSuccess { w ->
            vm.updateTab(tab.id) { it.copy(sha256 = w.sha256, dirty = false) }
            editor.markSaved(tab.id)
            if (!quiet) vm.toast("Tersimpan: ${tab.name}")
        }.onFailure {
            val e = it as ApiException
            if (e.code == "write_conflict") conflict = tab else vm.toast(e.message)
        }
        return res.isSuccess
    }

    suspend fun runActive(build: Boolean) {
        val tab = active ?: return
        if (tab.dirty && !save(tab)) return
        editor.clearDiagnostics()
        // Run profile aktif: file tetap di profil (path kosong) atau file aktif; args/env/cwd/stdin diisi server.
        val prof = runProfiles?.takeIf { it.projectId == tab.projectId }?.data?.current()
        val path = if (prof != null && prof.file.isNotBlank()) "" else tab.path
        vm.execute(FileEntry(tab.name, path, "file"), build, projectId = tab.projectId, profile = prof?.name)
            .onSuccess { onRunStarted() }
            .onFailure { vm.toast(it.message ?: "Gagal menjalankan") }
    }

    /** Mulai debug file aktif dengan breakpoint semua tab proyek ini (+ argumen/env/cwd dari run profile aktif). */
    suspend fun startDebug() {
        val tab = active ?: return
        val c = client ?: return
        if (tab.dirty && !save(tab)) return
        debug?.stop()
        val prefix = tab.projectId + ":"
        val bps = editor.breakpoints().filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
        if (bps.isEmpty()) vm.toast("Belum ada breakpoint — ketuk kolom ● di kiri nomor baris. Program jalan sampai selesai.")
        val prof = runProfiles?.takeIf { it.projectId == tab.projectId }?.data?.current()
            ?.takeIf { it.file.isBlank() || it.file == tab.path }
        editor.setDebugLine(null, 0)
        debug = DebugSession(c, tab.projectId, tab.path).also {
            it.start(bps, prof?.args.orEmpty(), prof?.env.orEmpty(), prof?.cwd?.takeIf { d -> d.isNotBlank() })
        }
    }

    /** Penanda baris berubah: bandingkan dengan isi file di commit HEAD (file baru di repo = semua baris "ditambah"). */
    suspend fun refreshGit(tab: EditorTab) {
        val c = client ?: return
        apiCall { c.api.gitHeadFile(tab.projectId, tab.path) }.onSuccess { h ->
            editor.setGitBase(tab.id, if (h.tracked) h.content.orEmpty() else if (h.repo) "" else null)
        }
    }

    suspend fun formatActive() {
        val tab = active ?: return
        val c = client ?: return
        val content = editor.getDoc(tab.id) ?: return
        busy = "Memformat…"
        apiCall { c.api.formatCode(FormatRequest(tab.projectId, tab.path, content, prefs.tabSize)) }
            .onSuccess { r ->
                if (r.changed) { editor.applyFormatted(tab.id, r.content); vm.toast("Diformat dengan ${r.formatter}") }
                else vm.toast("Sudah rapi (${r.formatter})")
            }
            .onFailure { vm.toast(it.message ?: "Gagal memformat") }
        busy = null
    }

    /** clangd tanpa background index hanya mengenal file yang terbuka: muat file C/C++ proyek dulu (maks. 60). */
    suspend fun cFamilyPreload(): List<PreloadFile>? {
        if (editor.lspServer() != "clangd") return null
        val tab = active ?: return null
        val c = client ?: return null
        val exts = setOf("c", "h", "cpp", "cc", "cxx", "hpp", "hh", "hxx")
        val open = tabs.map { it.path }.toSet()
        val paths = apiCall { c.api.listFiles(tab.projectId) }.getOrNull()?.files.orEmpty()
            .filter { it.substringAfterLast('.', "").lowercase() in exts && it !in open }.take(60)
        busy = "Menganalisis ${paths.size} file C/C++…"
        return paths.mapNotNull { path ->
            apiCall { c.api.read(tab.projectId, path) }.getOrNull()?.takeIf { !it.binary && it.content != null && it.size < 300_000 }
                ?.let { f -> PreloadFile(path, f.content!!, if (path.endsWith(".c")) "c" else "cpp") }
        }
    }

    /** Terapkan hasil rename ke file yang tidak terbuka (baca → ubah → tulis, dengan cek konflik). */
    suspend fun applyRemoteRename(r: RenameResult) {
        val c = client ?: return
        val pid = active?.projectId ?: project?.id ?: return
        var ok = 0
        val failed = mutableListOf<String>()
        for ((path, edits) in r.remote) {
            val f = apiCall { c.api.read(pid, path) }.getOrNull()
            if (f?.content == null) { failed += path; continue }
            apiCall { c.api.write(FileWrite(pid, path, TextEdits.apply(f.content, edits), f.sha256)) }
                .onSuccess { ok++ }.onFailure { failed += path }
        }
        busy = null
        vm.toast(buildString {
            append("'${r.newName}': ${r.edits} perubahan di ${r.files} file")
            if (r.local > 0) append(" (${r.local} tab terbuka — simpan untuk menerapkan)")
            if (failed.isNotEmpty()) append(" · gagal: ${failed.joinToString()}")
        })
    }

    // Lompat ke posisi setelah file tujuan go-to-definition dimuat.
    var pendingGoto by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }
    val lspStatus by editor.lspStatus.collectAsState()
    // Proyek / server / pengaturan LSP berubah -> sambung ulang language server.
    LaunchedEffect(client, project?.id, prefs.lsp) { editor.lspReset() }

    // Muat isi file ke editor saat tab aktif berubah.
    LaunchedEffect(activeId, client) {
        val tab = active ?: return@LaunchedEffect
        val c = client ?: return@LaunchedEffect
        loadError = null
        if (!editor.hasTab(tab.id)) {
            loadError = "Memuat file: " + tab.path
            apiCall { c.api.read(tab.projectId, tab.path) }
                .onSuccess { f ->
                    if (activeId != tab.id) return@onSuccess
                    if (f.binary || f.content == null) {
                        loadError = "File tidak dapat ditampilkan sebagai teks: " + tab.path
                    } else {
                        editor.openTab(tab.id, f.content, f.name)
                        vm.updateTab(tab.id) { it.copy(sha256 = f.sha256, language = f.language, dirty = false) }
                        loadError = null
                        refreshGit(tab)
                    }
                }
                .onFailure {
                    if (activeId == tab.id) {
                        loadError = "Gagal membaca " + tab.path + ": " + (it.message ?: "kesalahan tidak diketahui")
                        android.util.Log.e("CodingServerEditor", loadError, it)
                    }
                }
        } else { editor.switchTab(tab.id); refreshGit(tab) }
        pendingGoto?.let { (id, line, col) -> if (id == tab.id && editor.hasTab(id)) { editor.gotoLine(line, col); pendingGoto = null } }
        pendingDebugLine?.let { (id, line) -> if (id == tab.id && editor.hasTab(id)) { editor.setDebugLine(id, line); pendingDebugLine = null } }
    }
    // Debugger berhenti di baris proyek: buka file itu dan sorot barisnya.
    LaunchedEffect(dbg.version) {
        val d = debug ?: return@LaunchedEffect
        val f = dbg.currentFrame
        if (dbg.status != "stopped" || f == null || f.external || f.path == null) { editor.setDebugLine(null, 0); return@LaunchedEffect }
        val tab = EditorTab(d.projectId, f.path, null)
        if (editor.hasTab(tab.id)) {
            if (activeId != tab.id) { vm.setActiveTab(tab.id); editor.switchTab(tab.id) }
            editor.setDebugLine(tab.id, f.line)
        } else { pendingDebugLine = tab.id to f.line; vm.addOrFocusTab(tab) }
    }
    LaunchedEffect(prefs.tapKeyboard) { editor.setTapKeyboard(prefs.tapKeyboard) }
    LaunchedEffect(prefs) { editor.applyPrefs(prefs.darkTheme, prefs.fontSize, prefs.wordWrap, prefs.tabSize, prefs.textColor, prefs.backgroundColor, prefs.fontFamily) }
    LaunchedEffect(Unit) {
        editor.eventsFlow.collect { ev ->
            when (ev) {
                is EditorEvent.Changed -> {
                    vm.updateTab(ev.tabId) { it.copy(dirty = ev.dirty) }
                    // Simpan otomatis ±2 detik setelah berhenti mengetik (tidak untuk peran tanpa hak tulis).
                    autoSaveJobs.remove(ev.tabId)?.cancel()
                    if (ev.dirty && vm.editorPrefs.value.autoSave && vm.user.value?.permissions?.contains("write") == true) {
                        autoSaveJobs[ev.tabId] = scope.launch {
                            kotlinx.coroutines.delay(2_000)
                            vm.tabs.value.firstOrNull { it.id == ev.tabId }?.takeIf { it.dirty }?.let { save(it, quiet = true) }
                            autoSaveJobs.remove(ev.tabId)
                        }
                    }
                }
                is EditorEvent.SaveRequested -> if (vm.user.value?.permissions?.contains("write") == true) vm.tabs.value.firstOrNull { it.id == ev.tabId }?.let { save(it) }
                is EditorEvent.RunRequested -> runActive(false)
                is EditorEvent.References -> { busy = null; refs = ev.result }
                is EditorEvent.RenameDone -> applyRemoteRename(ev.result)
                is EditorEvent.Outline -> symbols = ev.items
                is EditorEvent.CodeActions -> {
                    busy = null
                    if (ev.items.isEmpty()) vm.toast("Tidak ada perbaikan cepat di posisi ini") else codeActionList = ev.items
                }
                is EditorEvent.WorkspaceSymbols -> { busy = null; symbolResults = ev.items }
                is EditorEvent.BreakpointsChanged -> debug?.let { d ->
                    val prefix = d.projectId + ":"
                    if (d.state.value.active && ev.tabId.startsWith(prefix)) d.setBreakpoints(ev.tabId.removePrefix(prefix), ev.lines)
                }
                is EditorEvent.OpenFile -> {
                    val pid = project?.id ?: vm.tabs.value.firstOrNull { it.id == activeId }?.projectId
                    if (pid != null) {
                        val tab = EditorTab(pid, ev.path, null)
                        if (editor.hasTab(tab.id)) { vm.setActiveTab(tab.id); editor.switchTab(tab.id); editor.gotoLine(ev.line, ev.column) }
                        else { pendingGoto = Triple(tab.id, ev.line, ev.column); vm.addOrFocusTab(tab) }
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Baris 1 (ringkas): ganti proyek + tab file. Menggantikan AppBar besar agar area kode lebih luas.
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolIcon(Icons.Default.Folder, "Ganti proyek", onClick = LocalAppShell.current::pickProject)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (tabs.isEmpty()) Text("Code Editor", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp))
                tabs.forEach { t ->
                    FileTab(t.name, t.dirty, t.id == activeId, onClick = { vm.setActiveTab(t.id) }, onClose = {
                        scope.launch {
                            if (t.dirty) vm.toast("${t.name} belum disimpan — perubahan dibuang")
                            editor.closeTab(t.id); vm.closeTab(t.id)
                        }
                    })
                }
            }
        }
        // Baris 2 (ringkas): toolbar
        Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolIcon(if (imeVisible) Icons.Default.KeyboardHide else Icons.Default.Keyboard,
                     if (imeVisible) "Tutup keyboard" else "Buka keyboard", enabled = active != null, onClick = { toggleKeyboard() })
            if (canWrite) ToolIcon(Icons.AutoMirrored.Filled.NoteAdd, "File baru", enabled = project != null, onClick = { newFile = true })
            if (canWrite) ToolIcon(Icons.Default.Save, "Simpan", enabled = active != null, onClick = { scope.launch { active?.let { save(it) } } })
            if ("execute" in perms) ToolIcon(Icons.Default.PlayArrow, "Jalankan", enabled = active != null, onClick = { scope.launch { runActive(false) } })
            if ("build" in perms) ToolIcon(Icons.Default.Build, "Build", enabled = active != null, onClick = { scope.launch { runActive(true) } })
            ToolIcon(Icons.AutoMirrored.Filled.Undo, "Undo", enabled = active != null, onClick = { scope.launch { editor.undo() } })
            ToolIcon(Icons.AutoMirrored.Filled.Redo, "Redo", enabled = active != null, onClick = { scope.launch { editor.redo() } })
            ToolIcon(Icons.Default.Search, "Cari & ganti", enabled = active != null, onClick = { scope.launch { editor.openSearch() } })
            ToolIcon(Icons.Default.FindInPage, "Buka file cepat", enabled = project != null, onClick = { quickOpen = true })
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${cursor.first}:${cursor.second}", style = MaterialTheme.typography.labelSmall)
                    if (active != null && (problems.first > 0 || problems.second > 0)) Text(
                        "  ⛔${problems.first} ⚠${problems.second}", style = MaterialTheme.typography.labelSmall,
                        color = if (problems.first > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.clickable { scope.launch { problemList = editor.problemList() } })
                }
                busy?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, color = MaterialTheme.colorScheme.primary) }
                runProfiles?.data?.current()?.let { p ->
                    Text("▶ ${p.name}", style = MaterialTheme.typography.labelSmall, maxLines = 1,
                        color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.clickable { showProfiles = true })
                }
                if (prefs.lsp && lspStatus.isNotBlank()) Text(lspStatus, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                                               color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                ToolIcon(Icons.Default.MoreVert, "Lainnya", onClick = { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    if (canWrite) DropdownMenuItem({ Text("Simpan sebagai…") }, enabled = active != null, onClick = { menu = false; saveAs = true })
                    if ("execute" in perms) DropdownMenuItem({ Text("🐞 Debug file ini") }, enabled = active != null,
                        onClick = { menu = false; scope.launch { startDebug() } })
                    DropdownMenuItem({ Text("● Breakpoint di baris kursor") }, enabled = active != null,
                        onClick = { menu = false; scope.launch { editor.toggleBreakpoint() } })
                    if ("execute" in perms) DropdownMenuItem({ Text("Run profile (argumen, env, stdin)…") },
                        enabled = project != null && runProfiles != null, onClick = { menu = false; showProfiles = true })
                    DropdownMenuItem({ Text("Ke baris…") }, enabled = active != null, onClick = { menu = false; gotoLine = true })
                    DropdownMenuItem({ Text("Outline (fungsi & kelas)") }, enabled = active != null, onClick = {
                        menu = false; scope.launch { editor.outline() }
                    })
                    DropdownMenuItem({ Text("Cari & ganti di proyek…") }, enabled = project != null, onClick = {
                        menu = false; projectSearch = true
                    })
                    if (canWrite) DropdownMenuItem({ Text("Sisipkan snippet…") }, enabled = active != null, onClick = {
                        menu = false; scope.launch { snippetList = editor.snippets() }
                    })
                    DropdownMenuItem({ Text("Ke definisi (kata di kursor)") }, enabled = active != null, onClick = {
                        menu = false; scope.launch { if (!editor.gotoDefinition()) vm.toast("Definisi tidak ditemukan di file ini") }
                    })
                    DropdownMenuItem({ Text("Info simbol di kursor") }, enabled = active != null, onClick = {
                        menu = false; scope.launch { editor.hover() }
                    })
                    DropdownMenuItem({ Text(if (prefs.lsp) "Matikan language server" else "Aktifkan language server") },
                        onClick = { menu = false; vm.setEditorPrefs(prefs.copy(lsp = !prefs.lsp)) })
                    DropdownMenuItem({ Text("Lipat semua / buka semua") }, onClick = {
                        menu = false; scope.launch { editor.foldAll(); editor.unfoldAll() }
                    })
                    if (canWrite) DropdownMenuItem({ Text("Format kode") }, enabled = active != null && busy == null,
                        onClick = { menu = false; scope.launch { formatActive() } })
                    DropdownMenuItem({ Text("Masalah (error & peringatan)") }, enabled = active != null,
                        onClick = { menu = false; scope.launch { problemList = editor.problemList() } })
                    if (canWrite) DropdownMenuItem({ Text("Perbaikan cepat (quick fix)…") }, enabled = active != null && busy == null,
                        onClick = { menu = false; scope.launch { if (editor.codeActions()) busy = "Mencari perbaikan…" } })
                    DropdownMenuItem({ Text("Cari simbol di proyek…") }, enabled = active != null,
                        onClick = { menu = false; symbolResults = null; symbolSearch = true })
                    DropdownMenuItem({ Text("Cari semua referensi") }, enabled = active != null && busy == null, onClick = {
                        menu = false
                        scope.launch { busy = "Mencari referensi…"; editor.findReferences(cFamilyPreload()); }
                    })
                    if (canWrite) DropdownMenuItem({ Text("Ganti nama simbol…") }, enabled = active != null && busy == null, onClick = {
                        menu = false; scope.launch { renameFrom = editor.currentWord() }
                    })
                    DropdownMenuItem({ Text("Buka file cepat…") }, enabled = project != null, onClick = { menu = false; quickOpen = true })
                    DropdownMenuItem({ Text("⚙ Pengaturan editor…") }, onClick = { menu = false; showSettings = true })
                    DropdownMenuItem({ Text(if (prefs.tapKeyboard) "Ketuk kode: jangan munculkan keyboard" else "Ketuk kode: munculkan keyboard") },
                        onClick = { menu = false; vm.setEditorPrefs(prefs.copy(tapKeyboard = !prefs.tapKeyboard)) })
                    DropdownMenuItem({ Text(if (prefs.keyBar) "Sembunyikan tombol ekstra" else "Tampilkan tombol ekstra") },
                        onClick = { menu = false; vm.setEditorPrefs(prefs.copy(keyBar = !prefs.keyBar)) })
                    if (canWrite) DropdownMenuItem({ Text(if (prefs.autoSave) "Matikan simpan otomatis" else "Aktifkan simpan otomatis") },
                        onClick = { menu = false; vm.setEditorPrefs(prefs.copy(autoSave = !prefs.autoSave)) })
                    DropdownMenuItem({ Text(if (prefs.wordWrap) "Matikan word wrap" else "Aktifkan word wrap") },
                        onClick = { menu = false; vm.setEditorPrefs(prefs.copy(wordWrap = !prefs.wordWrap)) })
                    DropdownMenuItem({ Text("Font lebih besar (${prefs.fontSize + 1})") },
                        onClick = { vm.setEditorPrefs(prefs.copy(fontSize = (prefs.fontSize + 1).coerceAtMost(32))) })
                    DropdownMenuItem({ Text("Font lebih kecil (${prefs.fontSize - 1})") },
                        onClick = { vm.setEditorPrefs(prefs.copy(fontSize = (prefs.fontSize - 1).coerceAtLeast(9))) })
                    DropdownMenuItem({ Text("Pengaturan warna editor") }, onClick = { menu = false; textColorInput = prefs.textColor; backgroundColorInput = prefs.backgroundColor; colorError = null; colorDialog = true })
                    DropdownMenuItem({ Text(if (prefs.darkTheme) "Tema terang" else "Tema gelap") },
                        onClick = { menu = false; vm.setEditorPrefs(prefs.copy(darkTheme = !prefs.darkTheme)) })
                    DropdownMenuItem({ Text("Riwayat versi file") }, enabled = active != null, onClick = {
                        menu = false
                        val c = client; val t = active
                        if (c != null && t != null) scope.launch {
                            apiCall { c.api.history(t.projectId, t.path) }.onSuccess { history = it.history }.onFailure { vm.toast(it.message ?: "") }
                        }
                    })
                    DropdownMenuItem({ Text("Muat ulang dari server") }, enabled = active != null, onClick = {
                        menu = false
                        val c = client; val t = active
                        if (c != null && t != null) scope.launch {
                            apiCall { c.api.read(t.projectId, t.path) }.onSuccess { f ->
                                editor.setDoc(t.id, f.content ?: "", true)
                                vm.updateTab(t.id) { it.copy(sha256 = f.sha256, dirty = false) }
                            }
                        }
                    })
                }
            }
        }
        if (active != null && breadcrumb.isNotBlank()) Text("ƒ " + breadcrumb, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().clickable { scope.launch { editor.outline() } }.padding(horizontal = 8.dp, vertical = 1.dp))
        loadError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
        if (tabs.isEmpty()) {
            val shell = LocalAppShell.current
            if (project == null) id.codingserver.android.ui.common.kit.NoProjectState()
            else id.codingserver.android.ui.common.kit.EmptyState(Icons.Default.Folder, "Belum ada file yang dibuka.",
                actionLabel = "Pilih file", onAction = { shell.open("explorer") })
        }
        Box(Modifier.fillMaxWidth().weight(1f, fill = true).heightIn(min = 300.dp)) {
            AndroidView(factory = { editor.detach(); editor.webView }, modifier = Modifier.fillMaxSize().heightIn(min = 300.dp))
        }
        debug?.let { d ->
            DebugPanel(dbg, d.path,
                onResume = d::resume, onStepOver = d::stepOver, onStepIn = d::stepIn, onStepOut = d::stepOut,
                onPause = d::pause, onStop = { d.stop(); scope.launch { editor.setDebugLine(null, 0) } },
                onClose = { debug = null; scope.launch { editor.setDebugLine(null, 0) } },
                onFrame = { f -> d.selectFrame(f.id) }, onExpand = d::loadVariables, onEvaluate = d::evaluate)
        }
        if (prefs.keyBar && active != null) EditorKeyBar(
            imeVisible = imeVisible, onToggleKeyboard = { toggleKeyboard() },
            onKey = { k -> scope.launch { editor.key(k) } },
            onText = { t -> scope.launch { editor.typeText(t) } },
        )
    }

    codeActionList?.let { list ->
        AlertDialog(
            onDismissRequest = { codeActionList = null },
            title = { Text("Perbaikan cepat") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list) { a ->
                        Text((if (a.preferred) "★ " else "") + a.title + (if (a.kind.isNotBlank()) "  · ${a.kind}" else ""),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth().clickable {
                                codeActionList = null
                                scope.launch { editor.applyCodeAction(a.index) }
                            }.padding(vertical = 8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { codeActionList = null }) { Text("Tutup") } },
        )
    }
    if (symbolSearch) {
        var query by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { symbolSearch = false },
            title = { Text("Cari simbol di proyek") },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Nama fungsi/kelas/variabel") },
                        modifier = Modifier.fillMaxWidth())
                    symbolResults?.let { res ->
                        if (res.isEmpty()) Text("Tidak ditemukan", style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            items(res) { s ->
                                Column(Modifier.fillMaxWidth().clickable {
                                    symbolSearch = false
                                    val pid = project?.id ?: active?.projectId
                                    if (pid != null) {
                                        val tab = EditorTab(pid, s.path, null)
                                        scope.launch {
                                            if (editor.hasTab(tab.id)) { vm.setActiveTab(tab.id); editor.switchTab(tab.id); editor.gotoLine(s.line, s.column) }
                                            else { pendingGoto = Triple(tab.id, s.line, s.column); vm.addOrFocusTab(tab) }
                                        }
                                    }
                                }.padding(vertical = 6.dp)) {
                                    Text(s.name + (if (s.kind.isNotBlank()) "  · ${s.kind}" else ""), style = MaterialTheme.typography.bodyMedium)
                                    Text("${s.path}:${s.line}" + (if (s.container.isNotBlank()) " — ${s.container}" else ""),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(enabled = busy == null, onClick = {
                scope.launch { if (editor.workspaceSymbols(query.trim())) busy = "Mencari simbol…" }
            }) { Text("Cari") } },
            dismissButton = { TextButton(onClick = { symbolSearch = false }) { Text("Tutup") } },
        )
    }

    val rp = runProfiles
    if (showProfiles && rp != null) {
        RunProfilesDialog(
            client = client, projectId = rp.projectId, initial = rp.data,
            activeFile = active?.takeIf { it.projectId == rp.projectId }?.path, canWrite = canWrite,
            onSaved = { runProfiles = LoadedProfiles(rp.projectId, it) }, onDismiss = { showProfiles = false },
        )
    }

    if (colorDialog) {
        AlertDialog(
            onDismissRequest = { colorDialog = false },
            title = { Text("Warna editor") },
            text = { Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                Text("Preset", style = MaterialTheme.typography.labelLarge)
                EditorPresetRow { preset ->
                    textColorInput = preset.text; backgroundColorInput = preset.background; colorError = null
                    if (preset.dark != prefs.darkTheme) vm.setEditorPrefs(prefs.copy(darkTheme = preset.dark))
                }
                Text("Kosong = warna otomatis. Format HEX: #FFFFFF")
                OutlinedTextField(value = textColorInput, onValueChange = { textColorInput = it.trim(); colorError = null }, label = { Text("Warna teks") }, placeholder = { Text("#FFFFFF") }, singleLine = true)
                OutlinedTextField(value = backgroundColorInput, onValueChange = { backgroundColorInput = it.trim(); colorError = null }, label = { Text("Warna latar") }, placeholder = { Text("#282C34") }, singleLine = true)
                colorError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(onClick = {
                val hex = Regex("^#([0-9a-fA-F]{6})$")
                if ((textColorInput.isNotBlank() && !hex.matches(textColorInput)) || (backgroundColorInput.isNotBlank() && !hex.matches(backgroundColorInput))) colorError = "HEX tidak valid. Contoh: #AABBCC"
                else { vm.setEditorPrefs(prefs.copy(textColor = textColorInput, backgroundColor = backgroundColorInput)); colorDialog = false }
            }) { Text("Terapkan") } },
            dismissButton = { TextButton(onClick = { textColorInput = ""; backgroundColorInput = ""; colorError = null; vm.setEditorPrefs(prefs.copy(textColor = "", backgroundColor = "")); colorDialog = false }) { Text("Reset") } },
        )
    }

    conflict?.let { t ->
        AlertDialog(
            onDismissRequest = { conflict = null },
            title = { Text("Konflik penyimpanan") },
            text = { Text("${t.name} sudah diubah di server sejak dibuka. Timpa dengan versi di HP, atau muat ulang dari server?") },
            confirmButton = { TextButton(onClick = { conflict = null; scope.launch { save(t, force = true) } }) { Text("Timpa") } },
            dismissButton = {
                TextButton(onClick = {
                    conflict = null
                    val c = client
                    if (c != null) scope.launch {
                        apiCall { c.api.read(t.projectId, t.path) }.onSuccess { f ->
                            editor.setDoc(t.id, f.content ?: "", true)
                            vm.updateTab(t.id) { it.copy(sha256 = f.sha256, dirty = false) }
                        }
                    }
                }) { Text("Muat ulang") }
            },
        )
    }
    if (saveAs) active?.let { t ->
        InputDialog("Simpan sebagai", "Path baru di proyek", initial = t.path, confirmText = "Simpan", onConfirm = { path ->
            val c = client
            if (c != null) scope.launch {
                val content = editor.getDoc(t.id) ?: return@launch
                apiCall { c.api.write(FileWrite(t.projectId, path, content)) }.onSuccess { w ->
                    val tab = EditorTab(t.projectId, w.path, w.sha256)
                    editor.openTab(tab.id, content, w.name)
                    editor.markSaved(tab.id)
                    vm.addOrFocusTab(tab)
                    vm.toast("Disimpan sebagai ${w.path}")
                }.onFailure { vm.toast(it.message ?: "Gagal") }
            }
        }, onDismiss = { saveAs = false })
    }
    if (newFile) project?.let { p ->
        InputDialog("File baru di ${p.name}", "Nama file (mis. main.py)", confirmText = "Buat", onConfirm = { path ->
            val c = client
            if (c != null) scope.launch {
                apiCall { c.api.create(FileCreate(p.id, path, "file")) }
                    .onSuccess { w -> vm.addOrFocusTab(EditorTab(p.id, w.path, null)) }
                    .onFailure { vm.toast(it.message ?: "Gagal membuat file") }
            }
        }, onDismiss = { newFile = false })
    }
    if (showSettings) EditorSettingsDialog(vm) { showSettings = false }
    if (quickOpen) project?.let { p ->
        val c = client
        if (c != null) QuickOpenDialog(c, p.id, onDismiss = { quickOpen = false }) { path ->
            quickOpen = false
            vm.addOrFocusTab(EditorTab(p.id, path, null))
        }
    }
    renameFrom?.let { from ->
        InputDialog("Ganti nama '$from'", "Nama baru (semua pemakaian di proyek ikut diganti)", initial = from,
                    confirmText = "Ganti", onConfirm = { name ->
            val n = name.trim()
            if (n.isNotEmpty() && n != from) scope.launch {
                val pre = cFamilyPreload()
                busy = "Mengganti nama…"
                editor.renameSymbol(n, pre)
                // hasil datang lewat EditorEvent.RenameDone; batas waktu bila server tidak menjawab
                kotlinx.coroutines.delay(30_000)
                if (busy == "Mengganti nama…") busy = null
            }
        }, onDismiss = { renameFrom = null })
    }
    refs?.let { r ->
        AlertDialog(
            onDismissRequest = { refs = null },
            title = { Text("Referensi '${r.symbol}' (${r.items.size})") },
            text = {
                if (r.items.isEmpty()) Text("Tidak ada referensi")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(r.items) { ref ->
                        Column(Modifier.fillMaxWidth().clickable(enabled = ref.path != null) {
                            refs = null
                            ref.path?.let { path -> editor.events.tryEmit(EditorEvent.OpenFile(path, ref.line, ref.column)) }
                        }.padding(vertical = 6.dp)) {
                            Text("${ref.path ?: ref.uri.removePrefix("file://")}:${ref.line}", style = MaterialTheme.typography.labelMedium,
                                 color = MaterialTheme.colorScheme.primary)
                            if (ref.text.isNotBlank()) Text(ref.text, style = MaterialTheme.typography.bodySmall,
                                                           fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 2)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { refs = null }) { Text("Tutup") } },
        )
    }
    problemList?.let { list ->
        AlertDialog(
            onDismissRequest = { problemList = null },
            title = { Text("Masalah (${list.size})") },
            text = {
                if (list.isEmpty()) Text("Tidak ada error atau peringatan di file ini 🎉")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list) { p ->
                        Row(Modifier.fillMaxWidth().clickable { problemList = null; scope.launch { editor.gotoLine(p.line, p.column) } }
                                .padding(vertical = 6.dp)) {
                            Text(when (p.severity) { "error" -> "⛔"; "warning" -> "⚠"; else -> "ℹ" }, Modifier.padding(end = 6.dp))
                            Column {
                                Text("Baris ${p.line}:${p.column}", style = MaterialTheme.typography.labelMedium,
                                     color = MaterialTheme.colorScheme.primary)
                                Text(p.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { problemList = null }) { Text("Tutup") } },
        )
    }
    snippetList?.let { list ->
        AlertDialog(
            onDismissRequest = { snippetList = null },
            title = { Text("Sisipkan snippet") },
            text = {
                if (list.isEmpty()) Text("Belum ada snippet untuk bahasa ini")
                else Text("Tip: ketik awalannya (mis. \"${list.first().label}\") lalu pilih dari saran. Tab = isian berikutnya.",
                          style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list) { sn ->
                        Column(Modifier.fillMaxWidth().clickable { snippetList = null; scope.launch { editor.insertSnippet(sn.label) } }
                                .padding(vertical = 6.dp)) {
                            Text("${sn.label} — ${sn.detail}", style = MaterialTheme.typography.labelLarge,
                                 color = MaterialTheme.colorScheme.primary)
                            Text(sn.preview.lines().take(3).joinToString("\n"), style = MaterialTheme.typography.bodySmall,
                                 fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { snippetList = null }) { Text("Tutup") } },
        )
    }
    if (projectSearch) project?.let { p ->
        val c = client
        if (c != null) ProjectSearchDialog(vm, c, p.id, canWrite, onDismiss = { projectSearch = false },
            onOpen = { m -> projectSearch = false; editor.events.tryEmit(EditorEvent.OpenFile(m.path, m.line, m.column)) },
            onReplaced = { files ->
                // tab terbuka yang ikut diubah dimuat ulang (yang belum disimpan dibiarkan, beri tahu pengguna)
                scope.launch {
                    val skipped = mutableListOf<String>()
                    for (t in vm.tabs.value.filter { t -> t.projectId == p.id && files.any { it == t.path } }) {
                        if (t.dirty) { skipped += t.name; continue }
                        if (!editor.hasTab(t.id)) continue
                        apiCall { c.api.read(t.projectId, t.path) }.onSuccess { f ->
                            editor.setDoc(t.id, f.content ?: "", true)
                            vm.updateTab(t.id) { it.copy(sha256 = f.sha256, dirty = false) }
                        }
                    }
                    if (skipped.isNotEmpty()) vm.toast("Belum dimuat ulang (ada perubahan belum disimpan): ${skipped.joinToString()}")
                }
            })
    }
    if (gotoLine) InputDialog("Ke baris", "Nomor baris", onConfirm = { n ->
        n.toIntOrNull()?.let { scope.launch { editor.gotoLine(it) } }
    }, onDismiss = { gotoLine = false })
    symbols?.let { list ->
        AlertDialog(
            onDismissRequest = { symbols = null },
            title = { Text("Outline (${list.size})") },
            text = {
                if (list.isEmpty()) Text("Tidak ada fungsi/kelas terdeteksi")
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list) { s ->
                        Row(Modifier.fillMaxWidth().clickable { symbols = null; scope.launch { editor.gotoLine(s.line) } }
                                .padding(start = (8 + s.depth * 14).dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            if (s.kind.isNotBlank()) Text(s.kind, style = MaterialTheme.typography.labelSmall,
                                                          color = MaterialTheme.colorScheme.primary)
                            Text("  ${s.line}", style = MaterialTheme.typography.labelSmall,
                                 color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { symbols = null }) { Text("Tutup") } },
        )
    }
    history?.let { list ->
        AlertDialog(
            onDismissRequest = { history = null },
            title = { Text("Riwayat versi") },
            text = {
                if (list.isEmpty()) Text("Belum ada versi tersimpan")
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(list) { h ->
                        Column(Modifier.fillMaxWidth().clickable {
                            history = null
                            val c = client; val t = active
                            if (c != null && t != null) scope.launch {
                                apiCall { c.api.restore(RestoreRequest(t.projectId, h.id)) }.onSuccess {
                                    apiCall { c.api.read(t.projectId, t.path) }.onSuccess { f ->
                                        editor.setDoc(t.id, f.content ?: "", true)
                                        vm.updateTab(t.id) { it.copy(sha256 = f.sha256, dirty = false) }
                                        vm.toast("Versi #${h.id} dipulihkan")
                                    }
                                }.onFailure { vm.toast(it.message ?: "") }
                            }
                        }.padding(8.dp)) {
                            Text("#${h.id} · ${h.action} · ${formatTime(h.created_at)}")
                            Text("${h.actor_type} ${h.note}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { history = null }) { Text("Tutup") } },
        )
    }
}

/** Preset warna editor populer (teks + latar). Sorotan sintaks tetap dari tema CodeMirror. */
data class EditorColorPreset(val name: String, val text: String, val background: String, val dark: Boolean)

val EditorColorPresets = listOf(
    EditorColorPreset("One Dark", "#ABB2BF", "#282C34", true),
    EditorColorPreset("Dracula", "#F8F8F2", "#282A36", true),
    EditorColorPreset("Monokai", "#F8F8F2", "#272822", true),
    EditorColorPreset("Nord", "#D8DEE9", "#2E3440", true),
    EditorColorPreset("Solarized Gelap", "#93A1A1", "#002B36", true),
    EditorColorPreset("GitHub Gelap", "#C9D1D9", "#0D1117", true),
    EditorColorPreset("Hitam AMOLED", "#E0E0E0", "#000000", true),
    EditorColorPreset("GitHub Terang", "#24292F", "#FFFFFF", false),
    EditorColorPreset("Solarized Terang", "#586E75", "#FDF6E3", false),
    EditorColorPreset("Kertas", "#3B3B3B", "#F5F1E8", false),
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun EditorPresetRow(onPick: (EditorColorPreset) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
    ) {
        EditorColorPresets.forEach { p ->
            val bg = androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(p.background))
            val fg = androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(p.text))
            androidx.compose.material3.SuggestionChip(
                onClick = { onPick(p) },
                label = { Text(p.name, color = fg) },
                colors = androidx.compose.material3.SuggestionChipDefaults.suggestionChipColors(containerColor = bg),
            )
        }
    }
}

/** Tombol ikon toolbar ringkas (36dp, ikon 20dp) — default IconButton 48dp memakan tinggi layar. */
@Composable
private fun ToolIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(36.dp)) {
        Icon(icon, desc, Modifier.size(20.dp))
    }
}

/** Tab file ringkas (tinggi 28dp) pengganti FilterChip. */
@Composable
private fun FileTab(name: String, dirty: Boolean, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
    Row(
        Modifier.padding(end = 4.dp).height(28.dp)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent, shape)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick).padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text((if (dirty) "● " else "") + name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
             color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface)
        Box(Modifier.size(24.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Close, "Tutup $name", Modifier.size(14.dp))
        }
    }
}

/** Baris tombol ekstra di atas keyboard HP: karakter yang sulit diketik + navigasi & perintah editor. */
@Composable
private fun EditorKeyBar(imeVisible: Boolean, onToggleKeyboard: () -> Unit, onKey: (String) -> Unit, onText: (String) -> Unit) {
    val keys = listOf("tab" to "⇥", "untab" to "⇤", "left" to "←", "right" to "→", "up" to "↑", "down" to "↓",
                      "home" to "⇱", "end" to "⇲", "comment" to "//", "complete" to "⌘␣", "duplicate" to "⧉", "deleteLine" to "⌫ln")
    val chars = listOf("{", "}", "(", ")", "[", "]", ";", ":", "\"", "'", "<", ">", "=", "+", "-", "*", "/", "\\",
                       "|", "&", "!", "#", "_", "%", ",", ".")
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        EditorKey(if (imeVisible) "⌨ ▼" else "⌨ ▲", highlight = true, onClick = onToggleKeyboard)
        keys.take(2).forEach { (k, l) -> EditorKey(l) { onKey(k) } }
        chars.forEach { ch -> EditorKey(ch) { onText(ch) } }
        keys.drop(2).forEach { (k, l) -> EditorKey(l) { onKey(k) } }
    }
}

@Composable
private fun EditorKey(label: String, highlight: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.height(34.dp).widthIn(min = 38.dp).background(
            if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
            androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
            .clickable(onClick = onClick).padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
             color = if (highlight) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
    }
}

/** Buka file cepat: ketik sebagian nama/path, hasil diurutkan (cocok di nama file dulu). */
@Composable
private fun QuickOpenDialog(c: id.codingserver.android.data.api.ApiClient, projectId: String, onDismiss: () -> Unit,
                            onPick: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(projectId) {
        apiCall { c.api.listFiles(projectId) }
            .onSuccess { r -> files = r.files }
            .onFailure { error = it.message }
    }
    val shown = remember(q, files) { quickOpenFilter(files.orEmpty(), q).take(60) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buka file cepat") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("nama file, mis. main") },
                                  modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (files == null && error == null) Text("Memuat daftar file…", style = MaterialTheme.typography.bodySmall)
                else if (shown.isEmpty()) Text("Tidak ada file cocok", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(shown) { path ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(path) }.padding(vertical = 7.dp)) {
                            Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodyMedium)
                            if ('/' in path) Text(path.substringBeforeLast('/'), style = MaterialTheme.typography.labelSmall,
                                                  color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}

/** Urutan: nama file diawali kueri → nama file memuat kueri → path memuat kueri → huruf kueri berurutan (fuzzy). */
internal fun quickOpenFilter(files: List<String>, query: String): List<String> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return files
    fun fuzzy(s: String): Boolean { var i = 0; for (ch in s) if (i < q.length && ch == q[i]) i++; return i == q.length }
    return files.mapNotNull { p ->
        val path = p.lowercase(); val name = path.substringAfterLast('/')
        val rank = when { name.startsWith(q) -> 0; q in name -> 1; q in path -> 2; fuzzy(path) -> 3; else -> return@mapNotNull null }
        rank to p
    }.sortedWith(compareBy({ it.first }, { it.second.length })).map { it.second }
}
