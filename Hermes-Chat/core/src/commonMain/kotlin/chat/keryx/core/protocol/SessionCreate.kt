package chat.keryx.core.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a `session.create` from the phone carries, and what to drop when a gateway refuses it.
 *
 * Hermes 1.0 takes the new chat's platform from `source`, and the platform picks the prompt the
 * agent gets for the chat's whole life. Left out, `source` is `"cli"`: the agent is told markdown
 * doesn't render and `MEDIA:` files aren't delivered, and keryx-stream's Keryx sections (rich
 * blocks, Texts, the tour) are scoped to `"tui"`, the door Keryx came through before 1.0. A phone
 * chat renders both, so it says [SOURCE].
 *
 * Older gateways refuse keys they don't know (4000/4001/-32602), and a refused create makes
 * nothing, so trying again without the key never doubles a chat.
 */
object SessionCreate {
    const val SOURCE = "tui"

    /** One create to try: its params, and whether it carried `source` / `client`. */
    data class Attempt(val params: JsonObject, val source: Boolean, val client: Boolean)

    /**
     * The creates to try in order, best first, each dropping more of what an older gateway may
     * refuse: `source` first (newest), then `client`. [client] is the app's identity, null when the
     * handshake gave none. [sendSource] / [sendClient] are false once this connection learned the
     * gateway refuses that key. An explicit `source` already in [params] is kept as it is.
     */
    fun attempts(params: JsonObject, client: JsonElement?, sendSource: Boolean, sendClient: Boolean): List<Attempt> {
        val trySource = sendSource && "source" !in params
        val tryClient = sendClient && client != null
        val shapes = buildList {
            add(trySource to tryClient)
            if (trySource && tryClient) add(false to true)
            if (trySource && tryClient) add(true to false)
            if (trySource || tryClient) add(false to false)
        }.distinct()
        return shapes.map { (s, c) ->
            var p = params
            if (s) p = JsonObject(p + ("source" to JsonPrimitive(SOURCE)))
            if (c && client != null) p = JsonObject(p + ("client" to client))
            Attempt(p, s, c)
        }
    }
}
