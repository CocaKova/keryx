package chat.keryx.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Hermes 1.0's failed-turn descriptor in full (`agent/error_surface.py`, read the way the Desktop's
 * `lib/error-surface.ts` reads it), and the one fix a phone can offer for it.
 *
 * The card used to show `layer · code` in monospace. The Desktop names the failure and offers one
 * main action and at most one second option per code; [fixFor] is that table cut down to what a
 * phone can do (compress, continue, retry, a new chat, sign in, wait for a reset, pick a model).
 * Desktop-only actions (open the Hermes folder, billing pages, the setup guide) become NONE.
 *
 * Advisory contract, as upstream says: an older gateway sends no surface, or only
 * `{layer, code, retryable}`. Every field past those three is optional and every consumer must
 * work without it.
 *
 * Pure Kotlin (KMP rule): no android.* here.
 */
enum class ErrorKind {
    /** The chat is longer than the model's window (`context_overflow`, `payload_too_large`). */
    CONTEXT_FULL,
    /** The reply hit the output limit and stopped mid-way (`truncated`). */
    TRUNCATED,
    /** Rate limited by the provider or upstream of it. */
    RATE_LIMITED,
    /** The provider is overloaded or erroring (`overloaded`, `server_error`). */
    PROVIDER_DOWN,
    /** Hermes could not reach the provider, or the stream dropped. */
    NETWORK,
    /** TLS chain failure on the endpoint. */
    TLS,
    /** The key or sign-in was rejected. */
    AUTH,
    /** Out of credit, or a plan limit (`billing`, `free_plan_limit`). */
    BILLING,
    /** A plan's usage window ran out (`usage_window`); [TurnFailure.resetsAt] says when it lifts. */
    USAGE_WINDOW,
    /** The Nous free tier refused or could not serve the turn (`free_tier_*`). */
    FREE_TIER,
    /** The model name is wrong or this account cannot use it. */
    MODEL_UNAVAILABLE,
    /** A policy refused the request: provider data policy, safety filter, a firewall in front. */
    POLICY_BLOCKED,
    /** The provider sent something unusable (bad format, empty, invalid, a loop). */
    BAD_RESPONSE,
    /** The owning gateway is mid-turn and could not queue this send; transient. */
    SESSION_BUSY,
    /** The owner did not confirm a forwarded send in time: it MAY already be queued. Never retry. */
    SESSION_UNCONFIRMED,
    /** Another gateway owns this chat. */
    SESSION_NOT_OWNED,
    /** A scheduled job's chat: it only runs that job, a typed message never runs there. */
    CRON_READ_ONLY,
    /** Stored history the gateway shows but cannot continue (old cron run, subagent, import). */
    READ_ONLY,
    /** The chat's working folder was moved or deleted. */
    WORKSPACE_MISSING,
    /** The API key this chat started with changed or is gone; a new chat runs on the current key. */
    CREDENTIALS_CHANGED,
    /** The managed local model server is down or still starting. */
    LOCAL_RUNTIME_DOWN,
    /** The agent itself could not start. */
    AGENT_INIT,
    /** The gateway's disk is full. */
    DISK_FULL,
    /** The turn ended with no reply reaching this client (client-side code). */
    NO_REPLY,
    /** A code this build has no words for: the layer and [TurnFailure.retryable] decide. */
    UNKNOWN,
}

/** What the recovery card's button does. One main fix, at most one second option ([ErrorFix]). */
enum class FixAction {
    /** Compress the chat (`/compress`), then send again. */
    COMPRESS,
    /** Ask the agent to carry on from where it stopped. */
    CONTINUE,
    /** Send the same message again. */
    RETRY,
    /** Start a fresh chat. */
    NEW_CHAT,
    /** Sign in again / replace the key (see [TurnFailure.authKind], [TurnFailure.apiKeyEnv]). */
    SIGN_IN,
    /** Retry once the limit lifts at [TurnFailure.resetsAt]. */
    WAIT_UNTIL,
    /** Pick another model (Keryx's model picker). */
    CHOOSE_MODEL,
    /** Nothing this phone can do; the card just explains. */
    NONE,
}

data class ErrorFix(val primary: FixAction, val secondary: FixAction? = null)

/** `usage_window`: the plan's models that still work past the limit, best first. */
data class UsageLimit(
    val suggestions: List<UsageSuggestion>,
    /** `use_credits` · `add_credits` · `add_credits_and_keep_going`, or null. */
    val credits: String?,
)

data class UsageSuggestion(val model: String, val label: String, val note: String, val provider: String)

object ErrorSurfaces {

    /** The layers the gateway sends (`ERROR_SURFACE_LAYERS`); anything else is not a surface. */
    val LAYERS = setOf("provider", "endpoint", "streaming", "auth", "billing", "gateway", "runtime", "disk")

    /** The layers where another provider or model can help (Desktop's `SWITCH_PROVIDER_LAYERS`). */
    private val MODEL_LAYERS = setOf("provider", "endpoint", "streaming", "auth", "billing")

    /**
     * The failure out of an `error_surface` object plus the failure's own words. [surface] null (an
     * older gateway, or no surface on this frame) gives the layer-less failure the card already
     * draws generically. An unknown layer is treated as no surface, as the Desktop does.
     */
    fun parse(surface: JsonObject?, words: String): TurnFailure {
        val text = words.removePrefix("Error: ").trim()
        val layer = surface?.str("layer")?.takeIf { it in LAYERS }
            ?: return TurnFailure.fromWire(null, null, null, text)
        val resets = (surface["resets_at"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            ?.takeIf { it > 0 && it.isFinite() }?.toLong()
        return TurnFailure(
            layer = layer,
            code = surface.str("code")?.takeIf { it.isNotBlank() } ?: "unknown",
            retryable = (surface["retryable"] as? JsonPrimitive)?.booleanOrNull != false,
            message = text,
            provider = surface.str("provider")?.takeIf { it.isNotBlank() },
            model = surface.str("model")?.takeIf { it.isNotBlank() },
            providerLabel = surface.str("provider_label")?.takeIf { it.isNotBlank() },
            resetsAt = resets,
            authKind = surface.str("auth_kind")?.takeIf { it == "oauth" || it == "api_key" },
            apiKeyEnv = surface.str("api_key_env")?.takeIf { it.isNotBlank() },
            surfaceMessage = surface.str("message")?.trim()?.takeIf { it.isNotEmpty() },
            usageLimit = usageLimit(surface["usage_limit"] as? JsonObject),
        )
    }

    private fun usageLimit(o: JsonObject?): UsageLimit? {
        o ?: return null
        val suggestions = (o["suggestions"] as? JsonArray).orEmpty().mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val model = s.str("model")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            UsageSuggestion(
                model = model,
                label = s.str("label")?.takeIf { it.isNotBlank() } ?: model,
                note = s.str("note").orEmpty(),
                provider = s.str("provider")?.takeIf { it.isNotBlank() } ?: "nous",
            )
        }
        val credits = ((o["credits"] as? JsonObject)?.str("action"))
            ?.takeIf { it == "use_credits" || it == "add_credits" || it == "add_credits_and_keep_going" }
        return if (suggestions.isEmpty() && credits == null) null else UsageLimit(suggestions, credits)
    }

    /** Every code Desktop's `en_error_codes.ts` has copy for, plus the loop's own site codes. */
    fun kindOf(code: String, layer: String = ""): ErrorKind = when (code) {
        "context_overflow", "payload_too_large", "long_context_tier" -> ErrorKind.CONTEXT_FULL
        "truncated" -> ErrorKind.TRUNCATED
        "rate_limit", "upstream_rate_limit" -> ErrorKind.RATE_LIMITED
        "overloaded", "server_error" -> ErrorKind.PROVIDER_DOWN
        "timeout", "stream_drop", "gateway_connection" -> ErrorKind.NETWORK
        "ssl_cert_verification" -> ErrorKind.TLS
        "auth", "auth_permanent" -> ErrorKind.AUTH
        "billing", "free_plan_limit" -> ErrorKind.BILLING
        "usage_window" -> ErrorKind.USAGE_WINDOW
        "model_not_found", "model_entitlement" -> ErrorKind.MODEL_UNAVAILABLE
        "provider_policy_blocked", "data_policy_denied", "content_policy_blocked", "upstream_blocked",
        "region_blocked", "guardrail_blocked" -> ErrorKind.POLICY_BLOCKED
        "format_error", "invalid_response", "empty_response", "loop_error", "incomplete_response" ->
            ErrorKind.BAD_RESPONSE
        "SESSION_OWNER_BUSY", "session_busy" -> ErrorKind.SESSION_BUSY
        "SESSION_OWNER_UNCONFIRMED" -> ErrorKind.SESSION_UNCONFIRMED
        "SESSION_NOT_OWNED" -> ErrorKind.SESSION_NOT_OWNED
        "cron_session_read_only" -> ErrorKind.CRON_READ_ONLY
        "session_read_only" -> ErrorKind.READ_ONLY
        "workspace_unavailable" -> ErrorKind.WORKSPACE_MISSING
        "launch_credentials_unavailable" -> ErrorKind.CREDENTIALS_CHANGED
        "local_runtime_unavailable" -> ErrorKind.LOCAL_RUNTIME_DOWN
        "agent_init_failed" -> ErrorKind.AGENT_INIT
        "disk_full" -> ErrorKind.DISK_FULL
        "no_reply" -> ErrorKind.NO_REPLY
        else -> when {
            code.startsWith("free_tier_") -> ErrorKind.FREE_TIER
            layer == "auth" -> ErrorKind.AUTH
            layer == "billing" -> ErrorKind.BILLING
            layer == "disk" -> ErrorKind.DISK_FULL
            else -> ErrorKind.UNKNOWN
        }
    }

    /**
     * The fix for [f], Desktop's `errorCardActions` cut down to the phone. [nowEpochSec] decides
     * whether a named reset is still ahead (wait for it) or already past (just retry).
     *
     * ⚠️ [ErrorKind.SESSION_UNCONFIRMED] is NONE whatever `retryable` says: the send may already be
     * queued on the owner, and a retry could run it twice.
     */
    fun fixFor(f: TurnFailure, nowEpochSec: Long): ErrorFix {
        // No surface at all (an older gateway): the card always offered Retry, keep that.
        if (f.layer.isEmpty()) return ErrorFix(FixAction.RETRY)
        val resetAhead = f.resetsAt != null && f.resetsAt > nowEpochSec
        val resetPast = f.resetsAt != null && f.resetsAt <= nowEpochSec
        return when (f.kind) {
            ErrorKind.SESSION_UNCONFIRMED -> ErrorFix(FixAction.NONE)
            ErrorKind.CONTEXT_FULL -> ErrorFix(FixAction.COMPRESS, FixAction.NEW_CHAT)
            ErrorKind.TRUNCATED -> ErrorFix(FixAction.CONTINUE)
            ErrorKind.SESSION_NOT_OWNED, ErrorKind.CRON_READ_ONLY, ErrorKind.READ_ONLY,
            ErrorKind.CREDENTIALS_CHANGED -> ErrorFix(FixAction.NEW_CHAT)
            ErrorKind.AUTH -> ErrorFix(FixAction.SIGN_IN, FixAction.RETRY)
            ErrorKind.SESSION_BUSY -> ErrorFix(FixAction.RETRY)
            ErrorKind.WORKSPACE_MISSING, ErrorKind.BAD_RESPONSE -> when (f.code) {
                "format_error" -> ErrorFix(FixAction.CHOOSE_MODEL, FixAction.NEW_CHAT)
                "invalid_response", "empty_response", "incomplete_response" ->
                    if (f.retryable) ErrorFix(FixAction.RETRY, FixAction.CHOOSE_MODEL) else ErrorFix(FixAction.CHOOSE_MODEL)
                else -> ErrorFix(FixAction.RETRY, FixAction.NEW_CHAT)
            }
            ErrorKind.AGENT_INIT -> ErrorFix(FixAction.RETRY, FixAction.CHOOSE_MODEL)
            ErrorKind.LOCAL_RUNTIME_DOWN ->
                if (f.retryable) ErrorFix(FixAction.RETRY, FixAction.CHOOSE_MODEL) else ErrorFix(FixAction.CHOOSE_MODEL)
            ErrorKind.MODEL_UNAVAILABLE -> ErrorFix(FixAction.CHOOSE_MODEL)
            ErrorKind.POLICY_BLOCKED -> when (f.code) {
                // The prompt itself was refused: editing it is the fix, which the card can't do.
                "content_policy_blocked" -> ErrorFix(FixAction.NONE)
                "data_policy_denied" -> ErrorFix(FixAction.CHOOSE_MODEL, FixAction.NEW_CHAT)
                else -> ErrorFix(FixAction.CHOOSE_MODEL)
            }
            ErrorKind.BILLING -> ErrorFix(FixAction.CHOOSE_MODEL)
            ErrorKind.USAGE_WINDOW -> when {
                f.usageLimit?.suggestions?.isNotEmpty() == true -> ErrorFix(FixAction.CHOOSE_MODEL,
                    if (resetAhead) FixAction.WAIT_UNTIL else if (resetPast) FixAction.RETRY else null)
                resetAhead -> ErrorFix(FixAction.WAIT_UNTIL, FixAction.CHOOSE_MODEL)
                resetPast -> ErrorFix(FixAction.RETRY, FixAction.CHOOSE_MODEL)
                else -> ErrorFix(FixAction.CHOOSE_MODEL)
            }
            ErrorKind.FREE_TIER ->
                if (f.code == "free_tier_outage") ErrorFix(FixAction.RETRY)
                else if (f.retryable) ErrorFix(FixAction.SIGN_IN, FixAction.RETRY)
                else ErrorFix(FixAction.SIGN_IN)
            ErrorKind.RATE_LIMITED ->
                if (resetAhead) ErrorFix(FixAction.WAIT_UNTIL, FixAction.RETRY) else ErrorFix(FixAction.RETRY)
            ErrorKind.TLS -> ErrorFix(FixAction.NONE)
            ErrorKind.DISK_FULL -> ErrorFix(FixAction.RETRY)
            ErrorKind.NO_REPLY -> ErrorFix(FixAction.RETRY)
            ErrorKind.PROVIDER_DOWN, ErrorKind.NETWORK, ErrorKind.UNKNOWN -> when {
                f.retryable -> ErrorFix(FixAction.RETRY)
                f.layer in MODEL_LAYERS -> ErrorFix(FixAction.CHOOSE_MODEL)
                else -> ErrorFix(FixAction.NONE)
            }
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
