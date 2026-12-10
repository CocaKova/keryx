package chat.keryx.core.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Where a chat auto-compacts, worked out from stock config when the gateway does not say.
 *
 * Keryx's ring marks the compaction point from `compact_at`, a field only keryx-stream's side
 * routes ever sent. On Hermes 1.0 the socket is relayed to the gateway, which never sends it, so
 * the marker went dark. This rebuilds the same number the way Hermes does
 * (`agent/context_compressor.py` `_compute_threshold_tokens`, `_effective_threshold_percent`,
 * `_apply_threshold_tokens_cap`; `resolve_model_threshold`) from the profile's `compression`
 * config (`GET /api/config`) and the window the gauge already knows.
 *
 * Approximate on purpose where the phone cannot see: the output reservation (`max_tokens`) is
 * taken as none (Hermes' own conservative default), and the Codex auto-raise is not modelled.
 *
 * Pure Kotlin (KMP rule).
 */
data class CompressionConfig(
    val enabled: Boolean = true,
    /** `compression.threshold`: the fraction of the window that triggers. */
    val threshold: Double = DEFAULT_THRESHOLD,
    /** `compression.threshold_tokens`: an absolute cap; null = ratio only. */
    val thresholdTokensCap: Long? = null,
    /** `compression.model_thresholds`: model substring (optionally `provider:substr`) → fraction. */
    val modelThresholds: Map<String, Double> = emptyMap(),
) {
    companion object {
        const val DEFAULT_THRESHOLD = 0.50
    }
}

object CompactionTrigger {

    /** Hermes' constants (model_metadata.MINIMUM_CONTEXT_LENGTH and the compressor's). */
    const val MINIMUM_CONTEXT_LENGTH = 64_000L
    const val SMALL_CTX_WINDOW_LIMIT = 512_000L
    const val SMALL_CTX_THRESHOLD_PERCENT = 0.75
    const val MIN_CTX_TRIGGER_RATIO = 0.85

    /** The `compression` block out of a `GET /api/config` body; defaults where a key is absent. */
    fun config(root: JsonElement?): CompressionConfig {
        val c = (root as? JsonObject)?.get("compression") as? JsonObject ?: return CompressionConfig()
        val enabled = (c["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true
        val threshold = (c["threshold"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
            ?.takeIf { it > 0.0 && it.isFinite() } ?: CompressionConfig.DEFAULT_THRESHOLD
        val cap = (c["threshold_tokens"] as? JsonPrimitive)?.takeIf { !it.isString }
            ?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }?.takeIf { it > 0 }
        val perModel = (c["model_thresholds"] as? JsonObject)?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.doubleOrNull?.let { k to it }
        }?.toMap().orEmpty()
        return CompressionConfig(enabled, threshold, cap, perModel)
    }

    /** Hermes' `resolve_model_threshold`: the longest matching key wins, a provider-scoped key
     *  outranks a bare one of the same length; else [default]. */
    fun modelThreshold(model: String, thresholds: Map<String, Double>, default: Double, provider: String = ""): Double {
        if (thresholds.isEmpty() || model.isEmpty()) return default
        val p = provider.trim().lowercase()
        var best: Pair<Pair<Int, Int>, String>? = null
        for (key in thresholds.keys) {
            val idx = key.indexOf(':')
            val rank = if (idx < 0) {
                if (key in model) key.length to 0 else null
            } else {
                val scope = key.substring(0, idx).trim().lowercase()
                val sub = key.substring(idx + 1)
                if (scope == p && sub in model) sub.length to 1 else null
            } ?: continue
            val cur = best
            if (cur == null || compareValuesBy(rank, cur.first, { it.first }, { it.second }) > 0) best = rank to key
        }
        return best?.let { thresholds.getValue(it.second) } ?: default
    }

    /**
     * The token count the chat compacts at, for a [contextMax] window; 0 when compression is off
     * or the window is unknown (the ring then measures against the window, as before).
     */
    fun tokens(cfg: CompressionConfig, contextMax: Long, model: String = "", provider: String = ""): Long {
        if (!cfg.enabled || contextMax <= 0) return 0L
        var pct = modelThreshold(model, cfg.modelThresholds, cfg.threshold, provider)
        if (contextMax < SMALL_CTX_WINDOW_LIMIT) pct = maxOf(pct, SMALL_CTX_THRESHOLD_PERCENT)
        val window = contextMax // no output reservation known: the whole window
        val pctValue = (window * pct).toLong()
        var floored = maxOf(pctValue, MINIMUM_CONTEXT_LENGTH)
        val triggerCap = (window * MIN_CTX_TRIGGER_RATIO).toLong()
        if (floored > pctValue && floored > triggerCap) floored = maxOf(pctValue, triggerCap)
        if (floored >= window) floored = maxOf(1L, minOf(triggerCap, window - 1))
        cfg.thresholdTokensCap?.let { cap -> minOf(cap, contextMax).let { if (it < floored) floored = it } }
        return floored
    }
}
