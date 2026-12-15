package id.codingserver.android.ui.agent

import id.codingserver.android.data.api.AgentActivity
import id.codingserver.android.data.api.ContextMeta
import id.codingserver.android.data.api.ModelContext
import id.codingserver.android.data.api.PromptProgress
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Apa yang ditampilkan layar Live agen saat ini. Logika murni (tanpa Compose) agar bisa diuji:
 * aktivitas dari server → editor kode, terminal, atau tampilan berpikir.
 */
sealed interface LiveMode {
    /** Kunci transisi: layar beranimasi hanya saat jenis/file/proses berganti, bukan tiap token. */
    val key: String

    data class Waiting(val title: String, val detail: String) : LiveMode {
        override val key get() = "wait"
    }

    data class Thinking(val who: String, val text: String, val note: String) : LiveMode {
        override val key get() = "think"
    }

    /**
     * Model membaca konteks (prompt): satu lembar catatan per pesan yang dikirim ke model.
     * [meta] = baris ringkas (model · peran · temp · max_tokens · ±token). [reconstructed] = isi bukan konteks asli dari
     * server (server lama / endpoint gagal) melainkan rekonstruksi dari log.
     */
    data class Reading(val who: String, val sheets: List<LiveSheet>, val meta: String = "",
                       val reconstructed: Boolean = false) : LiveMode {
        override val key get() = "read"
    }

    /** Menulis rencana: kertas catatan yang ditulisi langkah demi langkah. */
    data class Planning(val who: String, val thought: String, val steps: List<PlanLine>, val writing: Boolean,
                        /** Terisi bila model hanya mengirim perubahan (update_plan delta), bukan seluruh rencana. */
                        val delta: PlanDelta? = null) : LiveMode {
        override val key get() = "plan"
    }

    /** Menyusun langkah berikutnya: selembar kertas yang ditulisi pikiran, alat, dan argumennya. */
    data class StepNote(val who: String, val thought: String, val tool: String, val args: List<Pair<String, String>>) : LiveMode {
        override val key get() = "step"
    }

    /** Jawaban/penjelasan (teks biasa) yang sedang/selesai ditulis: tampil di kertas catatan. */
    data class Answer(val who: String, val text: String, val writing: Boolean) : LiveMode {
        override val key get() = "answer"
    }

    /** Model dimuat ke RAM. */
    data class Loading(val who: String, val model: String) : LiveMode {
        override val key get() = "load"
    }

    /**
     * Editor. Untuk edit_file: [search] = bagian lama yang diganti, [replace] = kode baru (null = belum mulai ditulis);
     * layar menampilkan file asli dengan bagian lama merah dan kode baru hijau di tempatnya.
     */
    data class Editor(
        val path: String, val code: String, val writing: Boolean, val status: String,
        val readOnly: Boolean = false, val ok: Boolean? = null,
        val search: String? = null, val replace: String? = null,
        /** Isi file SEBELUM editan (bila diketahui); bila null, editor memuatnya dari server. */
        val base: String? = null,
    ) : LiveMode {
        override val key get() = "editor:$path"
    }

    data class Terminal(
        val command: String, val processId: String?, val output: String, val running: Boolean, val ok: Boolean?,
    ) : LiveMode {
        override val key get() = "term:${processId ?: command}"
    }
}

/** Tool yang menjalankan proses di sandbox (output di-stream lewat /ws/execution). */
val PROCESS_TOOLS = setOf("run_file", "build_file", "run_tests", "install_deps")
private val WRITE_TOOLS = setOf("write_file", "edit_file")

/**
 * Satu lembar catatan yang "dibaca" model: judul + isi. Untuk konteks asli juga peran pesan (system/user/assistant),
 * perkiraan token, dan tanda pemangkasan riwayat ([compacted] = isinya dipangkas, [dropped] = tidak dikirim sama sekali).
 */
data class LiveSheet(
    val title: String, val text: String, val role: String = "", val tokens: Int = 0,
    val compacted: Boolean = false, val dropped: Boolean = false, val originalChars: Int? = null,
    val truncated: Boolean = false, val compactedEarlier: Boolean = false,
)

/** Angka token dengan pemisah ribuan titik: 18101 → 18.101. */
fun tokenText(n: Int): String = String.format(java.util.Locale.US, "%,d", n).replace(',', '.')

/** Keterangan progres membaca konteks; null bila server belum/tidak mengirim progres. */
fun promptProgressText(p: PromptProgress?): String? {
    if (p == null || p.total <= 0) return null
    return "${p.percent.coerceIn(0, 100)}% · ${tokenText(p.processed)} / ${tokenText(p.total)} token" +
        if (p.cache > 0) " · ${tokenText(p.cache)} dari cache" else ""
}

/** Ukuran konteks satu langkah dan bagian yang diambil dari cache (tidak diproses ulang); null untuk server lama. */
fun contextUsageText(contextTokens: Int?, cacheTokens: Int?): String? {
    if (contextTokens == null || contextTokens <= 0) return null
    return "konteks ${tokenText(contextTokens)} token" +
        (cacheTokens?.let { ", cache ${(it.toLong() * 100 / contextTokens).coerceIn(0, 100)}%" } ?: "")
}

/** Lembar dari konteks ASLI yang dikirim ke model (GET …/context). */
fun contextSheets(ctx: ModelContext): List<LiveSheet> = ctx.messages.map { m ->
    LiveSheet(m.label.ifBlank { m.role.ifBlank { "Pesan" } }, if (m.dropped) "" else m.content, m.role, m.approx_tokens,
              compacted = m.compacted, dropped = m.dropped, originalChars = m.original_chars, truncated = m.truncated,
              compactedEarlier = m.compacted_earlier)
}

private fun num(d: Double): String = d.toString().removeSuffix(".0")

/** Baris meta di atas lembar: model · peran · langkah · temp · max_tokens · total ±token (· pemangkasan). */
fun contextMetaLine(meta: ContextMeta): String {
    val role = when {
        meta.kind == "bench" -> meta.case?.let { "Uji: $it" } ?: "Uji Model"
        meta.kind == "chat" -> "AI Chat"
        else -> meta.role_label ?: meta.role?.let(::roleName)
    }
    val cut = listOfNotNull(meta.compacted.takeIf { it > 0 }?.let { "$it dipangkas" },
                            meta.dropped.takeIf { it > 0 }?.let { "$it tidak dikirim" }).joinToString(", ")
    val before = meta.compaction?.takeIf { it.count > 0 }
        ?.let { "riwayat sudah dipangkas ${it.count}× (±${tokenText(it.tokens_freed)} token)" }
    return listOfNotNull(
        meta.model?.takeIf { it.isNotBlank() }, role?.takeIf { it.isNotBlank() },
        meta.step?.let { "langkah $it" }, if (meta.continuation) "lanjutan" else null,
        meta.temperature?.let { "temp ${num(it)}" }, meta.max_tokens?.let { "max_tokens $it" },
        "total ±${meta.approx_total_tokens} token", cut.ifBlank { null }, before,
        if (meta.truncated) "dipotong batas 2 MB" else null,
    ).joinToString(" · ")
}

/** Keterangan kecil di lembar: peran pesan, ±token, dan tanda pemangkasan. */
fun sheetCaption(sh: LiveSheet): String = listOfNotNull(
    sh.role.takeIf { it.isNotBlank() },
    if (sh.dropped) null else "±${sh.tokens} token",
    when {
        sh.dropped -> "TIDAK DIKIRIM — dibuang pemangkasan riwayat" + (sh.originalChars?.let { " ($it karakter)" } ?: "")
        sh.compactedEarlier -> "DIPANGKAS pada langkah sebelumnya"
        sh.compacted -> "DIPANGKAS" + (sh.originalChars?.let { " dari $it karakter" } ?: "")
        else -> null
    },
    if (sh.truncated) "terpotong (batas ukuran respons)" else null,
).joinToString(" · ")

/**
 * Isi lembar dipecah per paragraf/blok (dibatasi [maxLines] baris per blok) agar LazyColumn hanya menggambar blok
 * yang terlihat: teks ratusan ribu karakter tetap lancar digulir. Gabungan blok (dengan "\n") = teks asli.
 */
fun contextBlocks(text: String, maxLines: Int = 40): List<String> {
    if (text.isEmpty()) return emptyList()
    val out = mutableListOf<String>()
    val cur = mutableListOf<String>()
    for (line in text.split('\n')) {
        cur += line
        if (cur.size >= maxLines || (line.isBlank() && cur.size > 1)) { out += cur.joinToString("\n"); cur.clear() }
    }
    if (cur.isNotEmpty()) out += cur.joinToString("\n")
    return out
}

/** Lembar Membaca diisi konteks asli bila tersedia; bila tidak, tetap rekonstruksi dari log. */
fun readingWithContext(m: LiveMode.Reading, ctx: ModelContext?): LiveMode.Reading =
    if (ctx == null || ctx.messages.isEmpty()) m
    else m.copy(sheets = contextSheets(ctx), meta = contextMetaLine(ctx.meta), reconstructed = false)

/**
 * Lembar bacaan dari log task: deskripsi tugas, isi file yang sudah dibaca agen (terbaru dulu), dan riwayat
 * pikiran agen — inilah yang memang dibaca model saat "membaca konteks".
 */
fun readingSheets(description: String, events: List<id.codingserver.android.data.api.AgentEvent>): List<LiveSheet> {
    fun str(e: id.codingserver.android.data.api.AgentEvent, k: String) = (e.data[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val files = LinkedHashMap<String, String>()
    var pending: String? = null
    for (e in events) {
        when (e.kind) {
            "tool_call" -> pending = if (str(e, "tool") == "read_file")
                ((e.data["args"] as? JsonObject).s("path")) else null
            "observation" -> {
                val p = pending
                if (p != null && str(e, "tool") == "read_file" && str(e, "ok") != "false") {
                    files.remove(p)
                    files[p] = str(e, "text").substringAfter('\n') // buang baris judul "File x (n baris…)"
                }
                pending = null
            }
        }
    }
    val thoughts = events.filter { it.kind == "thought" }.map { str(it, "text") }.filter { it.isNotBlank() }.takeLast(8)
    return buildList {
        add(LiveSheet("Tugas", description.ifBlank { "(tanpa deskripsi)" }))
        files.entries.toList().takeLast(4).reversed().forEach { (p, t) -> add(LiveSheet(p.substringAfterLast('/'), t)) }
        if (thoughts.isNotEmpty()) add(LiveSheet("Riwayat langkah", thoughts.joinToString("\n") { "• $it" }))
    }
}

/** Satu baris rencana di kertas catatan (status: pending | in_progress | done | failed | skipped). */
data class PlanLine(val text: String, val status: String = "pending")

private val DESC_RE = Regex("\"description\"\\s*:\\s*\"")
private val STATUS_RE = Regex("\"status\"\\s*:\\s*\"([a-z_]+)\"")
private val THOUGHT_RE = Regex("\"thought\"\\s*:\\s*\"")

/** Langkah rencana dari JSON update_plan yang sedang di-stream (deskripsi terakhir boleh belum selesai). */
fun parsePlanDraft(text: String): List<PlanLine> {
    val starts = DESC_RE.findAll(text).map { it.range.last + 1 }.toList()
    return starts.mapIndexed { i, st ->
        val end = starts.getOrNull(i + 1) ?: text.length
        val seg = text.substring(st, end)
        val status = STATUS_RE.find(seg)?.groupValues?.get(1) ?: "pending"
        PlanLine(decodePartialJsonString(seg), status)
    }
}

/** Perubahan rencana (update_plan delta): status baru per id langkah dan langkah tambahan. */
data class PlanDelta(val status: Map<String, String> = emptyMap(), val add: List<PlanLine> = emptyList()) {
    /** Rencana tersimpan setelah perubahan ini (langkah yang sudah ikut tersimpan tidak digandakan). */
    fun applyTo(plan: List<id.codingserver.android.data.api.AgentPlanStep>): List<PlanLine> {
        val known = plan.map { it.description }.toSet()
        return plan.map { PlanLine(it.description, status[it.id] ?: it.status) } + add.filter { it.text !in known }
    }
}

private val DELTA_DONE_RE = Regex("\"done\"\\s*:\\s*\\[([^\\]]*\\]?)")
private val DELTA_ID_RE = Regex("\"([^\"]+)\"|(\\d+)(?=\\s*[,\\]])")
private val DELTA_STATUS_RE = Regex("\"status\"\\s*:\\s*\\{([^}]*)")
private val DELTA_PAIR_RE = Regex("\"([^\"]+)\"\\s*:\\s*\"([a-z_]+)\"")
private val DELTA_ADD_RE = Regex("\"add\"\\s*:\\s*\\[")

/** Delta dari JSON update_plan (boleh belum selesai di-stream); null bila berisi rencana lengkap (steps) / belum ada isi. */
fun parsePlanDelta(text: String): PlanDelta? {
    val args = ARGS_RE.find(text)?.let { text.substring(it.range.last) } ?: return null
    if ("\"steps\"" in args) return null
    val addAt = DELTA_ADD_RE.find(args)
    val done = DELTA_DONE_RE.find(args)
    val status = DELTA_STATUS_RE.find(args)
    if (addAt == null && done == null && status == null) return null
    val map = LinkedHashMap<String, String>()
    done?.let { d -> DELTA_ID_RE.findAll(d.groupValues[1]).forEach { m -> map[m.groupValues[1].ifEmpty { m.groupValues[2] }] = "done" } }
    status?.let { s -> DELTA_PAIR_RE.findAll(s.groupValues[1]).forEach { m -> map[m.groupValues[1]] = m.groupValues[2] } }
    return PlanDelta(map, addAt?.let { parsePlanDraft(args.substring(it.range.last)) }.orEmpty())
}

private val ARGS_RE = Regex("\"args\"\\s*:\\s*\\{")
private val ARG_KEY_RE = Regex("\"([A-Za-z_][A-Za-z0-9_]*)\"\\s*:\\s*")

/** Argumen tool (kunci → nilai ringkas) dari JSON yang sedang di-stream; nilai terakhir boleh belum selesai. */
fun parseArgsDraft(text: String): List<Pair<String, String>> {
    val start = ARGS_RE.find(text)?.range?.last?.plus(1) ?: return emptyList()
    val out = mutableListOf<Pair<String, String>>()
    var i = start
    var depth = 0
    while (i < text.length) {
        val m = ARG_KEY_RE.find(text, i) ?: break
        // hanya kunci tingkat pertama di dalam "args"
        depth += text.substring(i, m.range.first).count { it == '{' || it == '[' } -
                 text.substring(i, m.range.first).count { it == '}' || it == ']' }
        if (depth < 0) break
        var j = m.range.last + 1
        val value: String
        if (j < text.length && text[j] == '"') {
            value = decodePartialJsonString(text.substring(j + 1))
            var k = j + 1
            while (k < text.length && text[k] != '"') { if (text[k] == '\\') k++; k++ }
            j = k + 1
        } else {
            var k = j
            var d = 0
            while (k < text.length) {
                val ch = text[k]
                if (ch == '[' || ch == '{') d++
                if (ch == ']' || ch == '}') { if (d == 0) break; d-- }
                if (ch == ',' && d == 0) break
                k++
            }
            value = text.substring(j, k).trim()
            j = k
        }
        if (depth == 0) out += m.groupValues[1] to value.take(300)
        i = j.coerceAtMost(text.length)
        if (i >= text.length) break
    }
    return out
}

/** Isi "thought" (boleh belum selesai) dari JSON tool yang sedang di-stream. */
fun parseThought(text: String): String? = THOUGHT_RE.find(text)?.let { decodePartialJsonString(text.substring(it.range.last + 1)) }

/** Isi jawaban model yang sedang ditulis: tool yang dipanggil, path, dan kode (boleh belum lengkap). */
data class ModelDraft(val tool: String?, val path: String?, val code: String?,
                      val search: String? = null, val replace: String? = null)

private val SEARCH_ARG_RE = Regex("\"search\"\\s*:\\s*\"")
private val REPLACE_ARG_RE = Regex("\"replace\"\\s*:\\s*\"")

/** Bagian SEARCH / REPLACE dari edit_file: di args JSON atau di blok <<<<<<< SEARCH ... ======= ... >>>>>>> REPLACE. */
fun parseSearchReplace(jsonText: String, block: String?): Pair<String?, String?> {
    SEARCH_ARG_RE.find(jsonText)?.let { m ->
        val search = decodePartialJsonString(jsonText.substring(m.range.last + 1))
        val replace = REPLACE_ARG_RE.find(jsonText)?.let { decodePartialJsonString(jsonText.substring(it.range.last + 1)) }
        return search to replace
    }
    val b = block ?: return null to null
    val si = b.indexOf("<<<<<<< SEARCH")
    if (si < 0) return null to null
    val body = b.substring(si).substringAfter('\n', "")
    val sep = Regex("(?m)^=======\\s*$").find(body) ?: return body to null
    val search = body.substring(0, sep.range.first).removeSuffix("\n")
    val rest = body.substring(sep.range.last + 1).removePrefix("\n")
    val end = Regex("(?m)^>>>>>>> REPLACE").find(rest)
    return search to (if (end != null) rest.substring(0, end.range.first).removeSuffix("\n") else rest)
}

private val TOOL_RE = Regex("\"tool\"\\s*:\\s*\"([A-Za-z_]+)\"")
private val PATH_RE = Regex("\"path\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
private val CONTENT_RE = Regex("\"content\"\\s*:\\s*\"")

/** Blok kode berpagar: info (teks setelah ```), isi, dan apakah sudah ditutup. */
data class Fence(val info: String, val body: String, val closed: Boolean)

/** Semua blok kode berpagar (```) dalam teks; blok terakhir boleh belum ditutup (masih di-stream). */
fun fences(text: String): List<Fence> {
    val out = mutableListOf<Fence>()
    var cur: StringBuilder? = null
    var info = ""
    val lines = text.split('\n')
    lines.forEachIndexed { i, line ->
        val t = line.trimStart()
        if (t.startsWith("```")) {
            if (cur == null) { cur = StringBuilder(); info = t.removePrefix("```").trim() }
            else { out += Fence(info, cur.toString(), true); cur = null }
        } else {
            cur?.append(line)
            if (i < lines.lastIndex) cur?.append('\n') // potongan terakhir: belum ada baris baru
        }
    }
    cur?.let { out += Fence(info, it.toString(), false) }
    return out
}

fun fencedBlocks(text: String): List<String> = fences(text).map { it.body }

private fun isToolJson(block: String): Boolean = block.trimStart().startsWith("{") && block.contains("\"tool\"")

/** Uraikan string JSON yang mungkin belum selesai (berhenti di tanda kutip penutup atau akhir teks). */
fun decodePartialJsonString(s: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch == '"') break
        if (ch == '\\' && i + 1 < s.length) {
            when (val n = s[i + 1]) {
                'n' -> sb.append('\n')
                't' -> sb.append('\t')
                'r' -> {}
                'b' -> sb.append('\b')
                'f' -> sb.append('\u000C')
                'u' -> {
                    if (i + 5 < s.length) {
                        s.substring(i + 2, i + 6).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                        i += 4
                    } else return sb.toString()
                }
                else -> sb.append(n)
            }
            i += 2
            continue
        }
        if (ch == '\\') break // garis miring terbalik terakhir: sisa escape belum datang
        sb.append(ch)
        i++
    }
    return sb.toString()
}

fun parseModelDraft(text: String): ModelDraft {
    val tool = TOOL_RE.find(text)?.groupValues?.get(1)
    val path = PATH_RE.find(text)?.groupValues?.get(1)?.let(::decodePartialJsonString)
    var code = fencedBlocks(text).firstOrNull { !isToolJson(it) }
    if (code == null) {
        CONTENT_RE.find(text)?.let { m -> code = decodePartialJsonString(text.substring(m.range.last + 1)) }
    }
    val (search, replace) = if (tool == "edit_file") parseSearchReplace(text, code) else (null to null)
    return ModelDraft(tool, path, code, search, replace)
}

private fun JsonObject?.s(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull

private fun JsonObject?.list(key: String): String =
    (this?.get(key) as? JsonArray)?.joinToString(" ") { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }.orEmpty()

/** Baris perintah yang ditampilkan di terminal untuk sebuah tool. */
fun toolCommand(tool: String, args: JsonObject?): String {
    val path = args.s("path").orEmpty()
    return when (tool) {
        "run_file" -> "run $path ${args.list("args")}".trim()
        "build_file" -> "build $path"
        "run_tests" -> "test ${args.s("id").orEmpty()}".trim()
        "install_deps" -> "install ${args.s("kind").orEmpty()} ${args.list("packages")}".trim().replace(Regex("\\s+"), " ")
        "list_dir" -> "ls ${path.ifBlank { "." }}"
        "search" -> "grep \"${args.s("query") ?: args.s("pattern").orEmpty()}\" ${path}".trim()
        "project_info" -> "project-info"
        "list_tests" -> "list-tests"
        "git_status" -> "git status"
        "git_diff" -> "git diff $path".trim()
        "update_plan" -> "update-plan"
        "delete_file" -> "rm $path"
        "finish" -> "finish"
        else -> "$tool ${args?.toString().orEmpty()}".trim()
    }
}

/**
 * @param readFiles file yang sudah dibaca agen (dari log), dipakai sebagai "lembar catatan" saat membaca konteks.
 */
fun liveMode(act: AgentActivity?, statusText: String, currentOp: String, sheets: List<LiveSheet> = emptyList()): LiveMode {
    if (act == null) return LiveMode.Waiting(statusText, currentOp)
    val who = listOf(roleName(act.role.orEmpty()), act.model.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
    if (act.kind == "model") {
        val phase = act.phase.orEmpty()
        // Lanjutan write_file: model hanya menulis isi file.
        act.target_path?.let { p ->
            val code = fencedBlocks(act.text).firstOrNull() ?: act.text.takeIf { "```" !in it }.orEmpty()
            return LiveMode.Editor(p, code, writing = true, status = if (phase == "writing") "✍ Menulis…" else "Menyiapkan…")
        }
        if (phase == "loading") return LiveMode.Loading(who, act.model.orEmpty())
        if (phase == "prompt") return LiveMode.Reading(who, sheets.ifEmpty { listOf(LiveSheet("Tugas", currentOp)) },
                                                       reconstructed = true)
        if (phase == "thinking") return LiveMode.Thinking(who, act.reasoning, note = "Berpikir")
        val d = parseModelDraft(act.text)
        if (d.tool == "update_plan") {
            val delta = parsePlanDelta(act.text)
            return LiveMode.Planning(who, parseThought(act.text).orEmpty(),
                                     if (delta == null) parsePlanDraft(act.text) else emptyList(), writing = true, delta = delta)
        }
        if (d.tool == "edit_file" && d.search != null) {
            return LiveMode.Editor(d.path ?: "(file)", "", writing = true,
                status = if (d.replace == null) "🔍 Mencari bagian yang diganti…" else "✍ Menulis kode baru…",
                search = d.search, replace = d.replace)
        }
        if (d.tool in WRITE_TOOLS && d.code != null) {
            return LiveMode.Editor(d.path ?: "(file baru)", d.code!!, writing = true,
                status = if (d.tool == "edit_file") "✍ Menyusun editan…" else "✍ Menulis…")
        }
        val thought = parseThought(act.text)
        // Alat sudah diketahui → kertas langkah; belum → otak yang "mengeluarkan" isi pikirannya.
        if (d.tool != null) return LiveMode.StepNote(who, thought.orEmpty(), d.tool, parseArgsDraft(act.text))
        return LiveMode.Thinking(who, thought?.takeIf { it.isNotBlank() } ?: act.text, note = "Menyusun langkah berikutnya")
    }
    // kind == "tool"
    val tool = act.tool.orEmpty()
    val args = act.args as? JsonObject
    val path = act.path ?: args.s("path").orEmpty()
    return when {
        tool == "update_plan" -> {
            val steps = (args?.get("steps") as? JsonArray).orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                PlanLine(o.s("description").orEmpty(), o.s("status") ?: "pending")
            }
            LiveMode.Planning(who, act.thought, steps, writing = !act.done,
                              delta = args?.let { parsePlanDelta("\"args\": $it") })
        }
        tool in WRITE_TOOLS -> {
            val status = when {
                !act.done -> "💾 Menyimpan…"
                act.ok == false -> "⚠ Gagal"
                "MENUNGGU" in act.output -> "⏸ Menunggu persetujuan"
                "GAGAL" in act.output -> "⚠ Cek otomatis gagal"
                else -> "✓ Tersimpan"
            }
            val applied = act.done && act.ok == true && "DITERAPKAN" in act.output
            if (tool == "edit_file") {
                val (search, replace) = parseSearchReplace(args?.toString().orEmpty(), act.code.takeIf { it.isNotBlank() })
                if (search != null) {
                    // Sudah diterapkan: file baru, kode pengganti disorot. Belum: file lama + diff merah/hijau.
                    val file = act.file
                    return if (applied && file != null) {
                        // File di server sudah berubah: susun ulang versi lama agar proses mengetik bisa diputar ulang.
                        if (replace != null && replace.isNotEmpty() && file.contains(replace))
                            LiveMode.Editor(path, "", false, status, ok = act.ok.takeIf { act.done }, search = search,
                                            replace = replace, base = file.replaceFirst(replace, search))
                        else LiveMode.Editor(path, file, false, status, ok = act.ok.takeIf { act.done }, replace = replace)
                    } else LiveMode.Editor(path, "", !act.done, status, ok = act.ok.takeIf { act.done },
                                         search = search, replace = replace ?: "")
                }
            }
            // Editan yang belum diterapkan: tampilkan blok editan dari model, bukan file lama.
            val code = if ((applied || tool == "write_file") && act.file != null) act.file
                       else act.code.ifBlank { act.file.orEmpty() }
            LiveMode.Editor(path, code, writing = false, status = status, ok = act.ok.takeIf { act.done })
        }
        tool == "read_file" -> LiveMode.Editor(path, act.file ?: act.output, writing = false,
            status = if (act.done) "📖 Dibaca" else "📖 Membaca…", readOnly = true, ok = act.ok.takeIf { act.done })
        else -> LiveMode.Terminal(toolCommand(tool, args), act.process_id.takeIf { tool in PROCESS_TOOLS },
            act.output, running = !act.done, ok = act.ok.takeIf { act.done })
    }
}

/** Bahasa (untuk pewarnaan sintaks) dari ekstensi file. */
fun languageOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "py" -> "python"
    "kt", "kts" -> "kotlin"
    "java" -> "java"
    "js", "mjs", "cjs", "jsx" -> "javascript"
    "ts", "tsx" -> "typescript"
    "c", "h" -> "c"
    "cc", "cpp", "cxx", "hpp", "hh" -> "cpp"
    "go" -> "go"
    "rs" -> "rust"
    "sh", "bash" -> "shell"
    "php" -> "php"
    "rb" -> "ruby"
    "lua" -> "lua"
    "dart" -> "dart"
    "zig" -> "zig"
    "pl", "pm" -> "perl"
    "json" -> "json"
    "md" -> "markdown"
    "html", "htm", "xml" -> "html"
    "css" -> "css"
    "sql" -> "sql"
    else -> "text"
}

/** Hapus kode warna ANSI dari output terminal. */
fun stripAnsi(s: String): String = s.replace(Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]"), "")


/** Jenis baris editor Live. */
enum class EdKind { NORMAL, MATCH, DEL, ADD }

data class EdLine(val text: String, val kind: EdKind, val num: Int?)

private fun splitLines(t: String): List<String> = if (t.isEmpty()) emptyList() else t.removeSuffix("\n").split('\n')

/**
 * Baris yang ditampilkan editor + indeks baris fokus (kursor / bagian yang disorot).
 * [base] = isi file (null bila belum/ tidak bisa dimuat). Tanpa search: tampilkan [base] apa adanya, dengan
 * [replace] disorot hijau bila ditemukan. Dengan search: bagian lama merah (DEL) lalu kode baru hijau (ADD).
 */
fun editLines(base: String?, search: String?, replace: String?): Pair<List<EdLine>, Int> {
    fun numbered(lines: List<String>, kind: EdKind, start: Int) = lines.mapIndexed { i, l -> EdLine(l, kind, start + i) }
    if (search == null) {
        val lines = splitLines(base.orEmpty())
        val r = replace?.takeIf { it.isNotBlank() }
        val idx = r?.let { base?.indexOf(it) } ?: -1
        if (base == null || idx < 0) return numbered(lines, EdKind.NORMAL, 1) to lines.lastIndex.coerceAtLeast(0)
        val first = base.substring(0, idx).count { it == '\n' }
        val last = first + r!!.removeSuffix("\n").count { it == '\n' }
        return lines.mapIndexed { i, l -> EdLine(l, if (i in first..last) EdKind.ADD else EdKind.NORMAL, i + 1) } to last
    }
    if (base == null || search.isEmpty() || base.indexOf(search) < 0) {
        // File belum dimuat / bagian lama tidak (lagi) ditemukan: tampilkan editannya saja.
        if (base != null && search.isNotEmpty()) {
            // Pencarian masih di-stream: sorot awalan yang cocok.
            val pre = generateSequence(search.take(200)) { it.dropLast(1).takeIf { s -> s.length >= 8 } }.firstOrNull { base.contains(it) }
            if (pre != null && replace == null) {
                val idx = base.indexOf(pre)
                val first = base.substring(0, idx).count { it == '\n' }
                val last = first + pre.count { it == '\n' }
                return splitLines(base).mapIndexed { i, l -> EdLine(l, if (i in first..last) EdKind.MATCH else EdKind.NORMAL, i + 1) } to last
            }
        }
        val del = splitLines(search).map { EdLine(it, EdKind.DEL, null) }
        val add = replace?.let { numbered(splitLines(it).ifEmpty { listOf("") }, EdKind.ADD, 1) }.orEmpty()
        return (del + add) to (del.size + add.size - 1).coerceAtLeast(0)
    }
    val idx = base.indexOf(search)
    val lineStart = base.lastIndexOf('\n', idx - 1) + 1
    val endIdx = idx + search.length
    val nl = base.indexOf('\n', if (search.endsWith("\n")) endIdx - 1 else endIdx)
    val lineEnd = if (nl < 0) base.length else nl
    val before = splitLines(base.substring(0, lineStart))
    val after = if (lineEnd >= base.length) emptyList() else splitLines(base.substring(lineEnd + 1))
    val block = base.substring(lineStart, lineEnd)
    if (replace == null) {
        val out = numbered(before, EdKind.NORMAL, 1) + numbered(splitLines(block).ifEmpty { listOf("") }, EdKind.MATCH, before.size + 1)
        return (out + numbered(after, EdKind.NORMAL, out.size + 1)) to (before.size + splitLines(block).size - 1).coerceAtLeast(0)
    }
    val added = base.substring(lineStart, idx) + replace + base.substring(endIdx, lineEnd)
    val del = splitLines(block).map { EdLine(it, EdKind.DEL, null) }
    val add = numbered(added.split('\n'), EdKind.ADD, before.size + 1)
    val out = numbered(before, EdKind.NORMAL, 1) + del + add
    return (out + numbered(after, EdKind.NORMAL, before.size + add.size + 1)) to (out.size - 1)
}


// ------------------------------------------------------------------ AI Chat & AI Lab

private val FILE_ATTR = Regex("(?:^|\\s)(?:file|path|filename)\\s*[=:]\\s*[\"']?([^\\s\"']+)", RegexOption.IGNORE_CASE)
private val LANG_EXT = mapOf("python" to "py", "py" to "py", "kotlin" to "kt", "java" to "java", "javascript" to "js",
    "js" to "js", "typescript" to "ts", "ts" to "ts", "c" to "c", "cpp" to "cpp", "c++" to "cpp", "go" to "go", "rust" to "rs",
    "rs" to "rs", "bash" to "sh", "sh" to "sh", "shell" to "sh", "php" to "php", "ruby" to "rb", "lua" to "lua", "dart" to "dart",
    "zig" to "zig", "perl" to "pl", "json" to "json", "html" to "html", "css" to "css", "sql" to "sql", "toml" to "toml")

/**
 * Layar Live AI Chat dari jawaban yang sedang di-stream: berpikir → otak; blok kode file= → editor yang
 * sedang diketik (blok `edit` → diff di file asli); teks biasa → catatan pikiran "menulis jawaban".
 */
fun chatLiveMode(content: String, reasoning: String, model: String, streaming: Boolean, phase: String = ""): LiveMode {
    if (!streaming && content.isBlank()) return LiveMode.Waiting("Belum ada jawaban yang sedang ditulis",
        "Kirim pertanyaan di AI Chat; layar ini otomatis menampilkan prosesnya.")
    // Menunggu token pertama: model membaca system prompt + riwayat + pertanyaan (isinya diambil dari server).
    if (content.isBlank() && reasoning.isBlank() && phase == "prompt") {
        return LiveMode.Reading(model, listOf(LiveSheet("Percakapan", "Model sedang membaca system prompt, riwayat " +
            "percakapan, dan pertanyaanmu…")), reconstructed = true)
    }
    if (content.isBlank()) {
        return LiveMode.Thinking(model, reasoning, note = if (reasoning.isBlank()) "Menyiapkan jawaban…" else "Berpikir")
    }
    val fs = fences(content)
    val last = fs.lastOrNull()
    // Blok file terakhir (sedang ditulis, atau baru selesai dan hanya diikuti sedikit teks).
    val tail = if (last != null && last.closed) content.substringAfterLast("```") else ""
    if (last != null && (!last.closed || tail.trim().length < 40)) {
        val path = FILE_ATTR.find(last.info)?.groupValues?.get(1)
        val lang = last.info.substringBefore(' ').lowercase()
        val writing = streaming && !last.closed
        if (path != null && lang == "edit") {
            val (search, replace) = parseSearchReplace("{}", last.body)
            if (search != null) return LiveMode.Editor(path, "", writing,
                status = if (!writing) "✓ Editan selesai ditulis" else if (replace == null) "🔍 Mencari bagian yang diganti…"
                         else "✍ Menulis kode baru…", search = search, replace = replace)
        }
        val shownPath = path ?: ("potongan-kode." + (LANG_EXT[lang] ?: "txt"))
        return LiveMode.Editor(shownPath, last.body, writing, status = if (writing) "✍ Menulis…" else "✓ Selesai ditulis")
    }
    // Penjelasan/teks biasa → ditulis di kertas catatan (bukan layar "berpikir").
    val prose = (if (last != null) content.substringAfterLast("```") else content).trim()
    return LiveMode.Answer(model, prose.ifBlank { content.trim() }, writing = streaming)
}

/** Layar Live AI Lab (Uji Model) dari proses model yang sedang menguji satu kasus. */
fun benchLiveMode(l: id.codingserver.android.data.api.BenchLive?, runStatus: String): LiveMode {
    if (l == null) return LiveMode.Waiting(if (runStatus == "PENDING") "Menunggu giliran uji" else "Uji model: $runStatus", "")
    val model = l.model.orEmpty()
    return when (l.phase) {
        "loading" -> LiveMode.Loading(model, model)
        "prompt" -> LiveMode.Reading(model, listOf(LiveSheet(l.case ?: "Kasus uji", l.prompt.ifBlank { l.case.orEmpty() })),
                                     reconstructed = true)
        "thinking" -> LiveMode.Thinking(model, l.text, note = "Berpikir · ${l.case.orEmpty()}")
        "writing" -> liveMode(AgentActivity(kind = "model", phase = "writing", text = l.answer.ifBlank { l.text }, model = model), "", "")
        "checking" -> LiveMode.Waiting("🧪 Memeriksa hasil", "Format & tes sandbox · ${l.case.orEmpty()}")
        else -> LiveMode.Waiting(l.phase, l.case.orEmpty())
    }
}
