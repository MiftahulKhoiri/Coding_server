package id.codingserver.android

import id.codingserver.android.data.api.AgentActivity
import id.codingserver.android.data.api.AgentTask
import id.codingserver.android.data.api.ApiJson
import id.codingserver.android.ui.agent.LiveMode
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

    @Test fun thinkingAndLoading() {
        assertTrue((liveMode(AgentActivity(kind = "model", phase = "loading"), "", "") as LiveMode.Thinking).loading)
        val t = liveMode(AgentActivity(kind = "model", phase = "thinking", reasoning = "hmm", role = "planner", model = "q"), "", "")
        assertEquals("hmm", (t as LiveMode.Thinking).text)
        assertTrue(t.who.contains("Perencana") && t.who.contains("q"))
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
        val pending = liveMode(AgentActivity(kind = "tool", tool = "edit_file", path = "a.py", code = "<<<<<<< SEARCH",
                                             done = true, ok = true, output = "MENUNGGU persetujuan", file = "lama"), "", "")
        assertEquals("<<<<<<< SEARCH", (pending as LiveMode.Editor).code)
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
}
