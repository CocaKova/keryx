package chat.keryx.app.transport.direct

import chat.keryx.core.protocol.PlainHermes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** [PlainHermes] over this door: its REST client, its socket, and its fenced session edits. */
internal fun DirectTransport.plainHermes(): PlainHermes? {
    val rest = restClient ?: return null
    return PlainHermes(
        call = { method, path, body ->
            try {
                rest.plain(method, path, body)
            } catch (e: java.net.SocketTimeoutException) {
                // An older Hermes runs the job inside the request: once it was sent, silence past
                // the timeout means the job is running, not that it failed.
                val sent = method == "POST" && path.endsWith("/trigger") && "connect" !in e.message.orEmpty()
                if (sent) JsonObject(emptyMap()) else throw e
            }
        },
        rpc = { method, params -> plainRpc(method, params) },
        editSession = { id, title, pinned -> rest.patchSession(id, title = title, pinned = pinned, profile = profileForSession(id)).getOrThrow() },
        deleteSession = { id -> rest.deleteSession(id, profile = profileForSession(id)).getOrThrow() },
    )
}

private val lenient = Json { ignoreUnknownKeys = true }

private suspend fun GatewayRest.plain(method: String, path: String, body: JsonObject?): JsonElement {
    val (code, text) = exchange(method, path, body?.toString()).getOrThrow()
    val parsed = runCatching { lenient.parseToJsonElement(text) }.getOrNull()
    if (code !in 200..299) {
        val why = (parsed as? JsonObject)?.get("detail").let { (it as? JsonPrimitive)?.contentOrNull }
        throw PlainHermes.Refused(code, why ?: "HTTP $code")
    }
    // An old dashboard answers an unknown address with its web page: no such route.
    return parsed ?: throw PlainHermes.Refused(405, "HTTP $code for $path was not JSON")
}
