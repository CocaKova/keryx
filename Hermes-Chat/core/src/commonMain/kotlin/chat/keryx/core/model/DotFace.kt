package chat.keryx.core.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Dot mascots (3.1): a bot's face is a little cluster of dots, two of them its eyes. The face
 * is a tiny spec — a seed, a body, an eye style and an optional colour — so it travels in a
 * few bytes (`ui_meta.hermes-bots.keryx_face`, or this phone's settings for a bot without a
 * Bot Mode block) and Keryx draws it live, where it can blink and ripple. A still frame of it
 * is uploaded as the profile's avatar so every other client shows the same face.
 *
 * This file is the pure half: the spec, the name → face default, and the geometry in a unit
 * box. The app draws it; nothing here knows about pixels.
 */
data class DotFace(
    val seed: Int,
    val body: Body = Body.PEBBLE,
    val eyes: Eyes = Eyes.DOTS,
    /** "#RRGGBB", or null to wear the bot's own light. */
    val color: String? = null,
) {
    enum class Body(val wire: String) {
        PEBBLE("pebble"), TALL("tall"), WIDE("wide"), EARS("ears"),
        SPROUT("sprout"), GHOST("ghost"), CLOUD("cloud"), CROWN("crown");

        companion object { fun of(w: String?) = entries.firstOrNull { it.wire == w } }
    }

    enum class Eyes(val wire: String) {
        DOTS("dots"), RINGS("rings"), WIDE("wide"), SLEEPY("sleepy"), ONE("one"), SPARKLE("sparkle");

        companion object { fun of(w: String?) = entries.firstOrNull { it.wire == w } }
    }
}

/** One body dot in the unit box. [ring] is its distance from the body's middle, 0 (centre) to 1 (edge). */
data class FaceDot(val x: Float, val y: Float, val r: Float, val shade: Float, val ring: Float, val angle: Float)

/** A face laid out in the unit box (0..1 both ways, y down). [eyeRight] is null for a one-eyed face. */
data class FaceGeometry(
    val dots: List<FaceDot>,
    val eyeLeft: Pair<Float, Float>,
    val eyeRight: Pair<Float, Float>?,
    val eyeRadius: Float,
    val centerX: Float,
    val centerY: Float,
)

object DotFaces {
    const val META_KEY = "keryx_face"

    /** Palette for the picker: soft, readable in both themes; null (the bot's light) comes first. */
    val SWATCHES = listOf(
        "#7C9CFF", "#5CC8B4", "#F2A65A", "#E96B8A", "#B58CFF",
        "#8FD06B", "#F5D25C", "#5AB8F0", "#C9A27E", "#9AA4B8",
    )

    private fun fnv(s: String): Int {
        var h = 0x811C9DC5.toInt()
        for (c in s) { h = h xor c.code; h *= 0x01000193 }
        return h
    }

    /** The face a bot wears until someone picks one: stable per profile name. */
    fun forName(name: String): DotFace {
        val h = fnv(name.ifBlank { "default" })
        val bodies = DotFace.Body.entries
        // ONE and SLEEPY are characterful picks, not defaults.
        val eyes = listOf(DotFace.Eyes.DOTS, DotFace.Eyes.RINGS, DotFace.Eyes.WIDE, DotFace.Eyes.SPARKLE)
        return DotFace(
            seed = h and 0x7FFFFFFF,
            body = bodies[(h ushr 3) % bodies.size],
            eyes = eyes[(h ushr 11) % eyes.size],
        )
    }

    /**
     * Whether a profile avatar is only the desktop app's still copy of ITS generated face, not a
     * picture someone chose. The desktop tells them apart the same way: its roster backfill draws
     * the face at exactly 160×160 PNG (uploads are 256, pets 96×104, Keryx's own still 320), and a
     * real photo is marked `imageKind: "photo"` in the bot's `hermes-bots` meta. A copy is drawn
     * as this phone's dot mascot instead, the way the desktop draws its live face over it.
     */
    fun isDesktopFaceCopy(image: ByteArray, meta: JsonObject?): Boolean {
        if ((meta?.get("imageKind") as? JsonPrimitive)?.contentOrNull == "photo") return false
        val pet = meta?.get("pet")
        if (pet != null && pet !is kotlinx.serialization.json.JsonNull) return false
        if (image.size < 24) return false
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        if ((0 until 8).any { image[it] != sig[it] }) return false
        fun int(at: Int) = (0 until 4).fold(0) { acc, i -> (acc shl 8) or (image[at + i].toInt() and 0xFF) }
        return int(16) == 160 && int(20) == 160
    }

    /** Same body, eyes and colour; a new scatter of dots. */
    fun reroll(face: DotFace, next: Int): DotFace = face.copy(seed = (face.seed * 31 + next * 7919 + 17) and 0x7FFFFFFF)

    fun encode(face: DotFace): JsonObject = buildJsonObject {
        put("v", JsonPrimitive(1))
        put("seed", JsonPrimitive(face.seed))
        put("body", JsonPrimitive(face.body.wire))
        put("eyes", JsonPrimitive(face.eyes.wire))
        face.color?.let { put("color", JsonPrimitive(it)) }
    }

    /** A stored face, or null for anything malformed (a bad block draws the default, never crashes). */
    fun decode(el: JsonElement?): DotFace? {
        val o = el as? JsonObject ?: return null
        val seed = (o["seed"] as? JsonPrimitive)?.intOrNull ?: return null
        val body = DotFace.Body.of((o["body"] as? JsonPrimitive)?.contentOrNull) ?: return null
        val eyes = DotFace.Eyes.of((o["eyes"] as? JsonPrimitive)?.contentOrNull) ?: return null
        val color = (o["color"] as? JsonPrimitive)?.contentOrNull?.takeIf { HEX.matches(it) }
        return DotFace(seed, body, eyes, color)
    }

    private val HEX = Regex("^#[0-9A-Fa-f]{6}$")

    private fun inEllipse(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float, p: Float = 2f): Boolean =
        (abs(x - cx) / rx).pow(p) + (abs(y - cy) / ry).pow(p) <= 1f

    private fun inCircle(x: Float, y: Float, cx: Float, cy: Float, r: Float) = hypot(x - cx, y - cy) <= r

    /** Whether a unit-box point is inside [body]. Every body keeps clear of the box edge. */
    fun inside(body: DotFace.Body, x: Float, y: Float): Boolean = when (body) {
        DotFace.Body.PEBBLE -> inEllipse(x, y, 0.5f, 0.54f, 0.40f, 0.36f)
        DotFace.Body.TALL -> inEllipse(x, y, 0.5f, 0.53f, 0.30f, 0.41f, 2.6f)
        DotFace.Body.WIDE -> inEllipse(x, y, 0.5f, 0.57f, 0.44f, 0.30f, 2.4f)
        DotFace.Body.EARS -> inEllipse(x, y, 0.5f, 0.58f, 0.37f, 0.32f) ||
            inCircle(x, y, 0.25f, 0.25f, 0.11f) || inCircle(x, y, 0.75f, 0.25f, 0.11f)
        DotFace.Body.SPROUT -> inEllipse(x, y, 0.5f, 0.60f, 0.38f, 0.32f) ||
            (abs(x - 0.5f) < 0.035f && y in 0.16f..0.32f) || inCircle(x, y, 0.5f, 0.13f, 0.07f)
        DotFace.Body.GHOST -> {
            // Three round feet, not a wavy hem: a sine hem cut the bottom rows into loose
            // single dots and the ghost read sparse at tile size (3.1).
            val w = 0.37f
            val dome = inCircle(x, y, 0.5f, 0.45f, w) && y <= 0.45f
            val body = abs(x - 0.5f) <= w && y in 0.45f..0.74f
            val feet = y >= 0.74f && listOf(0.5f - w + 0.125f, 0.5f, 0.5f + w - 0.125f).any { inCircle(x, y, it, 0.74f, 0.125f) }
            dome || body || feet
        }
        DotFace.Body.CLOUD -> inCircle(x, y, 0.5f, 0.42f, 0.24f) || inCircle(x, y, 0.29f, 0.58f, 0.19f) ||
            inCircle(x, y, 0.71f, 0.58f, 0.19f) || inEllipse(x, y, 0.5f, 0.66f, 0.38f, 0.14f)
        DotFace.Body.CROWN -> inEllipse(x, y, 0.5f, 0.60f, 0.38f, 0.30f) ||
            listOf(0.27f, 0.5f, 0.73f).any { px ->
                // Three points, each a narrowing triangle up from the brow.
                val half = (y - 0.16f) / (0.36f - 0.16f) * 0.09f
                y in 0.16f..0.36f && abs(x - px) <= half
            }
    }

    /** The eye line and spacing a body wants. */
    private fun eyeLayout(body: DotFace.Body): Triple<Float, Float, Float> = when (body) {
        // y, half-gap, radius
        DotFace.Body.TALL -> Triple(0.45f, 0.11f, 0.068f)
        DotFace.Body.WIDE -> Triple(0.53f, 0.15f, 0.070f)
        DotFace.Body.EARS -> Triple(0.53f, 0.13f, 0.072f)
        DotFace.Body.SPROUT -> Triple(0.56f, 0.13f, 0.070f)
        DotFace.Body.GHOST -> Triple(0.48f, 0.13f, 0.074f)
        DotFace.Body.CLOUD -> Triple(0.53f, 0.13f, 0.068f)
        DotFace.Body.CROWN -> Triple(0.57f, 0.13f, 0.070f)
        DotFace.Body.PEBBLE -> Triple(0.50f, 0.13f, 0.072f)
    }

    fun geometry(face: DotFace): FaceGeometry {
        // Kotlin's seeded generator gives the same sequence for a seed on every platform.
        val rng = kotlin.random.Random(face.seed)
        val spacing = 0.084f + rng.nextFloat() * 0.014f
        val rowH = spacing * sqrt(3f) / 2f
        val (eyeY, gap, eyeR0) = eyeLayout(face.body)
        val eyeR = when (face.eyes) {
            DotFace.Eyes.WIDE -> eyeR0 * 1.25f
            DotFace.Eyes.ONE -> eyeR0 * 1.55f
            else -> eyeR0
        }
        val left = (0.5f - gap) to eyeY
        val right = if (face.eyes == DotFace.Eyes.ONE) null else (0.5f + gap) to eyeY
        val eyeCentres = listOfNotNull(if (right == null) 0.5f to eyeY else left, right)
        val clear = eyeR * 1.18f + spacing * 0.42f

        // Lay the hex grid, keep what the body holds, leave a clearing round each eye.
        val raw = ArrayList<Pair<Float, Float>>()
        val phase = rng.nextFloat() * spacing
        var row = 0
        var y = 0.04f + rng.nextFloat() * rowH
        while (y < 0.97f) {
            var x = 0.03f + phase + if (row % 2 == 1) spacing / 2f else 0f
            while (x < 0.97f) {
                val jx = x + (rng.nextFloat() - 0.5f) * spacing * 0.22f
                val jy = y + (rng.nextFloat() - 0.5f) * spacing * 0.22f
                if (inside(face.body, jx, jy) && eyeCentres.none { (ex, ey) -> hypot(jx - ex, jy - ey) < clear }) {
                    raw += jx to jy
                }
                x += spacing
            }
            y += rowH; row++
        }
        val cx = raw.map { it.first }.average().toFloat().takeIf { !it.isNaN() } ?: 0.5f
        val cy = raw.map { it.second }.average().toFloat().takeIf { !it.isNaN() } ?: 0.5f
        val far = raw.maxOfOrNull { hypot(it.first - cx, it.second - cy) }?.coerceAtLeast(0.01f) ?: 0.5f
        val dots = raw.map { (x, yy) ->
            val d = hypot(x - cx, yy - cy) / far
            FaceDot(
                x = x, y = yy,
                // Edge dots run a touch smaller so the silhouette reads soft, not stamped.
                r = spacing * (0.40f + rng.nextFloat() * 0.08f) * (1f - 0.18f * d * d),
                // Light from the top-left, plus a little grain.
                shade = (((x - 0.2f) + (yy - 0.15f)) / 1.3f + (rng.nextFloat() - 0.5f) * 0.18f).coerceIn(0f, 1f),
                ring = d.coerceIn(0f, 1f),
                angle = atan2(yy - cy, x - cx),
            )
        }
        return FaceGeometry(dots, if (right == null) 0.5f to eyeY else left, right, eyeR, cx, cy)
    }

    /** A dot's offset for the "working" ripple at time [t] seconds, as a radius scale. */
    fun ripple(dot: FaceDot, t: Float): Float = 1f + 0.28f * sin(t * 5.2f - dot.ring * 6.5f).coerceAtLeast(0f)

    /** The idle drift of one dot at time [t]: a few hundredths of the box, never enough to blur the shape. */
    fun drift(dot: FaceDot, t: Float): Pair<Float, Float> =
        0.006f * cos(t * 1.3f + dot.angle * 3f) to 0.006f * sin(t * 1.1f + dot.ring * 5f)
}

/** One pet in the gateway's gallery (`pet.gallery`). [spritesheetUrl] is empty for a pet hatched on the gateway. */
data class PetEntry(
    val slug: String,
    val displayName: String,
    val installed: Boolean,
    val spritesheetUrl: String,
    val curated: Boolean,
) {
    companion object {
        /** Parse `pet.gallery`'s answer; curated first, then by name. Malformed rows are skipped. */
        fun parse(result: JsonObject): List<PetEntry> {
            val rows = result["pets"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
            return rows.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                fun flag(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull == "true"
                val slug = str("slug").ifBlank { return@mapNotNull null }
                PetEntry(slug, str("displayName").ifBlank { slug }, flag("installed"), str("spritesheetUrl"), flag("curated"))
            }.sortedWith(compareByDescending<PetEntry> { it.installed }.thenByDescending { it.curated }.thenBy { it.displayName.lowercase() })
        }
    }
}
