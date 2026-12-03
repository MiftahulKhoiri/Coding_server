package id.codingserver.android

import id.codingserver.android.data.api.AIProposalItem
import id.codingserver.android.data.api.AgentEvents
import id.codingserver.android.data.api.AgentTask
import id.codingserver.android.data.api.ApiJson
import id.codingserver.android.data.api.Job
import id.codingserver.android.data.api.normalizeBaseUrl
import id.codingserver.android.data.api.validateBaseUrl
import id.codingserver.android.data.update.AppUpdater
import id.codingserver.android.ui.ai.splitMarkdown
import id.codingserver.android.ui.editor.DiagnosticParser
import id.codingserver.android.ui.editor.quickOpenFilter
import id.codingserver.android.ui.editor.TextEdits
import id.codingserver.android.ui.editor.TextEditItem
import id.codingserver.android.ui.editor.joinArgs
import id.codingserver.android.ui.editor.parseEnv
import id.codingserver.android.ui.editor.splitArgs
import id.codingserver.android.data.api.RunProfiles
import id.codingserver.android.data.api.RunRequest
import id.codingserver.android.ui.testing.failedFilter
import id.codingserver.android.data.api.AgentStreamEvent
import id.codingserver.android.data.api.parseAgentStreamMessage
import id.codingserver.android.data.api.DebugState
import id.codingserver.android.data.api.reduceDebug
import id.codingserver.android.data.api.PreviewToken
import id.codingserver.android.data.api.AIDecisionIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnitTests {
    @Test fun applyLspRenameEdits() {
        val src = "int tambah(int a, int b);\nint x = tambah(1, 2) + tambah(3, 4);\n"
        val edits = listOf(TextEditItem(1, 8, 1, 14, "jumlah"), TextEditItem(0, 4, 0, 10, "jumlah"), TextEditItem(1, 23, 1, 29, "jumlah"))
        assertEquals("int jumlah(int a, int b);\nint x = jumlah(1, 2) + jumlah(3, 4);\n", TextEdits.apply(src, edits))
        // posisi di luar akhir baris/berkas dijepit, tidak crash
        assertEquals("ab!", TextEdits.apply("ab", listOf(TextEditItem(0, 99, 5, 0, "!"))))
    }

    @Test fun quickOpenRanksFileNameFirst() {
        val files = listOf("docs/main_notes.md", "src/app/main.py", "src/domain/util.py", "main.cpp", "tests/test_main.py")
        val r = quickOpenFilter(files, "main")
        assertEquals(listOf("main.cpp", "src/app/main.py", "docs/main_notes.md", "tests/test_main.py", "src/domain/util.py"), r)  // terakhir: fuzzy "do-main"
        assertEquals(listOf("src/domain/util.py"), quickOpenFilter(files, "sdu"))  // fuzzy: s…d…u berurutan di path
        assertEquals(files, quickOpenFilter(files, " "))
    }

    @Test fun decodeAgentTaskAndEvents() {
        val json = """{"id":"abc","project_id":"p","title":"t","description":"d","status":"COMPLETED","stage":"COMPLETED",
            "progress":1.0,"current_op":"","model":"coder","error":"","max_steps":30,"steps_used":5,"created_at":1.0,
            "started_at":1.5,"updated_at":2.0,"finished_at":2.0,"duration":0.5,"auto_apply":false,"pending_proposals":0,
            "plan":[{"id":"1","description":"perbaiki","files":["a.py"],"depends_on":[],"risk":"MEDIUM","verification":"run_tests","status":"done"}],
            "report":{"verified":{"proposals":[],"files_changed":["a.py"],"files_pending":[],"runs":[{"kind":"test","target":"pytest",
            "status":"COMPLETED","exit_code":0,"process_id":"x"}],"tests_passed":1,"tests_failed":0,"steps_used":5,"plan":[]},
            "ai_generated":{"summary":"ok","limitations":null,"remaining":null},"note":"n"},"extra_field":1}"""
        val t = ApiJson.decodeFromString<AgentTask>(json)
        assertEquals("COMPLETED", t.status)
        assertEquals(listOf("a.py"), t.report!!.verified.files_changed)
        assertEquals(1, t.report!!.verified.tests_passed)
        assertEquals("done", t.plan.single().status)
        val ev = ApiJson.decodeFromString<AgentEvents>(
            """{"events":[{"id":3,"ts":1.0,"kind":"tool_call","data":{"tool":"read_file","args":{"path":"a.py"}}}]}""")
        assertEquals("tool_call", ev.events.single().kind)
        val p = ApiJson.decodeFromString<AIProposalItem>(
            """{"id":1,"path":"run.sh","risk":"HIGH","risk_reasons":["skrip shell"],"task_id":"abc","new_file":true}""")
        assertEquals("HIGH", p.risk)
        assertEquals("abc", p.task_id)
    }

    @Test fun normalizeUrl() {
        assertEquals("http://192.168.1.5:8800/", normalizeBaseUrl("192.168.1.5"))
        assertEquals("http://192.168.1.5:9000/", normalizeBaseUrl("http://192.168.1.5:9000/"))
        assertEquals("https://pi.example.com/", normalizeBaseUrl("https://pi.example.com"))
    }

    @Test fun validateUrl() {
        assertEquals(null, validateBaseUrl("192.168.1.5"))
        assertEquals(null, validateBaseUrl("192.168.1.5:8800"))
        assertEquals(null, validateBaseUrl("https://pi.example.com"))
        assertEquals(null, validateBaseUrl("pi5.tailnet.ts.net:8800"))
        // Alamat yang dulu membuat aplikasi crash (Retrofit IllegalArgumentException)
        org.junit.Assert.assertNotNull(validateBaseUrl("192.168.1.5:99999"))
        org.junit.Assert.assertNotNull(validateBaseUrl("192.168.1.5:88a0"))
        org.junit.Assert.assertNotNull(validateBaseUrl("192.168 .1.5"))
        org.junit.Assert.assertNotNull(validateBaseUrl(""))
    }

    @Test fun parseBuildNumber() {
        assertEquals(12, AppUpdater.parseBuildNumber("Coding Server Android (build #12)"))
        assertEquals(null, AppUpdater.parseBuildNumber("tanpa nomor"))
    }

    @Test fun parseGccErrors() {
        val out = "main.c:3:5: error: expected ';' before 'return'\nmain.c:7:1: warning: unused variable 'x'\n"
        val d = DiagnosticParser.parse(out, "src/main.c")
        assertEquals(2, d.size)
        assertEquals(3, d[0].line); assertEquals(5, d[0].column); assertEquals("error", d[0].severity)
        assertEquals("warning", d[1].severity)
    }

    @Test fun parsePythonTraceback() {
        val out = "Traceback (most recent call last):\n  File \"/w/p/main.py\", line 4, in <module>\n    x = 1/0\nZeroDivisionError: division by zero\n"
        val d = DiagnosticParser.parse(out, "main.py")
        assertEquals(4, d.single().line)
        assertTrue(d.single().message.contains("ZeroDivisionError"))
    }

    @Test fun parseJavacAndGo() {
        assertEquals(2, DiagnosticParser.parse("Main.java:2: error: ';' expected", "Main.java").single().line)
        assertEquals(9, DiagnosticParser.parse("./main.go:9:2: undefined: foo", "main.go").single().line)
        // bahasa baru 1.9.0
        val ts = DiagnosticParser.parse("src/main.ts(4,7): error TS2322: Type 'string' is not assignable.", "src/main.ts").single()
        assertEquals(4, ts.line); assertEquals(7, ts.column)
        val rs = DiagnosticParser.parse("error[E0425]: cannot find value `y`\n --> src/main.rs:3:13\n  |", "src/main.rs").single()
        assertEquals(3, rs.line); assertEquals("cannot find value `y`", rs.message)
        assertEquals(5, DiagnosticParser.parse("syntax error at /w/p/main.pl line 5, near \"}\"", "main.pl").single().line)
        assertEquals(2, DiagnosticParser.parse("lua: /w/p/main.lua:2: '=' expected near 'x'", "main.lua").single().line)
        assertEquals(6, DiagnosticParser.parse("/w/p/main.zig:6:5: error: expected ';'", "main.zig").single().line)
        assertEquals(1, DiagnosticParser.parse("/w/p/main.rb:1: syntax error, unexpected end-of-input", "main.rb").single().line)
        assertEquals(2, DiagnosticParser.parse("/w/p/main.dart:2:3: Error: Expected ';' after this.", "main.dart").single().line)
    }

    @Test fun decodeJobFromBackend() {
        val raw = """{"process_id":"abc","project_id":"p","user_id":1,"action":"run","language":"python","file":"main.py",
            "status":"COMPLETED","exit_code":0,"command":[["python3","-u","main.py"]],"error":"","created_at":1.5,
            "start_time":1.6,"end_time":2.0,"duration":0.4,"truncated":false,"preview_path":null,"stdout":"hi\n","stderr":"","extra":1}"""
        val j = ApiJson.decodeFromString(Job.serializer(), raw)
        assertTrue(j.finished)
        assertEquals("hi\n", j.stdout)
    }

    @Test fun markdownCodeBlocks() {
        val parts = splitMarkdown("Ini kode:\n```python\nprint(1)\n```\nSelesai")
        assertEquals(3, parts.size)
        assertTrue(parts[1].code)
        assertEquals("python", parts[1].lang)
        assertEquals("print(1)", parts[1].text)
        // blok kode yang belum ditutup (masih streaming) tetap jadi kode
        assertTrue(splitMarkdown("```js\nlet a").last().code)
    }

    @Test fun runProfileArgsEnvAndJson() {
        assertEquals(listOf("--port", "8000", "teks berspasi", "a\"b", ""), splitArgs("--port 8000 \"teks berspasi\" a\\\"b ''"))
        val args = listOf("a b", "c", "x\"y")
        assertEquals(args, splitArgs(joinArgs(args)))
        assertEquals(mapOf("A" to "1", "B" to "x=y"), parseEnv("A=1\n# komentar\n\nB=x=y\nrusak"))
        val rp = ApiJson.decodeFromString(RunProfiles.serializer(),
            """{"active":"dev","profiles":[{"name":"dev","file":"m.py","args":["-v"],"env":{"K":"V"},"timeout":5}]}""")
        assertEquals("m.py", rp.current()?.file)
        val body = ApiJson.encodeToString(RunRequest.serializer(), RunRequest(project_id = "p", path = "", profile = "dev"))
        assertTrue(body.contains("\"profile\":\"dev\"") && !body.contains("\"cwd\""))
    }

    @Test fun testingCenterRetryFilter() {
        assertEquals("test_a or test_b", failedFilter("pytest", listOf("t/x.py::test_a", "t/x.py::K::test_b[1]", "t/y.py::test_a")))
        assertEquals("^(TestA|TestB)$", failedFilter("go", listOf("TestA", "TestB/sub")))
        assertEquals("salah", failedFilter("cargo", listOf("tests::salah")))
        assertEquals(null, failedFilter("cargo", listOf("a", "b")))
        assertEquals(null, failedFilter("npm", listOf("x")))
        assertEquals(null, failedFilter("pytest", emptyList()))
    }

    @Test fun agentStreamMessages() {
        val t = parseAgentStreamMessage("""{"type":"task","task":{"id":"a1","status":"RUNNING","live":null}}""")
        assertTrue(t is AgentStreamEvent.TaskUpdate && t.task.status == "RUNNING")
        val e = parseAgentStreamMessage("""{"type":"events","events":[{"id":3,"ts":1.5,"kind":"tool","data":{"x":1}}]}""")
        assertTrue(e is AgentStreamEvent.Events && e.events.single().id == 3)
        val p = parseAgentStreamMessage("""{"type":"proposals","proposals":[{"id":7,"path":"a.py","status":"pending"}]}""")
        assertTrue(p is AgentStreamEvent.Proposals && p.proposals.single().path == "a.py")
        assertTrue(parseAgentStreamMessage("""{"type":"end","task":{"id":"a1","status":"COMPLETED"}}""") is AgentStreamEvent.End)
        assertTrue(parseAgentStreamMessage("""{"type":"error","message":"x"}""") is AgentStreamEvent.Failed)
        assertEquals(null, parseAgentStreamMessage("bukan json"))
    }

    @Test fun debugStateReducer() {
        var s = DebugState()
        s = reduceDebug(s, """{"type": "ready", "language": "python"}""")
        s = reduceDebug(s, """{"type":"status","state":"running"}""")
        s = reduceDebug(s, """{"type":"output","category":"stdout","text":"halo\n"}""")
        s = reduceDebug(s, """{"type":"stopped","reason":"breakpoint","threadId":1,"frameId":2,
            "frames":[{"id":2,"name":"<module>","path":"app/m.py","line":3,"column":1,"external":false}],
            "scopes":[{"name":"Locals","ref":3,"variables":[{"name":"x","value":"41","type":"int","ref":0}]},
                      {"name":"Globals","ref":4,"variables":null}]}""")
        assertEquals("stopped", s.status)
        assertEquals("app/m.py", s.currentFrame?.path)
        assertEquals("41", s.scopes[0].variables!!.single().value)
        s = reduceDebug(s, """{"type":"variables","ref":4,"variables":[{"name":"g","value":"1"}]}""")
        assertEquals("g", s.scopes[1].variables!!.single().name)
        s = reduceDebug(s, """{"type":"evaluate","expression":"x*2","result":"82"}""")
        assertEquals("x*2" to "82", s.evals.last())
        s = reduceDebug(s, """{"type":"breakpoints","path":"app/m.py","lines":[3],"verified":[3]}""")
        assertEquals(listOf(3), s.verified["app/m.py"])
        s = reduceDebug(s, """{"type":"exited","exitCode":0}""")
        assertTrue(!s.active && s.exitCode == 0 && s.frames.isEmpty() && s.output == "halo\n")
        s = reduceDebug(s, """{"type":"end"}""")
        assertEquals("exited", s.status)
    }

    @Test fun previewSeparateOriginAndHunkDecision() {
        val t = PreviewToken(url = "/preview/tok/p1/index.html", port = 8801)
        assertEquals("http://192.168.1.5:8801/preview/tok/p1/index.html", t.fullUrl("http://192.168.1.5:8800/"))
        assertEquals("https://pi.tail.ts.net:8801/preview/tok/p1/index.html", t.fullUrl("https://pi.tail.ts.net/"))
        assertEquals("http://[fd00::5]:8801/preview/tok/p1/index.html", t.fullUrl("http://[fd00::5]:8800/"))
        assertEquals("http://h:8800/preview/tok/p1/index.html", t.copy(port = null).fullUrl("http://h:8800/"))
        val body = ApiJson.encodeToString(AIDecisionIn.serializer(), AIDecisionIn("p", true, hunks = listOf(0, 2)))
        assertTrue(body.contains("\"hunks\":[0,2]"))
        assertTrue(!ApiJson.encodeToString(AIDecisionIn.serializer(), AIDecisionIn("p")).contains("hunks"))
    }
}
