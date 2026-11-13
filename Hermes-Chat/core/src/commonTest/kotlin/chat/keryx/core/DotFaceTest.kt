package chat.keryx.core

import chat.keryx.core.model.BotsJson
import chat.keryx.core.model.DotFace
import chat.keryx.core.model.DotFaces
import chat.keryx.core.model.PetEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DotFaceTest {
    @Test fun aNameAlwaysDrawsTheSameFace() {
        assertEquals(DotFaces.forName("research"), DotFaces.forName("research"))
        assertEquals(DotFaces.geometry(DotFaces.forName("coder")), DotFaces.geometry(DotFaces.forName("coder")))
        assertNotEquals(DotFaces.forName("research").seed, DotFaces.forName("coder").seed)
    }

    @Test fun everyBodyAndEyeMakesAFullFaceInsideTheBox() {
        for (b in DotFace.Body.entries) for (e in DotFace.Eyes.entries) for (seed in listOf(1, 42, 99_999, Int.MAX_VALUE)) {
            val g = DotFaces.geometry(DotFace(seed, b, e))
            assertTrue(g.dots.size >= 30, "$b/$e/$seed has only ${g.dots.size} dots")
            for (d in g.dots) {
                assertTrue(d.x - d.r >= 0f && d.x + d.r <= 1f && d.y - d.r >= 0f && d.y + d.r <= 1f, "$b/$e dot leaves the box")
                assertTrue(d.shade in 0f..1f && d.ring in 0f..1f)
            }
            assertEquals(e == DotFace.Eyes.ONE, g.eyeRight == null)
            // The clearing: no body dot sits on an eye.
            for ((ex, ey) in listOfNotNull(g.eyeLeft, g.eyeRight)) for (d in g.dots) {
                assertTrue(kotlin.math.hypot(d.x - ex, d.y - ey) > g.eyeRadius, "$b/$e dot inside an eye")
            }
        }
    }

    private fun pngHeader(w: Int, h: Int): ByteArray {
        val b = ByteArray(33)
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b)
        fun put(at: Int, v: Int) { for (i in 0 until 4) b[at + i] = (v ushr (24 - 8 * i)).toByte() }
        put(16, w); put(20, h)
        return b
    }

    @Test fun theDesktopsStillFaceCopyGivesWayToTheMascotButAPhotoStays() {
        val copy = pngHeader(160, 160)
        assertTrue(DotFaces.isDesktopFaceCopy(copy, null))
        assertTrue(DotFaces.isDesktopFaceCopy(copy, Json.parseToJsonElement("""{"shape":"blobatar","pet":null}""").jsonObject))
        // The same size marked as a photo, or worn as a pet, is a real choice.
        assertFalse(DotFaces.isDesktopFaceCopy(copy, Json.parseToJsonElement("""{"imageKind":"photo"}""").jsonObject))
        assertFalse(DotFaces.isDesktopFaceCopy(copy, Json.parseToJsonElement("""{"pet":{"slug":"amy"}}""").jsonObject))
        // Uploads (256), pets (96x104), Keryx's own still (320), a JPEG, junk: all stay.
        assertFalse(DotFaces.isDesktopFaceCopy(pngHeader(256, 256), null))
        assertFalse(DotFaces.isDesktopFaceCopy(pngHeader(96, 104), null))
        assertFalse(DotFaces.isDesktopFaceCopy(pngHeader(320, 320), null))
        assertFalse(DotFaces.isDesktopFaceCopy(byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(40), null))
        assertFalse(DotFaces.isDesktopFaceCopy(ByteArray(5), null))
    }

    @Test fun theGhostKeepsAFullHem() {
        // Three feet, not a sine hem that cut the bottom rows into loose dots (3.1).
        for (seed in listOf(1, 7, 42, 1234, 99_999)) {
            val g = DotFaces.geometry(DotFace(seed, DotFace.Body.GHOST, DotFace.Eyes.DOTS))
            assertTrue(g.dots.size >= 40, "ghost $seed has only ${g.dots.size} dots")
            assertTrue(g.dots.count { it.y > 0.72f } >= 6, "ghost $seed hem is thin")
        }
    }

    @Test fun aFaceRoundTripsAndABadOneIsIgnored() {
        val f = DotFace(123, DotFace.Body.GHOST, DotFace.Eyes.SLEEPY, "#5CC8B4")
        assertEquals(f, DotFaces.decode(DotFaces.encode(f)))
        assertEquals(f.copy(color = null), DotFaces.decode(DotFaces.encode(f.copy(color = null))))
        assertNull(DotFaces.decode(Json.parseToJsonElement("""{"seed":1,"body":"blob","eyes":"dots"}""")))
        assertNull(DotFaces.decode(JsonPrimitive("x")))
        assertNull(DotFaces.decode(null))
        // A colour that isn't #RRGGBB falls back to the bot's light rather than failing the face.
        assertNull(DotFaces.decode(Json.parseToJsonElement("""{"seed":1,"body":"tall","eyes":"dots","color":"red"}"""))!!.color)
    }

    @Test fun rerollKeepsTheChoicesAndMovesTheDots() {
        val f = DotFace(7, DotFace.Body.EARS, DotFace.Eyes.RINGS, "#F2A65A")
        val r = DotFaces.reroll(f, 1)
        assertEquals(f.copy(seed = r.seed), r)
        assertNotEquals(f.seed, r.seed)
        assertTrue(r.seed >= 0)
    }

    @Test fun theFaceKeyIsSetAndRemovedWithoutTouchingTheDesktopsKeys() {
        val existing = Json.parseToJsonElement("""{"title":"Coder","shape":"hexagon","created":5}""").jsonObject
        val face = DotFaces.encode(DotFace(1))
        val set = BotsJson.metaPatch(existing, null, null, 9, mapOf(DotFaces.META_KEY to face))
        assertEquals(face, set[DotFaces.META_KEY])
        assertEquals("hexagon", (set["shape"] as JsonPrimitive).content)
        assertEquals(5, (set["created"] as JsonPrimitive).content.toInt())
        val gone = BotsJson.metaPatch(set, null, null, 9, mapOf(DotFaces.META_KEY to null))
        assertFalse(gone.containsKey(DotFaces.META_KEY))
        assertEquals("Coder", (gone["title"] as JsonPrimitive).content)
    }

    @Test fun petGalleryPutsInstalledThenCuratedFirst() {
        val res = Json.parseToJsonElement(
            """{"enabled":true,"pets":[
              {"slug":"zed","displayName":"Zed","installed":false,"spritesheetUrl":"u1","curated":false},
              {"slug":"amy","displayName":"Amy","installed":false,"spritesheetUrl":"u2/curated/x","curated":true},
              {"slug":"mine","displayName":"Mine","installed":true,"spritesheetUrl":"","generated":true},
              {"displayName":"no slug"}
            ]}""",
        ).jsonObject
        assertEquals(listOf("mine", "amy", "zed"), PetEntry.parse(res).map { it.slug })
        assertEquals(emptyList(), PetEntry.parse(JsonObject(emptyMap())))
    }
}
