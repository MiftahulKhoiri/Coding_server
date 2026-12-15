package id.codingserver.android

import id.codingserver.android.data.api.ApiJson
import id.codingserver.android.data.api.ContextMeta
import id.codingserver.android.data.api.ModelContext
import id.codingserver.android.ui.agent.LiveMode
import id.codingserver.android.ui.agent.contextUsageText
import id.codingserver.android.ui.agent.promptProgressText
import id.codingserver.android.ui.agent.LiveSheet
import id.codingserver.android.ui.agent.chatLiveMode
import id.codingserver.android.ui.agent.contextBlocks
import id.codingserver.android.ui.agent.contextMetaLine
import id.codingserver.android.ui.agent.contextSheets
import id.codingserver.android.ui.agent.readingWithContext
import id.codingserver.android.ui.agent.sheetCaption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layar "Membaca konteks": konteks ASLI dari server (GET …/context), label, pemangkasan, dan cadangan rekonstruksi. */
class LiveContextTest {
    // Respons nyata endpoint /agent/tasks/{id}/context (dipersingkat) — kunci tak dikenal harus diabaikan.
    private val body = """
        {"meta": {"kind": "agent", "task_id": "abc", "model": "qwen3-4b", "role": "planner", "role_label": "Perencana",
                  "temperature": 0.2, "max_tokens": 2048, "extra": {"top_k": 20}, "step": 3, "target_path": null,
                  "rev": 7, "time": 1.5, "messages": 4, "approx_total_tokens": 1234, "total_chars": 4900, "dropped": 1,
                  "compacted": 1, "history_messages": 5, "truncated": false, "limit_chars": 2000000, "baru": 1},
         "messages": [
          {"index": 0, "role": "system", "label": "System + prompt peran", "content": "Kamu agen.\n\nPERANMU", "chars": 19,
           "approx_tokens": 5, "compacted": false, "dropped": false},
          {"index": 1, "role": "user", "label": "Tugas", "content": "Proyek: x\n\nTUGAS:\nperbaiki", "chars": 25,
           "approx_tokens": 7, "compacted": false, "dropped": false},
          {"index": null, "history_index": 2, "role": "assistant", "label": "Jawaban model", "content": "", "chars": 0,
           "original_chars": 900, "approx_tokens": 0, "compacted": true, "dropped": true},
          {"index": 2, "role": "user", "label": "Hasil tool · run_file", "content": "[hasil tool run_file]\nok\n…[dipangkas]",
           "chars": 40, "original_chars": 5000, "approx_tokens": 10, "compacted": true, "dropped": false},
          {"index": 3, "role": "assistant", "label": "Jawaban model", "content": "{}", "chars": 2, "approx_tokens": 1,
           "compacted": false, "dropped": false}
         ]}
    """.trimIndent()

    private fun ctx() = ApiJson.decodeFromString(ModelContext.serializer(), body)

    @Test fun parsesContextAndBuildsSheets() {
        val c = ctx()
        assertEquals(7, c.meta.rev)
        assertEquals(5, c.messages.size)
        val sheets = contextSheets(c)
        assertEquals(listOf("System + prompt peran", "Tugas", "Jawaban model", "Hasil tool · run_file", "Jawaban model"),
                     sheets.map { it.title })
        assertEquals("Proyek: x\n\nTUGAS:\nperbaiki", sheets[1].text)  // isi utuh, tidak dipotong
        assertTrue(sheets[2].dropped && sheets[2].text.isEmpty())
        assertTrue(sheets[3].compacted && !sheets[3].dropped)
        assertEquals(listOf("system", "user", "assistant", "user", "assistant"), sheets.map { it.role })
    }

    @Test fun progressCacheAndEarlierCompaction() {
        val l = ApiJson.decodeFromString(id.codingserver.android.data.api.BenchLive.serializer(),
            "{\"phase\": \"prompt\", \"prompt_progress\": {\"percent\": 25, \"total\": 18101, \"processed\": 4525, \"cache\": 1200}}")
        assertEquals("25% · 4.525 / 18.101 token · 1.200 dari cache", promptProgressText(l.prompt_progress))
        assertEquals(null, promptProgressText(null))
        assertEquals("konteks 8.000 token, cache 90%", contextUsageText(8000, 7200))
        assertEquals("konteks 8.000 token", contextUsageText(8000, null))
        assertEquals(null, contextUsageText(null, null))
        val c = ApiJson.decodeFromString(ModelContext.serializer(),
            "{\"meta\": {\"kind\": \"agent\", \"model\": \"m\", \"compacted_earlier\": 1, \"compaction\": {\"count\": 2, " +
            "\"dropped\": 6, \"tokens_freed\": 5400}}, \"messages\": [{\"role\": \"user\", \"content\": \"x\", " +
            "\"approx_tokens\": 3, \"compacted\": true, \"compacted_earlier\": true}]}")
        assertEquals("m · total ±0 token · riwayat sudah dipangkas 2× (±5.400 token)", contextMetaLine(c.meta))
        assertEquals("user · ±3 token · DIPANGKAS pada langkah sebelumnya", sheetCaption(contextSheets(c)[0]))
    }

    @Test fun metaLineAndCaptions() {
        val c = ctx()
        assertEquals("qwen3-4b · Perencana · langkah 3 · temp 0.2 · max_tokens 2048 · total ±1234 token · " +
                     "1 dipangkas, 1 tidak dikirim", contextMetaLine(c.meta))
        val sheets = contextSheets(c)
        assertEquals("user · ±7 token", sheetCaption(sheets[1]))
        assertEquals("assistant · TIDAK DIKIRIM — dibuang pemangkasan riwayat (900 karakter)", sheetCaption(sheets[2]))
        assertEquals("user · ±10 token · DIPANGKAS dari 5000 karakter", sheetCaption(sheets[3]))
        assertEquals("m · Uji: Perbaiki bug · temp 0.3 · max_tokens 512 · total ±10 token",
                     contextMetaLine(ContextMeta(kind = "bench", model = "m", case = "Perbaiki bug", temperature = 0.3,
                                                 max_tokens = 512, approx_total_tokens = 10)))
        assertEquals("m · AI Chat · total ±0 token", contextMetaLine(ContextMeta(kind = "chat", model = "m")))
    }

    @Test fun readingUsesRealContextOrFallsBack() {
        val old = LiveMode.Reading("q", listOf(LiveSheet("Tugas", "dari log")), reconstructed = true)
        // endpoint gagal / server lama → rekonstruksi dari log tetap dipakai dan ditandai
        assertSame(old, readingWithContext(old, null))
        assertSame(old, readingWithContext(old, ModelContext()))
        val r = readingWithContext(old, ctx())
        assertFalse(r.reconstructed)
        assertEquals(5, r.sheets.size)
        assertTrue(r.meta.startsWith("qwen3-4b · Perencana"))
        assertEquals("q", r.who)
    }

    @Test fun blocksKeepFullTextAndSplitLongContent() {
        val text = (1..95).joinToString("\n") { "baris $it" } + "\n\nparagraf baru\nlagi\n"
        val blocks = contextBlocks(text, maxLines = 40)
        assertEquals(text, blocks.joinToString("\n"))
        assertTrue(blocks.all { it.split('\n').size <= 40 })
        assertTrue(blocks.size >= 3)
        assertEquals(emptyList<String>(), contextBlocks(""))
    }

    @Test fun chatPromptPhaseIsReading() {
        val m = chatLiveMode("", "", "m", streaming = true, phase = "prompt")
        assertTrue(m is LiveMode.Reading && m.reconstructed)
        // token pertama datang → bukan lagi membaca
        assertTrue(chatLiveMode("", "hmm", "m", streaming = true, phase = "prompt") is LiveMode.Thinking)
        assertTrue(chatLiveMode("", "", "m", streaming = true) is LiveMode.Thinking)
    }
}
