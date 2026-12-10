package chat.keryx.core

import chat.keryx.core.model.ErrorFix
import chat.keryx.core.model.ErrorKind
import chat.keryx.core.model.ErrorSurfaces
import chat.keryx.core.model.FixAction
import chat.keryx.core.model.TurnFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hermes 1.0's `error_surface` read in full, and the one fix a phone can offer for each code. */
class ErrorSurfaceTest {

    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val now = 1_800_000_000L

    private fun failure(code: String, layer: String = "provider", retryable: Boolean = true, resetsAt: Long? = null) =
        TurnFailure(layer, code, retryable, "", resetsAt = resetsAt)

    @Test
    fun theFullSurfaceIsRead() {
        val f = ErrorSurfaces.parse(
            obj(
                """{"layer":"provider","code":"rate_limit","retryable":true,"provider":"openrouter",
                "model":"some/model","message":"  Limit hit.  ","resets_at":1800000600,
                "usage_limit":{"suggestions":[{"model":"m-free","label":"Free M","note":"free","provider":"nous"},{"label":"no model"}],
                "credits":{"action":"use_credits"}}}""",
            ),
            "Error: HTTP 429 from provider",
        )
        assertEquals("provider", f.layer)
        assertEquals("rate_limit", f.code)
        assertTrue(f.retryable)
        assertEquals("openrouter", f.provider)
        assertEquals("some/model", f.model)
        assertEquals("Limit hit.", f.surfaceMessage)
        assertEquals(1_800_000_600L, f.resetsAt)
        assertEquals("HTTP 429 from provider", f.message)
        assertEquals(listOf("m-free"), f.usageLimit?.suggestions?.map { it.model })
        assertEquals("use_credits", f.usageLimit?.credits)
        assertEquals(ErrorKind.RATE_LIMITED, f.kind)
    }

    @Test
    fun authFieldsAreRead_andAnUnknownAuthKindIsDropped() {
        val f = ErrorSurfaces.parse(
            obj("""{"layer":"auth","code":"auth_permanent","retryable":false,"auth_kind":"api_key","api_key_env":"OPENAI_API_KEY","provider_label":"OpenAI"}"""),
            "rejected",
        )
        assertEquals("api_key", f.authKind)
        assertEquals("OPENAI_API_KEY", f.apiKeyEnv)
        assertEquals("OpenAI", f.providerLabel)
        assertEquals(ErrorFix(FixAction.SIGN_IN, FixAction.RETRY), f.fix(now))
        val g = ErrorSurfaces.parse(obj("""{"layer":"auth","code":"auth","auth_kind":"magic"}"""), "x")
        assertNull(g.authKind)
    }

    @Test
    fun anOlderGatewayOrAnUnknownLayerReadsAsNoSurface() {
        val none = ErrorSurfaces.parse(null, "boom")
        assertEquals("", none.layer)
        assertTrue(none.retryable)
        assertEquals(ErrorFix(FixAction.RETRY), none.fix(now))
        val odd = ErrorSurfaces.parse(obj("""{"layer":"martian","code":"x"}"""), "boom")
        assertEquals("", odd.layer)
        // The minimal 2.10-era surface still parses; no optional field appears from nowhere.
        val old = ErrorSurfaces.parse(obj("""{"layer":"provider","code":"overloaded","retryable":true}"""), "busy")
        assertEquals("overloaded", old.code)
        assertNull(old.provider); assertNull(old.resetsAt); assertNull(old.usageLimit)
        // A string where a number belongs is not a reset time.
        assertNull(ErrorSurfaces.parse(obj("""{"layer":"provider","code":"rate_limit","resets_at":"soon"}"""), "").resetsAt)
    }

    @Test
    fun aMissingCodeIsUnknown_andRetryableDefaultsTrue() {
        val f = ErrorSurfaces.parse(obj("""{"layer":"gateway"}"""), "")
        assertEquals("unknown", f.code)
        assertTrue(f.retryable)
        assertEquals(ErrorKind.UNKNOWN, f.kind)
    }

    @Test
    fun sessionOwnerUnconfirmedNeverOffersRetry() {
        for (retryable in listOf(true, false)) {
            val fix = failure("SESSION_OWNER_UNCONFIRMED", layer = "gateway", retryable = retryable).fix(now)
            assertEquals(FixAction.NONE, fix.primary)
            assertNotEquals(FixAction.RETRY, fix.secondary)
        }
        assertEquals(ErrorKind.SESSION_UNCONFIRMED, failure("SESSION_OWNER_UNCONFIRMED", "gateway").kind)
    }

    @Test
    fun theNamedFixesFromTheSweep() {
        assertEquals(ErrorFix(FixAction.COMPRESS, FixAction.NEW_CHAT), failure("context_overflow").fix(now))
        assertEquals(ErrorFix(FixAction.COMPRESS, FixAction.NEW_CHAT), failure("payload_too_large").fix(now))
        assertEquals(ErrorFix(FixAction.CONTINUE), failure("truncated").fix(now))
        assertEquals(ErrorFix(FixAction.NEW_CHAT), failure("cron_session_read_only", "gateway", false).fix(now))
        assertEquals(ErrorFix(FixAction.NEW_CHAT), failure("session_read_only", "gateway", false).fix(now))
        assertEquals(ErrorFix(FixAction.NEW_CHAT), failure("SESSION_NOT_OWNED", "gateway", false).fix(now))
        // The auth layer does not swallow a code with its own fix: a new chat runs on the current key.
        assertEquals(ErrorFix(FixAction.NEW_CHAT), failure("launch_credentials_unavailable", "auth", false).fix(now))
        assertEquals(ErrorFix(FixAction.RETRY), failure("SESSION_OWNER_BUSY", "gateway").fix(now))
        assertEquals(ErrorFix(FixAction.RETRY, FixAction.CHOOSE_MODEL), failure("local_runtime_unavailable", "endpoint", true).fix(now))
        assertEquals(ErrorFix(FixAction.CHOOSE_MODEL), failure("local_runtime_unavailable", "endpoint", false).fix(now))
        assertEquals(ErrorFix(FixAction.CHOOSE_MODEL), failure("model_not_found", retryable = false).fix(now))
        assertEquals(ErrorFix(FixAction.RETRY), failure("free_tier_outage").fix(now))
        assertEquals(ErrorFix(FixAction.SIGN_IN), failure("free_tier_disabled", retryable = false).fix(now))
    }

    @Test
    fun aResetAheadWaits_aResetPastRetries() {
        assertEquals(ErrorFix(FixAction.WAIT_UNTIL, FixAction.RETRY), failure("rate_limit", resetsAt = now + 600).fix(now))
        assertEquals(ErrorFix(FixAction.RETRY), failure("rate_limit", resetsAt = now - 1).fix(now))
        assertEquals(ErrorFix(FixAction.RETRY), failure("upstream_rate_limit").fix(now))
        assertEquals(FixAction.WAIT_UNTIL, failure("usage_window", "billing", false, resetsAt = now + 60).fix(now).primary)
        assertEquals(FixAction.RETRY, failure("usage_window", "billing", false, resetsAt = now - 60).fix(now).primary)
    }

    @Test
    fun unknownCodesFallBackOnRetryableAndLayer() {
        assertEquals(ErrorFix(FixAction.RETRY), failure("something_new", "provider", true).fix(now))
        assertEquals(ErrorFix(FixAction.CHOOSE_MODEL), failure("something_new", "provider", false).fix(now))
        assertEquals(ErrorFix(FixAction.NONE), failure("something_new", "gateway", false).fix(now))
    }

    /** Every code Desktop's en_error_codes.ts has copy for maps to a named kind, not UNKNOWN. */
    @Test
    fun everyDesktopCodeHasAKind() {
        val desktop = listOf(
            "auth", "auth_permanent", "billing", "rate_limit", "upstream_rate_limit", "overloaded",
            "server_error", "timeout", "stream_drop", "no_reply", "upstream_blocked", "ssl_cert_verification",
            "context_overflow", "payload_too_large", "model_not_found", "provider_policy_blocked",
            "data_policy_denied", "content_policy_blocked", "format_error", "truncated", "invalid_response",
            "empty_response", "loop_error", "SESSION_OWNER_BUSY", "cron_session_read_only", "session_read_only",
            "workspace_unavailable", "launch_credentials_unavailable", "local_runtime_unavailable",
            "SESSION_OWNER_UNCONFIRMED", "agent_init_failed", "SESSION_NOT_OWNED", "disk_full",
            "free_tier_disabled", "free_tier_rate_limited", "free_tier_at_capacity", "free_tier_model_not_free",
            "free_tier_route", "free_tier_outage", "free_tier_refused", "usage_window", "free_plan_limit",
        )
        for (code in desktop) {
            assertNotEquals(ErrorKind.UNKNOWN, ErrorSurfaces.kindOf(code, "provider"), code)
            // And every one resolves to a fix without throwing, at both ends of a reset.
            failure(code).fix(now); failure(code, retryable = false, resetsAt = now + 5).fix(now)
        }
    }
}
