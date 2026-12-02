package id.codingserver.android.data.api

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

@Serializable data class DebugVar(val name: String, val value: String = "", val type: String = "", val ref: Int = 0)
@Serializable data class DebugScope(val name: String, val ref: Int = 0, val variables: List<DebugVar>? = null)
@Serializable data class DebugFrame(val id: Int, val name: String = "", val path: String? = null, val line: Int = 0,
                                    val column: Int = 0, val external: Boolean = false)

data class DebugState(
    /** connecting | compiling | starting | running | stopped | exited | ended */
    val status: String = "connecting",
    val language: String = "",
    val reason: String = "",
    val frames: List<DebugFrame> = emptyList(),
    val frameId: Int? = null,
    val scopes: List<DebugScope> = emptyList(),
    /** isi variabel bertingkat yang sudah dimuat: ref -> anak */
    val children: Map<Int, List<DebugVar>> = emptyMap(),
    val output: String = "",
    val evals: List<Pair<String, String>> = emptyList(),
    val error: String? = null,
    val exitCode: Int? = null,
    /** breakpoint yang dikonfirmasi debugger: path -> baris */
    val verified: Map<String, List<Int>> = emptyMap(),
    val version: Int = 0,
) {
    val active get() = status !in setOf("exited", "ended")
    val currentFrame get() = frames.firstOrNull { it.id == frameId }
}

private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

private const val MAX_OUTPUT = 60_000

/** Terapkan satu pesan server /ws/debug ke state (fungsi murni, diuji di unit test). */
fun reduceDebug(s: DebugState, text: String): DebugState {
    val o = runCatching { ApiJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return s
    val n = s.version + 1
    return when (o.str("type")) {
        "ready" -> s.copy(language = o.str("language").orEmpty(), version = n)
        "status" -> s.copy(status = o.str("state") ?: s.status, error = null, version = n)
        "output" -> s.copy(output = (s.output + o.str("text").orEmpty()).takeLast(MAX_OUTPUT), version = n)
        "stopped" -> s.copy(
            status = "stopped", reason = o.str("reason").orEmpty(),
            frames = o["frames"]?.let { ApiJson.decodeFromJsonElement(ListSerializer(DebugFrame.serializer()), it) }.orEmpty(),
            frameId = o.int("frameId"),
            scopes = o["scopes"]?.let { ApiJson.decodeFromJsonElement(ListSerializer(DebugScope.serializer()), it) }.orEmpty(),
            children = emptyMap(), error = null, version = n)
        "scopes" -> s.copy(frameId = o.int("frameId") ?: s.frameId,
            scopes = o["scopes"]?.let { ApiJson.decodeFromJsonElement(ListSerializer(DebugScope.serializer()), it) }.orEmpty(),
            children = emptyMap(), version = n)
        "variables" -> {
            val ref = o.int("ref") ?: return s
            val vars = o["variables"]?.let { ApiJson.decodeFromJsonElement(ListSerializer(DebugVar.serializer()), it) }.orEmpty()
            // scope yang belum dimuat (Globals, Register) ikut diisi
            s.copy(children = s.children + (ref to vars),
                   scopes = s.scopes.map { if (it.ref == ref && it.variables == null) it.copy(variables = vars) else it },
                   version = n)
        }
        "evaluate" -> s.copy(evals = (s.evals + ((o.str("expression") ?: "") to (o.str("result") ?: ("⚠ " + o.str("error"))))).takeLast(30),
                             version = n)
        "breakpoints" -> {
            val path = o.str("path") ?: return s
            val lines = (o["verified"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty()
            s.copy(verified = s.verified + (path to lines), version = n)
        }
        "exited" -> s.copy(status = "exited", exitCode = o.int("exitCode"), frames = emptyList(), scopes = emptyList(), version = n)
        "error" -> s.copy(error = o.str("message") ?: "error", version = n)
        "end" -> s.copy(status = if (s.status == "exited") "exited" else "ended", frames = emptyList(), version = n)
        else -> s
    }
}

/**
 * Satu sesi debug lewat WebSocket /ws/debug. Server yang mengatur alur Debug Adapter Protocol; aplikasi cukup
 * mengirim perintah (continue, next, stepIn, …) dan menampilkan state.
 */
class DebugSession(private val client: ApiClient, val projectId: String, val path: String) {
    private val _state = MutableStateFlow(DebugState())
    val state: StateFlow<DebugState> get() = _state
    private var socket: WebSocket? = null

    fun start(breakpoints: Map<String, List<Int>>, args: List<String> = emptyList(), env: Map<String, String> = emptyMap(),
              cwd: String? = null) {
        val url = client.wsUrl("ws/debug") + "&project_id=" + java.net.URLEncoder.encode(projectId, "UTF-8") +
            "&path=" + java.net.URLEncoder.encode(path, "UTF-8")
        val startMsg = buildJsonObject {
            put("cmd", "start")
            put("breakpoints", JsonObject(breakpoints.mapValues { (_, l) -> JsonArray(l.map { JsonPrimitive(it) }) }))
            put("args", JsonArray(args.map { JsonPrimitive(it) }))
            put("env", JsonObject(env.mapValues { JsonPrimitive(it.value) }))
            put("cwd", cwd?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        socket = client.http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                _state.update { reduceDebug(it, text) }
                if (text.contains("\"type\": \"ready\"") || text.contains("\"type\":\"ready\"")) webSocket.send(startMsg.toString())
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _state.update { it.copy(status = if (it.status == "exited") "exited" else "ended",
                                        error = it.error ?: (t.message ?: "Koneksi debug terputus"), version = it.version + 1) }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _state.update { if (it.active) it.copy(status = "ended", version = it.version + 1) else it }
            }
        })
    }

    private fun send(cmd: String, extra: Map<String, JsonElement> = emptyMap()) {
        socket?.send(JsonObject(mapOf("cmd" to JsonPrimitive(cmd)) + extra).toString())
    }

    fun resume() = send("continue")
    fun stepOver() = send("next")
    fun stepIn() = send("stepIn")
    fun stepOut() = send("stepOut")
    fun pause() = send("pause")
    fun stop() { send("stop"); socket?.close(1000, null) }
    fun selectFrame(id: Int) = send("frame", mapOf("frameId" to JsonPrimitive(id)))
    fun loadVariables(ref: Int) = send("variables", mapOf("ref" to JsonPrimitive(ref)))
    fun evaluate(expr: String) = send("evaluate", mapOf("expression" to JsonPrimitive(expr),
        "frameId" to (_state.value.frameId?.let { JsonPrimitive(it) } ?: JsonNull)))
    fun setBreakpoints(path: String, lines: List<Int>) =
        send("breakpoints", mapOf("path" to JsonPrimitive(path), "lines" to JsonArray(lines.map { JsonPrimitive(it) })))
}
