package id.codingserver.android.data.api

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface AgentStreamEvent {
    data class TaskUpdate(val task: AgentTask) : AgentStreamEvent
    data class Events(val events: List<AgentEvent>) : AgentStreamEvent
    data class Proposals(val proposals: List<AIProposalItem>) : AgentStreamEvent
    data class End(val task: AgentTask) : AgentStreamEvent
    /** Koneksi gagal/terputus: pemanggil kembali ke polling. */
    data class Failed(val message: String) : AgentStreamEvent
}

/** Uraikan satu pesan WebSocket /ws/agent/{id} (dipisah agar bisa diuji tanpa jaringan). */
fun parseAgentStreamMessage(text: String): AgentStreamEvent? {
    val obj: JsonObject = runCatching { ApiJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    return runCatching {
        when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "task" -> AgentStreamEvent.TaskUpdate(ApiJson.decodeFromJsonElement(AgentTask.serializer(), obj["task"]!!))
            "events" -> AgentStreamEvent.Events(ApiJson.decodeFromJsonElement(ListSerializer(AgentEvent.serializer()), obj["events"]!!))
            "proposals" -> AgentStreamEvent.Proposals(
                ApiJson.decodeFromJsonElement(ListSerializer(AIProposalItem.serializer()), obj["proposals"]!!))
            "end" -> AgentStreamEvent.End(ApiJson.decodeFromJsonElement(AgentTask.serializer(), obj["task"]!!))
            "error" -> AgentStreamEvent.Failed(obj["message"]?.jsonPrimitive?.contentOrNull ?: "error")
            else -> null
        }
    }.getOrNull()
}

/**
 * Pantau task agen lewat WebSocket: server mendorong status, log, dan proposal begitu berubah — pengganti
 * polling tiga request tiap 1,5–4 detik (hemat baterai & kuota). Flow selesai saat task selesai atau koneksi putus.
 */
fun agentStream(client: ApiClient, taskId: String, after: Int): Flow<AgentStreamEvent> = callbackFlow {
    val req = Request.Builder().url(client.wsUrl("ws/agent/$taskId") + "&after=$after").build()
    val ws = client.http.newWebSocket(req, object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val ev = parseAgentStreamMessage(text) ?: return
            trySend(ev)
            if (ev is AgentStreamEvent.End || ev is AgentStreamEvent.Failed) close()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            trySend(AgentStreamEvent.Failed(t.message ?: "Koneksi stream terputus"))
            close()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
    })
    awaitClose { ws.close(1000, null) }
}
