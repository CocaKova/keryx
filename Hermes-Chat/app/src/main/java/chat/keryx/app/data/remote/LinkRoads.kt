package chat.keryx.app.data.remote

import chat.keryx.app.KeryxText
import chat.keryx.app.R
import chat.keryx.core.protocol.PlainHermes
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Two roads to the same gateway (3.2): the signed-in connection every Hermes serves, and Hermes
 * Link, which only some have. Which goes first is [PlainHermes.linkKnowsMore]'s call; the other
 * is taken when the first has no such route or, for a read, when it does not answer.
 *
 * A change is never sent twice: once a request may have reached a gateway, its failure is the
 * answer. Only "no such route" and "nobody listens there" move a change to the other road.
 */
internal object LinkRoads {
    /** A Link nobody answers at costs a connect timeout per request; it is left alone this long. */
    private const val REST_MS = 60_000L
    private val quietUntil = ConcurrentHashMap<String, Long>()
    /** Why a resting Link rests, and which Links have ever answered: one that has is down, not absent. */
    private val lastBreak = ConcurrentHashMap<String, IOException>()
    private val hasAnswered: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun forget() { quietUntil.clear(); lastBreak.clear(); hasAnswered.clear() }

    suspend fun travel(
        method: String,
        path: String,
        plain: (suspend () -> JsonObject?)?,
        link: (suspend () -> JsonObject)?,
        linkBase: String,
        nowMs: () -> Long = System::currentTimeMillis,
        noRoad: () -> String = { KeryxText.getOr(R.string.agent_link_off, "Hermes Link is off") },
    ): JsonObject {
        // Off the direct door there is one road, as there always was.
        if (plain == null) return link?.invoke() ?: throw HermesStreamClient.GatewayError(noRoad(), httpStatus = 404)
        val resting = (quietUntil[linkBase] ?: 0L) > nowMs()
        var failure: Throwable? = null
        var plainBroke: IOException? = null

        suspend fun byLink(): JsonObject? {
            if (link == null || resting) return null
            return try {
                link().also { quietUntil.remove(linkBase); lastBreak.remove(linkBase); hasAnswered.add(linkBase) }
            } catch (e: HermesStreamClient.GatewayError) {
                // 401: a Link this phone holds no key for did nothing with the request either.
                // A proxy whose Link is gone answers for it; a read may still take the other road.
                if (e.httpStatus !in NOT_HERE && !(method == "GET" && e.httpStatus in PROXY_ALONE)) throw e
                failure = failure ?: e
                null
            } catch (e: IOException) {
                lastBreak[linkBase] = e
                if (e is java.net.ConnectException || e is java.net.UnknownHostException || e is java.net.NoRouteToHostException ||
                    (e is java.net.SocketTimeoutException && e.message.orEmpty().contains("connect"))
                ) quietUntil[linkBase] = nowMs() + REST_MS
                else if (method != "GET") throw e
                failure = failure ?: e
                null
            }
        }

        suspend fun byPlain(): JsonObject? = try {
            plain()
        } catch (e: PlainHermes.Refused) {
            val absent = e.status == 405 || (e.status == 404 && e.message.orEmpty().let { "No such API endpoint" in it || it == "Not Found" || it == "HTTP 404" })
            if (!absent) throw HermesStreamClient.GatewayError(e.message ?: "HTTP ${e.status}", httpStatus = e.status)
            null
        } catch (e: IOException) {
            if (method != "GET") throw e
            plainBroke = e
            null
        }

        val answer = if (PlainHermes.linkKnowsMore(path)) byLink() ?: byPlain() else byPlain() ?: byLink()
        if (answer != null) return answer
        // A connection that broke is worth its own words; a road that isn't there is "needs Link".
        // A Link that never answered this phone is most likely not there; one that has, is down.
        plainBroke?.let { throw it }
        if (link != null && linkBase in hasAnswered) (failure as? IOException ?: lastBreak[linkBase]?.takeIf { resting })?.let { throw it }
        (failure as? HermesStreamClient.GatewayError)?.takeIf { it.httpStatus != 401 }?.let { throw it }
        throw HermesStreamClient.GatewayError(noRoad(), httpStatus = 404)
    }

    private val NOT_HERE = setOf(401, 404, 405)
    private val PROXY_ALONE = setOf(502, 503, 504)
}
