package chat.keryx.app.transport.direct

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Writing bot profiles over the gateway's `profiles.*` (split out of [DirectTransport] in 3.0).
 * Reading the roster stays in the transport: it registers each bot's stores as it reads.
 */
internal class ProfileOps(private val gw: GatewayCalls) {
    suspend fun configure(name: String, meta: JsonObject?, description: String?): Result<Unit> = runCatching {
        val res = gw.request("profiles.configure", buildJsonObject {
            put("name", JsonPrimitive(name))
            if (meta != null) put("ui_meta", buildJsonObject { put("hermes-bots", meta) })
            if (description != null) put("description", JsonPrimitive(description))
        })
        val applied = res["applied"] as? JsonObject
        if (meta != null && (applied?.get("ui_meta") as? JsonPrimitive)?.contentOrNull == "false") {
            error(
                chat.keryx.app.KeryxText.get(
                    if (applied["ui_meta_conflicts"] != null) chat.keryx.app.R.string.agent_profile_meta_conflict
                    else chat.keryx.app.R.string.agent_profile_meta_refused,
                ),
            )

        }
    }

    suspend fun create(name: String, description: String?, cloneFrom: String?): Result<Unit> = runCatching {
        gw.request("profiles.create", buildJsonObject {
            put("name", JsonPrimitive(name))
            description?.takeIf { it.isNotBlank() }?.let { put("description", JsonPrimitive(it)) }
            cloneFrom?.takeIf { it.isNotBlank() }?.let { put("clone_from", JsonPrimitive(it)) }
        }, timeoutMs = 90_000)
        Unit
    }

    suspend fun avatar(name: String): Result<ByteArray?> = runCatching {
        val res = gw.request("profiles.get_asset", buildJsonObject {
            put("name", JsonPrimitive(name))
            put("asset", JsonPrimitive("avatar"))
        })
        val data = (res["data"] as? JsonPrimitive)?.contentOrNull ?: return@runCatching null
        val b64 = data.substringAfter(",", "")
        if (b64.isBlank()) null
        else runCatching { android.util.Base64.decode(b64, android.util.Base64.DEFAULT) }.getOrNull()
    }

    suspend fun setAvatar(name: String, image: ByteArray?): Result<Unit> = runCatching {
        gw.request("profiles.set_asset", buildJsonObject {
            put("name", JsonPrimitive(name))
            put("asset", JsonPrimitive("avatar"))
            if (image == null) put("clear", JsonPrimitive(true))
            else put("data", JsonPrimitive(android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP)))
        }, timeoutMs = 30_000)
        Unit
    }

    suspend fun petGallery(): Result<List<chat.keryx.core.model.PetEntry>> = runCatching {
        chat.keryx.core.model.PetEntry.parse(gw.request("pet.gallery", buildJsonObject { }, timeoutMs = 30_000))
    }

    suspend fun petThumb(slug: String, url: String): Result<ByteArray?> = runCatching {
        val res = gw.request("pet.thumb", buildJsonObject {
            put("slug", JsonPrimitive(slug))
            if (url.isNotBlank()) put("url", JsonPrimitive(url))
        }, timeoutMs = 30_000)
        val data = (res["dataUri"] as? JsonPrimitive)?.contentOrNull ?: return@runCatching null
        val b64 = data.substringAfter(",", "")
        if (b64.isBlank()) null else android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
    }
}
