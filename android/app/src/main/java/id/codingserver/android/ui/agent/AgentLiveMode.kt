package id.codingserver.android.ui.agent

import id.codingserver.android.data.api.AgentActivity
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

    /** Model membaca konteks (prompt): animasi lembar-lembar catatan yang dibaca. */
    data class Reading(val who: String, val sheets: List<String>) : LiveMode {
        override val key get() = "read"
    }

    /** Menulis rencana: kertas catatan yang ditulisi langkah demi langkah. */
    data class Planning(val who: String, val thought: String, val steps: List<PlanLine>, val writing: Boolean) : LiveMode {
        override val key get() = "plan"
    }

    /** Model dimuat ke RAM. */
    data class Loading(val who: String, val model: String) : LiveMode {
        override val key get() = "load"
    }

    data class Editor(
        val path: String, val code: String, val writing: Boolean, val status: String,
        val readOnly: Boolean = false, val ok: Boolean? = null,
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

/** Isi "thought" (boleh belum selesai) dari JSON tool yang sedang di-stream. */
fun parseThought(text: String): String? = THOUGHT_RE.find(text)?.let { decodePartialJsonString(text.substring(it.range.last + 1)) }

/** Isi jawaban model yang sedang ditulis: tool yang dipanggil, path, dan kode (boleh belum lengkap). */
data class ModelDraft(val tool: String?, val path: String?, val code: String?)

private val TOOL_RE = Regex("\"tool\"\\s*:\\s*\"([A-Za-z_]+)\"")
private val PATH_RE = Regex("\"path\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
private val CONTENT_RE = Regex("\"content\"\\s*:\\s*\"")

/** Blok kode berpagar (```) dalam teks; blok terakhir boleh belum ditutup (masih di-stream). */
fun fencedBlocks(text: String): List<String> {
    val out = mutableListOf<String>()
    var cur: StringBuilder? = null
    val lines = text.split('\n')
    lines.forEachIndexed { i, line ->
        if (line.trimStart().startsWith("```")) {
            if (cur == null) cur = StringBuilder() else { out += cur.toString(); cur = null }
        } else {
            cur?.append(line)
            if (i < lines.lastIndex) cur?.append('\n') // potongan terakhir: belum ada baris baru
        }
    }
    cur?.let { out += it.toString() }
    return out
}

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
    return ModelDraft(tool, path, code)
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
fun liveMode(act: AgentActivity?, statusText: String, currentOp: String, readFiles: List<String> = emptyList()): LiveMode {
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
        if (phase == "prompt") {
            val sheets = (listOf("Tugas") + readFiles.takeLast(5).reversed().map { it.substringAfterLast('/') } +
                          listOf("Riwayat langkah")).distinct()
            return LiveMode.Reading(who, sheets)
        }
        if (phase == "thinking") return LiveMode.Thinking(who, act.reasoning, note = "Berpikir")
        val d = parseModelDraft(act.text)
        if (d.tool == "update_plan") {
            return LiveMode.Planning(who, parseThought(act.text).orEmpty(), parsePlanDraft(act.text), writing = true)
        }
        if (d.tool in WRITE_TOOLS && d.code != null) {
            return LiveMode.Editor(d.path ?: "(file baru)", d.code!!, writing = true,
                status = if (d.tool == "edit_file") "✍ Menyusun editan…" else "✍ Menulis…")
        }
        val note = when {
            d.tool in PROCESS_TOOLS -> "Menyiapkan perintah ${d.tool}…"
            d.tool != null -> "Memanggil ${d.tool}…"
            else -> "Menyusun langkah berikutnya"
        }
        // Tampilkan isi "thought" yang rapi, bukan JSON mentah.
        val shown = parseThought(act.text)?.takeIf { it.isNotBlank() } ?: act.text
        return LiveMode.Thinking(who, shown, note = note)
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
            LiveMode.Planning(who, act.thought, steps, writing = !act.done)
        }
        tool in WRITE_TOOLS -> {
            val status = when {
                !act.done -> "💾 Menyimpan…"
                act.ok == false -> "⚠ Gagal"
                "MENUNGGU" in act.output -> "⏸ Menunggu persetujuan"
                "GAGAL" in act.output -> "⚠ Cek otomatis gagal"
                else -> "✓ Tersimpan"
            }
            // Editan yang belum diterapkan: tampilkan blok editan dari model, bukan file lama.
            val applied = act.done && act.ok == true && "DITERAPKAN" in act.output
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
