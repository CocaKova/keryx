package chat.keryx.app.transport.direct

import chat.keryx.core.protocol.ToolFrames
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * One question to the agent in a session of its own, thrown away after (3.2, used to have the
 * agent write an action button). Stock gateway calls only, the ones a chat already uses:
 *
 *  - `session.create {hidden: true, close_on_disconnect: true, profile, follow_profile_config}`
 *    — a fresh session on the chat's own agent, born hidden (`tui_gateway/methods_session.py`
 *    `_create_session` → `pending_hidden`, applied when the row is written in
 *    `session_workdir.py`), so no list ever shows it, and reaped if the phone drops mid-ask;
 *  - `prompt.submit`, then its own `message.complete` off the socket;
 *  - `session.close`, then `DELETE /api/sessions/{id}` (fenced, [SessionFence]) — the
 *    canonical delete, which also scrubs the session's on-disk snapshots. The question carries
 *    tool output from the chat, so nothing of it is left behind.
 *
 * The live id is never mapped in [DirectTransport], so its frames never reach a chat's store
 * and nothing about it shows on screen. The agent is asked not to act; if it starts a tool
 * outside [readOnly] anyway, or asks the phone anything (an approval, a question), the turn is
 * stopped and the ask fails — nothing a question needs should run.
 */
internal object OneShotAsk {

    /** The agent began doing something instead of answering. */
    class Acted(val tool: String) : Exception("the agent started running $tool")

    /** No answer inside the time given. */
    class TimedOut : Exception("no answer in time")

    private fun generationOf(o: kotlinx.serialization.json.JsonObject?): Int? =
        (o?.get("execution_generation") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    suspend fun ask(
        rpc: GatewayRpc,
        rest: GatewayRest?,
        profile: String?,
        text: String,
        timeoutMs: Long,
        readOnly: Set<String>,
        title: String,
    ): String = coroutineScope {
        val created = rpc.request("session.create", buildJsonObject {
            // No `cols` and no `close_on_disconnect`: Hermes 1.0's create refuses both as unknown
            // keys (4001 invalid_params, and nothing is created). The `finally` below closes it.
            // A title of its own keeps the auto-titler from spending a model call on it.
            put("title", JsonPrimitive(title))
            put("hidden", JsonPrimitive(true))
            if (!profile.isNullOrBlank()) {
                put("profile", JsonPrimitive(profile))
                put("follow_profile_config", JsonPrimitive(true))
            }
        })
        val live = (created["session_id"] as? JsonPrimitive)?.contentOrNull ?: error("create returned no sid")
        val stored = (created["stored_session_id"] as? JsonPrimitive)?.contentOrNull ?: live
        val answer = CompletableDeferred<String>()
        var settled = false
        // Hermes 1.0 stops a turn only when the turn's own generation is named.
        var generation = generationOf(created)
        // Subscribed before the prompt goes, so not one frame of the turn is missed.
        val frames = launch(start = CoroutineStart.UNDISPATCHED) {
            rpc.events.collect { ev ->
                if (ev.sessionId != live) return@collect
                val p = ev.payload
                generationOf(p)?.let { generation = maxOf(generation ?: it, it) }
                fun str(k: String) = (p?.get(k) as? JsonPrimitive)?.contentOrNull
                when (ev.type) {
                    "tool.start" -> {
                        val name = ToolFrames.started(p, "x").name
                        if (name !in readOnly) answer.completeExceptionally(Acted(name))
                    }
                    "message.complete" -> when (str("status")) {
                        "error" -> answer.completeExceptionally(
                            IllegalStateException(str("error") ?: str("text")?.take(200) ?: "the agent's turn failed"),
                        )
                        "interrupted" -> answer.completeExceptionally(IllegalStateException("the agent's turn was stopped"))
                        else -> answer.complete(str("text").orEmpty())
                    }
                    "error" -> answer.completeExceptionally(IllegalStateException(str("message") ?: "the agent's turn failed"))
                }
            }
        }
        val asks = launch(start = CoroutineStart.UNDISPATCHED) {
            rpc.serverRequests.collect { req ->
                if ((req.params["session_id"] as? JsonPrimitive)?.contentOrNull != live) return@collect
                // Settle it on the spot (any code but NOT_SHOWN does): nothing here answers it.
                rpc.declineRequest(req.id, "a one-shot question answers nothing", GatewayRpc.INVALID_PARAMS)
                answer.completeExceptionally(Acted(req.method))
            }
        }
        try {
            rpc.request("prompt.submit", buildJsonObject {
                put("session_id", JsonPrimitive(live))
                put("text", JsonPrimitive(text))
            })
            (withTimeoutOrNull(timeoutMs) { answer.await() } ?: throw TimedOut()).also { settled = true }
        } finally {
            frames.cancel()
            asks.cancel()
            withContext(NonCancellable) {
                if (!settled) runCatching {
                    rpc.request("session.interrupt", buildJsonObject {
                        put("session_id", JsonPrimitive(live))
                        generation?.let { put("execution_generation", JsonPrimitive(it)) }
                    }, timeoutMs = 10_000)
                }
                runCatching { rpc.request("session.close", buildJsonObject { put("session_id", JsonPrimitive(live)) }, timeoutMs = 10_000) }
                // Best effort: if this fails the session is still hidden, never listed.
                runCatching { rest?.deleteSession(stored, profile) }
            }
        }
    }
}
