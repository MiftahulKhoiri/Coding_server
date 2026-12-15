package id.codingserver.android

import id.codingserver.android.data.api.AgentActivity
import id.codingserver.android.data.api.AgentPlanStep
import id.codingserver.android.data.api.AgentTask
import id.codingserver.android.data.api.ApiJson
import id.codingserver.android.ui.agent.LiveMode
import id.codingserver.android.ui.agent.parsePlanDelta
import id.codingserver.android.ui.agent.PlanLine
import id.codingserver.android.ui.agent.LiveSheet
import id.codingserver.android.ui.agent.EdKind
import id.codingserver.android.ui.agent.editLines
import id.codingserver.android.ui.agent.parseSearchReplace
import id.codingserver.android.ui.agent.readingSheets
import id.codingserver.android.ui.agent.parseArgsDraft
import id.codingserver.android.ui.agent.thoughtNotes
import id.codingserver.android.ui.agent.grownCount
import id.codingserver.android.ui.agent.birthTime
import id.codingserver.android.ui.agent.START_NEURONS
import id.codingserver.android.ui.agent.MAX_NEURONS
import id.codingserver.android.ui.agent.buildNeuralNet
import id.codingserver.android.ui.agent.NeuroSim
import id.codingserver.android.ui.agent.noteLines
import id.codingserver.android.ui.agent.NoteLine
import id.codingserver.android.ui.agent.chatLiveMode
import id.codingserver.android.ui.agent.benchLiveMode
import id.codingserver.android.data.api.BenchLive
import id.codingserver.android.data.api.AgentEvent
import id.codingserver.android.ui.agent.decodePartialJsonString
import id.codingserver.android.ui.agent.fencedBlocks
import id.codingserver.android.ui.agent.languageOf
import id.codingserver.android.ui.agent.liveMode
import id.codingserver.android.ui.agent.parseModelDraft
import id.codingserver.android.ui.agent.stripAnsi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layar Live agen: dari aktivitas server ke editor / terminal / berpikir. */
class AgentLiveModeTest {
    private val json = "```json\n{\"thought\": \"tulis\", \"tool\": \"write_file\", \"args\": {\"path\": \"src/app.py\"}}\n```\n"

    @Test fun draftWhileModelStreamsCode() {
        val d = parseModelDraft(json + "```python\nprint('a')\nfor i in ra")
        assertEquals("write_file", d.tool)
        assertEquals("src/app.py", d.path)
        assertEquals("print('a')\nfor i in ra", d.code)
    }

    @Test fun draftWithInlineJsonContent() {
        val d = parseModelDraft("{\"tool\": \"write_file\", \"args\": {\"path\": \"a.c\", \"content\": \"int main() {\\n  puts(\\\"hi\\\");\\n")
        assertEquals("a.c", d.path)
        assertEquals("int main() {\n  puts(\"hi\");\n", d.code)
    }

    @Test fun draftWithoutCodeYet() {
        val d = parseModelDraft("```json\n{\"thought\": \"cek dulu\", \"tool\": \"run_tests\"")
        assertEquals("run_tests", d.tool)
        assertNull(d.code)
    }

    @Test fun partialJsonStringAndFences() {
        assertEquals("a\tb\"c", decodePartialJsonString("a\\tb\\\"c\" sisanya"))
        assertEquals("abc", decodePartialJsonString("abc\\"))
        assertEquals("é", decodePartialJsonString("\\u00e9"))
        assertEquals(listOf("x\n", "y\n"), fencedBlocks("```\nx\n```\nteks\n```py\ny\n"))
    }

    @Test fun modelWritingCodeShowsEditor() {
        val m = liveMode(AgentActivity(kind = "model", phase = "writing", text = json + "```python\nx = 1\n"), "", "")
        assertTrue(m is LiveMode.Editor)
        m as LiveMode.Editor
        assertEquals("src/app.py", m.path); assertEquals("x = 1\n", m.code); assertTrue(m.writing)
    }

    @Test fun continuationShowsEditorForTargetPath() {
        val m = liveMode(AgentActivity(kind = "model", phase = "writing", text = "```js\nlet a = 1", target_path = "a.js"), "", "")
        assertEquals(LiveMode.Editor("a.js", "let a = 1", writing = true, status = "✍ Menulis…"), m)
    }

    @Test fun thinkingLoadingAndReading() {
        assertEquals(LiveMode.Loading("q", "q"), liveMode(AgentActivity(kind = "model", phase = "loading", model = "q"), "", ""))
        val sheets = listOf(LiveSheet("Tugas", "perbaiki"))
        assertEquals(LiveMode.Reading("", sheets, reconstructed = true),
                     liveMode(AgentActivity(kind = "model", phase = "prompt"), "", "", sheets))
        val t = liveMode(AgentActivity(kind = "model", phase = "thinking", reasoning = "hmm", role = "planner", model = "q"), "", "")
        assertEquals("hmm", (t as LiveMode.Thinking).text)
        assertTrue(t.who.contains("Perencana") && t.who.contains("q"))
        // Alat sudah diketahui → kertas langkah (pikiran + alat + argumen), bukan JSON mentah
        val w = liveMode(AgentActivity(kind = "model", phase = "writing",
            text = "{\"thought\": \"Melihat struktur\", \"tool\": \"list_dir\", \"args\": {\"path\": \"sr"), "", "")
        assertEquals(LiveMode.StepNote("", "Melihat struktur", "list_dir", listOf("path" to "sr")), w)
        // Alat belum diketahui → otak dengan catatan pikiran
        val b = liveMode(AgentActivity(kind = "model", phase = "writing", text = "{\"thought\": \"Error: test gagal. Perlu pindah"), "", "")
        assertEquals("Error: test gagal. Perlu pindah", (b as LiveMode.Thinking).text)
    }

    @Test fun planBeingWrittenShowsNotebook() {
        val txt = "{\"thought\": \"Membuat rencana\", \"tool\": \"update_plan\", \"args\": {\"steps\": [{\"id\": 1, " +
            "\"description\": \"Jalankan cargo test\", \"status\": \"done\"}, {\"id\": 2, \"description\": \"Perbaiki err"
        val m = liveMode(AgentActivity(kind = "model", phase = "writing", text = txt), "", "")
        assertEquals(LiveMode.Planning("", "Membuat rencana",
            listOf(PlanLine("Jalankan cargo test", "done"), PlanLine("Perbaiki err", "pending")), writing = true), m)
        val args = kotlinx.serialization.json.Json.parseToJsonElement(
            "{\"steps\": [{\"description\": \"A\", \"status\": \"in_progress\"}]}")
        val t = liveMode(AgentActivity(kind = "tool", tool = "update_plan", args = args, done = true, thought = "x"), "", "")
        assertEquals(LiveMode.Planning("", "x", listOf(PlanLine("A", "in_progress")), writing = false), t)
    }

    @Test fun planDeltaUpdatesSavedPlan() {
        val plan = listOf(AgentPlanStep(id = "1", description = "A", status = "in_progress"),
                          AgentPlanStep(id = "2", description = "B"), AgentPlanStep(id = "12", description = "C"))
        // masih di-stream: id angka yang belum selesai ("1" dari "12") belum dihitung
        val draft = parsePlanDelta("{\"tool\": \"update_plan\", \"args\": {\"done\": [\"1\", 1")!!
        assertEquals(mapOf("1" to "done"), draft.status)
        val txt = "{\"thought\": \"lanjut\", \"tool\": \"update_plan\", \"args\": {\"done\": [1, \"12\"], " +
            "\"status\": {\"2\": \"in_progress\"}, \"add\": [{\"description\": \"Langkah ba"
        val m = liveMode(AgentActivity(kind = "model", phase = "writing", text = txt), "", "") as LiveMode.Planning
        assertEquals(listOf(PlanLine("A", "done"), PlanLine("B", "in_progress"), PlanLine("C", "done"), PlanLine("Langkah ba")),
                     m.delta!!.applyTo(plan))
        // tool berjalan: argumen lengkap; langkah yang sudah tersimpan tidak digandakan
        val args = kotlinx.serialization.json.Json.parseToJsonElement("{\"done\": [\"2\"], \"add\": [{\"description\": \"C\"}]}")
        val t = liveMode(AgentActivity(kind = "tool", tool = "update_plan", args = args), "", "") as LiveMode.Planning
        assertEquals(listOf(PlanLine("A", "in_progress"), PlanLine("B", "done"), PlanLine("C")), t.delta!!.applyTo(plan))
        assertEquals(null, parsePlanDelta("{\"tool\": \"update_plan\", \"args\": {\"steps\": [{\"description\": \"A\""))
    }

    @Test fun runTestsToolShowsTerminalWithProcess() {
        val args = JsonObject(mapOf("id" to JsonPrimitive("pytest")))
        val m = liveMode(AgentActivity(kind = "tool", tool = "run_tests", args = args, process_id = "J1"), "", "")
        assertEquals(LiveMode.Terminal("test pytest", "J1", "", running = true, ok = null), m)
    }

    @Test fun listDirShowsTerminalWithOutputAfterDone() {
        val args = JsonObject(mapOf("path" to JsonPrimitive("src")))
        val m = liveMode(AgentActivity(kind = "tool", tool = "list_dir", args = args, done = true, ok = true, output = "a.py"), "", "")
        m as LiveMode.Terminal
        assertEquals("ls src", m.command); assertNull(m.processId); assertEquals("a.py", m.output)
    }

    @Test fun appliedWriteShowsSavedFile() {
        val m = liveMode(AgentActivity(kind = "tool", tool = "write_file", path = "a.py", code = "draft", done = true,
                                       ok = true, output = "Proposal #1 DITERAPKAN otomatis", file = "final\n"), "", "")
        m as LiveMode.Editor
        assertEquals("final\n", m.code); assertEquals("✓ Tersimpan", m.status)
        val pending = liveMode(AgentActivity(kind = "tool", tool = "edit_file", path = "a.py",
                                             code = "<<<<<<< SEARCH\nold\n=======\nnew\n>>>>>>> REPLACE\n",
                                             done = true, ok = true, output = "MENUNGGU persetujuan", file = "lama"), "", "")
        pending as LiveMode.Editor
        assertEquals("old", pending.search); assertEquals("new", pending.replace); assertEquals("⏸ Menunggu persetujuan", pending.status)
    }

    @Test fun readFileIsReadOnlyEditor() {
        val m = liveMode(AgentActivity(kind = "tool", tool = "read_file", path = "m.go", file = "package main"), "", "")
        m as LiveMode.Editor
        assertTrue(m.readOnly); assertEquals("package main", m.code)
    }

    @Test fun noActivityIsWaiting() {
        assertEquals(LiveMode.Waiting("Antre", "x"), liveMode(null, "Antre", "x"))
    }

    @Test fun helpers() {
        assertEquals("python", languageOf("a/b.py")); assertEquals("cpp", languageOf("x.hpp")); assertEquals("text", languageOf("Makefile"))
        assertEquals("ok merah", stripAnsi("ok \u001B[31mmerah\u001B[0m"))
    }

    @Test fun activityDecodesFromServerJson() {
        val t = ApiJson.decodeFromString(AgentTask.serializer(), """{"id":"t","activity":{"id":3,"kind":"tool","tool":"run_file",
            "args":{"path":"a.py","args":["1"]},"path":"a.py","code":"","done":false,"ok":null,"output":"","file":null,
            "process_id":"P","started":1.0,"thought":"jalan"}}""")
        val m = liveMode(t.activity, "", "")
        assertEquals(LiveMode.Terminal("run a.py 1", "P", "", running = true, ok = null), m)
    }

    @Test fun searchReplaceFromJsonArgsAndBlock() {
        assertEquals("a = 1" to "a = 2", parseSearchReplace("{\"search\": \"a = 1\", \"replace\": \"a = 2\"}", null))
        assertEquals("a = 1" to null, parseSearchReplace("{\"search\": \"a = 1\", \"rep", null))
        val block = "<<<<<<< SEARCH\nx = 1\n=======\nx = 2\ny = 3"
        assertEquals("x = 1" to "x = 2\ny = 3", parseSearchReplace("{}", block))
        assertEquals("x = 1" to "x = 2", parseSearchReplace("{}", "<<<<<<< SEARCH\nx = 1\n=======\nx = 2\n>>>>>>> REPLACE\n"))
    }

    @Test fun modelWritingInlineEditShowsEditorDiff() {
        val txt = "{\"thought\": \"ubah\", \"tool\": \"edit_file\", \"args\": {\"path\": \"m.rs\", " +
            "\"search\": \"let a = 1;\", \"replace\": \"let a = 2"
        val m = liveMode(AgentActivity(kind = "model", phase = "writing", text = txt), "", "") as LiveMode.Editor
        assertEquals("m.rs", m.path); assertEquals("let a = 1;", m.search); assertEquals("let a = 2", m.replace)
    }

    @Test fun editLinesShowsDiffInPlace() {
        val base = "fn main() {\n    let a = 1;\n    println!(a);\n}\n"
        val (lines, focus) = editLines(base, "    let a = 1;", "    let a = 2;\n    let b = 3;")
        assertEquals(listOf(EdKind.NORMAL, EdKind.DEL, EdKind.ADD, EdKind.ADD, EdKind.NORMAL, EdKind.NORMAL), lines.map { it.kind })
        assertEquals("    let b = 3;", lines[focus].text)
        assertEquals(listOf(1, null, 2, 3, 4, 5), lines.map { it.num })
        // pencarian belum selesai: bagian yang cocok disorot
        val (l2, _) = editLines(base, "    let a = 1;", null)
        assertEquals(EdKind.MATCH, l2[1].kind)
        // file belum dimuat: tampil editan saja
        val (l3, _) = editLines(null, "x", "y")
        assertEquals(listOf(EdKind.DEL, EdKind.ADD), l3.map { it.kind })
        // sudah diterapkan: kode baru disorot di file
        val (l4, f4) = editLines("a\nb\nc", null, "b")
        assertEquals(EdKind.ADD, l4[1].kind); assertEquals(1, f4)
    }

    @Test fun readingSheetsUseRealContent() {
        fun ev(id: Int, kind: String, vararg kv: Pair<String, kotlinx.serialization.json.JsonElement>) =
            AgentEvent(id, kind = kind, data = JsonObject(kv.toMap()))
        val events = listOf(
            ev(1, "thought", "text" to JsonPrimitive("lihat main")),
            ev(2, "tool_call", "tool" to JsonPrimitive("read_file"), "args" to JsonObject(mapOf("path" to JsonPrimitive("src/main.rs")))),
            ev(3, "observation", "tool" to JsonPrimitive("read_file"), "ok" to JsonPrimitive(true),
               "text" to JsonPrimitive("File src/main.rs (1 baris):\n    1| fn main() {}")),
        )
        val sheets = readingSheets("tes kode", events)
        assertEquals(listOf("Tugas", "main.rs", "Riwayat langkah"), sheets.map { it.title })
        assertEquals("tes kode", sheets[0].text)
        assertEquals("    1| fn main() {}", sheets[1].text)
        assertEquals("• lihat main", sheets[2].text)
    }

    @Test fun appliedEditReplaysTypingOnOldFile() {
        val args = kotlinx.serialization.json.Json.parseToJsonElement(
            "{\"path\": \"Cargo.toml\", \"search\": \"[dependencies]\", \"replace\": \"[dependencies]\\n[[bin]]\"}")
        val m = liveMode(AgentActivity(kind = "tool", tool = "edit_file", args = args, path = "Cargo.toml", done = true, ok = true,
                                       output = "Proposal #3 DITERAPKAN otomatis", file = "[package]\n[dependencies]\n[[bin]]\n"), "", "")
        m as LiveMode.Editor
        assertEquals("[dependencies]", m.search); assertEquals("[dependencies]\n[[bin]]", m.replace)
        assertEquals("[package]\n[dependencies]\n", m.base)
    }

    @Test fun argsDraftAndThoughtNotes() {
        val t = "{\"tool\": \"run_file\", \"args\": {\"path\": \"a.py\", \"args\": [\"1\", \"2\"], \"stdin\": \"x\\ny\"}}"
        assertEquals(listOf("path" to "a.py", "args" to "[\"1\", \"2\"]", "stdin" to "x\ny"), parseArgsDraft(t))
        assertEquals(listOf("path" to "src/ma"), parseArgsDraft("{\"args\": {\"path\": \"src/ma"))
        assertEquals(emptyList<Pair<String, String>>(), parseArgsDraft("{\"tool\": \"x\""))
        assertEquals(listOf("Error: gagal.", "Perlu pindah", "lalu uji"), thoughtNotes("Error: gagal. Perlu pindah\nlalu uji"))
    }

    @Test fun chatLive() {
        // belum ada jawaban
        assertTrue(chatLiveMode("", "", "m", streaming = false) is LiveMode.Waiting)
        assertEquals(LiveMode.Thinking("m", "hmm", "Berpikir"), chatLiveMode("", "hmm", "m", true))
        // menulis file utuh
        val full = chatLiveMode("Ini perbaikannya:\n```python file=src/app.py\nprint(1)\nx = ", "", "m", true)
        assertEquals(LiveMode.Editor("src/app.py", "print(1)\nx = ", writing = true, status = "✍ Menulis…"), full)
        // blok edit → diff di file asli
        val ed = chatLiveMode("```edit file=a.py\n<<<<<<< SEARCH\nx = 1\n=======\nx = 2", "", "m", true) as LiveMode.Editor
        assertEquals("a.py", ed.path); assertEquals("x = 1", ed.search); assertEquals("x = 2", ed.replace)
        // kode tanpa file= tetap tampil di editor
        assertEquals("potongan-kode.rs", (chatLiveMode("```rust\nfn main", "", "m", true) as LiveMode.Editor).path)
        // penjelasan (teks biasa) setelah blok → kertas catatan, bukan layar berpikir
        val prose = chatLiveMode("```py file=a.py\nx\n```\nSekarang jalankan program dengan perintah berikut ini ya", "", "m", true)
        assertEquals(LiveMode.Answer("m", "Sekarang jalankan program dengan perintah berikut ini ya", writing = true), prose)
        // jawaban selesai → kertas catatan tetap tampil (tidak ditulis lagi)
        assertEquals(LiveMode.Answer("m", "Selesai.", writing = false), chatLiveMode("Selesai.", "", "m", false))
    }

    @Test fun benchLive() {
        assertEquals(LiveMode.Loading("q", "q"), benchLiveMode(BenchLive(phase = "loading", model = "q"), "RUNNING"))
        val r = benchLiveMode(BenchLive(phase = "prompt", case = "Perbaiki bug", prompt = "calc.py salah", model = "q"), "RUNNING")
        assertEquals(LiveMode.Reading("q", listOf(LiveSheet("Perbaiki bug", "calc.py salah")), reconstructed = true), r)
        val w = benchLiveMode(BenchLive(phase = "writing", model = "q",
            answer = "```json\n{\"tool\": \"write_file\", \"args\": {\"path\": \"calc.py\"}}\n```\n```python\ndef add"), "RUNNING")
        assertEquals("def add", (w as LiveMode.Editor).code)
        assertTrue(benchLiveMode(null, "PENDING") is LiveMode.Waiting)
    }

    @Test fun thoughtNotesKeepListItemsTogether() {
        val t = "1. Make the project a library with `[lib]`. Then move code\n2.\nUse `#[path]` to tell the test where"
        assertEquals(listOf("1. Make the project a library with `[lib]`.", "Then move code",
                            "2. Use `#[path]` to tell the test where"), thoughtNotes(t))
        assertEquals(listOf("versi 1.2 sudah ada"), thoughtNotes("versi 1.2 sudah ada"))
    }

    @Test fun neuronsGrowWhileThinking() {
        assertEquals(START_NEURONS, grownCount(0f))                 // mulai berpikir: sedikit
        val counts = listOf(0f, 5f, 20f, 60f, 120f, 240f, 600f).map { grownCount(it) }
        assertEquals(counts, counts.sorted())                       // tidak pernah berkurang selama berpikir
        assertTrue(grownCount(20f) in 30..80)                       // cepat di awal…
        assertTrue(grownCount(150f) in 120 until MAX_NEURONS)       // …masih bertambah setelah 2,5 menit
        assertEquals(MAX_NEURONS, grownCount(10_000f))              // akhirnya penuh
        for (i in START_NEURONS until MAX_NEURONS) assertTrue(grownCount(birthTime(i) + 0.01f) >= i + 1)
    }

    @Test fun neuralNetShapeDiffersEachThinkingSession() {
        val a = buildNeuralNet(1)
        val b = buildNeuralNet(2)
        for (n in listOf(a, b)) {
            assertEquals(MAX_NEURONS, n.neurons.size)
            assertTrue(n.neurons.all { it.x in -1f..1f && it.y in -1f..1f })
            // sinaps selalu dari neuron yang sudah tumbuh ke neuron yang lebih baru (tumbuh bercabang)
            assertTrue(n.synapses.all { (p, c) -> p < c })
            assertTrue((1 until MAX_NEURONS).all { c -> n.synapses.any { it.second == c } })
        }
        assertTrue(a.neurons != b.neurons)                                   // bentuk beda tiap sesi
        assertEquals(buildNeuralNet(1).neurons, a.neurons)                   // seed sama → bentuk sama
    }

    @Test fun impulsesFlowAlongSynapsesWithoutJumping() {
        val net = buildNeuralNet(5)
        val sim = NeuroSim(net, 5)
        val edges = net.synapses.flatMap { (a, b) -> listOf(a to b, b to a) }.toSet()
        val last = HashMap<Any, Pair<Int, Int>>()
        var t = 0f
        var arrivals = 0
        repeat(3000) {               // ±50 detik pada 60 fps
            val dt = 1f / 60
            t += dt
            val glowBefore = sim.glow.copyOf()
            sim.step(dt, grownCount(t), t)
            sim.sparks.forEach { sp ->
                assertTrue("impuls harus di sinaps", (sp.from to sp.to) in edges)
                val prev = last[sp]
                if (prev != null && prev != (sp.from to sp.to)) {
                    arrivals++
                    assertEquals("lanjut dari neuron tempat ia tiba (tidak melompat)", prev.second, sp.from)
                }
                last[sp] = sp.from to sp.to
            }
            // neuron meredup perlahan, tidak padam mendadak
            for (i in glowBefore.indices) if (sim.glow[i] < glowBefore[i]) assertTrue(sim.glow[i] > glowBefore[i] * 0.9f)
        }
        assertTrue(sim.sparks.isNotEmpty())
        assertTrue(arrivals > 50)
        assertTrue(sim.sparks.any { it.big } && sim.sparks.any { !it.big })   // ada gelembung & percikan
    }

    @Test fun noteLinesTidyMarkdown() {
        val md = "### Penjelasan Cara Kerja Kode\n\n1.  **Banner & UI (`print_banner`)**:\n    *   Fungsi ini menambahkan header."
        assertEquals(listOf(
            NoteLine("Penjelasan Cara Kerja Kode", "h"), NoteLine("", "gap"),
            NoteLine("1. Banner & UI (print_banner):", "li", 0),
            NoteLine("• Fungsi ini menambahkan header.", "li", 2),
        ), noteLines(md))
    }
}
