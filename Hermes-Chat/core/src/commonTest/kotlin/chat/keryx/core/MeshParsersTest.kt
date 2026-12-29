package chat.keryx.core

import chat.keryx.core.mesh.MeshMath
import chat.keryx.core.protocol.MeshParsers
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Print files read into a drawable mesh: formats, bounds, normals, and thinning for display. */
class MeshParsersTest {

    /** A w×d×h box from the origin, 12 triangles wound outward. */
    private fun box(w: Float, d: Float, h: Float): List<FloatArray> {
        val c = arrayOf(
            floatArrayOf(0f, 0f, 0f), floatArrayOf(w, 0f, 0f), floatArrayOf(w, d, 0f), floatArrayOf(0f, d, 0f),
            floatArrayOf(0f, 0f, h), floatArrayOf(w, 0f, h), floatArrayOf(w, d, h), floatArrayOf(0f, d, h),
        )
        val faces = listOf(
            intArrayOf(0, 2, 1), intArrayOf(0, 3, 2), intArrayOf(4, 5, 6), intArrayOf(4, 6, 7),
            intArrayOf(0, 1, 5), intArrayOf(0, 5, 4), intArrayOf(1, 2, 6), intArrayOf(1, 6, 5),
            intArrayOf(2, 3, 7), intArrayOf(2, 7, 6), intArrayOf(3, 0, 4), intArrayOf(3, 4, 7),
        )
        return faces.map { f -> FloatArray(9) { i -> c[f[i / 3]][i % 3] } }
    }

    private fun binaryStl(tris: List<FloatArray>, header: String = "keryx test"): ByteArray {
        val out = ByteArray(84 + tris.size * 50)
        header.encodeToByteArray().copyInto(out, 0, 0, minOf(80, header.length))
        fun put32(at: Int, v: Int) { for (k in 0 until 4) out[at + k] = (v shr (8 * k)).toByte() }
        put32(80, tris.size)
        tris.forEachIndexed { t, tri ->
            val o = 84 + t * 50 + 12
            for (k in 0 until 9) put32(o + k * 4, tri[k].toBits())
        }
        return out
    }

    private fun asciiStl(tris: List<FloatArray>) = buildString {
        append("solid cube\n")
        for (t in tris) {
            append("  facet normal 0 0 0\n    outer loop\n")
            for (c in 0 until 3) append("      vertex ${t[c * 3]} ${t[c * 3 + 1]} ${t[c * 3 + 2]}\n")
            append("    endloop\n  endfacet\n")
        }
        append("endsolid cube\n")
    }

    private fun assertNear(expected: Float, actual: Float, eps: Float = 1e-3f) =
        assertTrue(abs(expected - actual) <= eps, "expected $expected, got $actual")

    @Test
    fun a_binary_stl_gives_its_triangles_and_its_size_in_mm() {
        val mesh = MeshParsers.stl(binaryStl(box(101.4f, 48.6f, 62f)))
        assertEquals(12, mesh.sourceTriangles)
        assertEquals(12, mesh.triangles)
        val s = mesh.size
        assertNear(101.4f, s[0]); assertNear(48.6f, s[1]); assertNear(62f, s[2])
        assertTrue(!mesh.decimated)
    }

    @Test
    fun a_binary_stl_whose_header_says_solid_is_still_binary() {
        // Exporters write "solid <name>" into binary headers; only the size test tells them apart.
        val mesh = MeshParsers.stl(binaryStl(box(10f, 20f, 30f), header = "solid exported-by-cad"))
        assertEquals(12, mesh.triangles)
        assertNear(30f, mesh.size[2])
    }

    @Test
    fun an_ascii_stl_reads_the_same_box() {
        val mesh = MeshParsers.stl(asciiStl(box(5f, 6f, 7f)).encodeToByteArray())
        assertEquals(12, mesh.sourceTriangles)
        assertNear(5f, mesh.size[0]); assertNear(6f, mesh.size[1]); assertNear(7f, mesh.size[2])
    }

    @Test
    fun a_file_that_is_no_stl_says_so() {
        assertFailsWith<MeshParsers.Unreadable> { MeshParsers.stl("hello world, not a mesh at all".encodeToByteArray()) }
    }

    @Test
    fun normals_follow_the_winding_and_are_unit_length() {
        val mesh = MeshParsers.stl(binaryStl(box(2f, 2f, 2f)))
        val n = FloatArray(3)
        MeshMath.faceNormal(mesh.positions, 0, n) // the bottom, wound to face down
        assertNear(0f, n[0]); assertNear(0f, n[1]); assertNear(-1f, n[2])
        MeshMath.faceNormal(mesh.positions, 2, n) // the top
        assertNear(1f, n[2])
        for (t in 0 until mesh.triangles) {
            MeshMath.faceNormal(mesh.positions, t, n)
            assertNear(1f, sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]))
        }
        // A degenerate sliver gets a usable normal, not NaN.
        MeshMath.faceNormal(FloatArray(9) { 1f }, 0, n)
        assertEquals(listOf(0f, 0f, 1f), n.toList())
    }

    @Test
    fun obj_faces_fan_into_triangles_with_negative_indices() {
        val obj = """
            # a quad and a triangle
            v 0 0 0
            v 4 0 0
            v 4 3 0
            v 0 3 0
            f 1/1/1 2/2/1 3/3/1 4/4/1
            v 0 0 2
            f -5 -4 -1
        """.trimIndent()
        val mesh = MeshParsers.obj(obj)
        assertEquals(3, mesh.sourceTriangles)
        assertNear(4f, mesh.size[0]); assertNear(3f, mesh.size[1]); assertNear(2f, mesh.size[2])
    }

    @Test
    fun a_3mf_model_is_read_in_its_unit() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <model unit="centimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">
              <resources><object id="1" type="model"><mesh>
                <vertices>
                  <vertex x="0" y="0" z="0"/><vertex x="2" y="0" z="0"/>
                  <vertex x="0" y="1.5" z="0"/><vertex x="0" y="0" z="1"/>
                </vertices>
                <triangles>
                  <triangle v1="0" v2="2" v3="1"/><triangle v1="0" v2="1" v3="3"/>
                  <triangle v1="1" v2="2" v3="3"/><triangle v1="2" v2="0" v3="3"/>
                </triangles>
              </mesh></object></resources>
              <build><item objectid="1"/></build>
            </model>
        """.trimIndent()
        val mesh = MeshParsers.threeMf(listOf(xml))
        assertEquals(4, mesh.sourceTriangles)
        assertNear(20f, mesh.size[0]); assertNear(15f, mesh.size[1]); assertNear(10f, mesh.size[2])
    }

    /** A closed, finely cut sphere: [rings]×[segments]×2 triangles. */
    private fun sphere(rings: Int, segments: Int, r: Float): List<FloatArray> {
        fun p(i: Int, j: Int): FloatArray {
            val th = kotlin.math.PI * i / rings
            val ph = 2 * kotlin.math.PI * j / segments
            return floatArrayOf(
                (r * kotlin.math.sin(th) * kotlin.math.cos(ph)).toFloat(),
                (r * kotlin.math.sin(th) * kotlin.math.sin(ph)).toFloat(),
                (r * kotlin.math.cos(th)).toFloat(),
            )
        }
        val out = ArrayList<FloatArray>()
        for (i in 0 until rings) for (j in 0 until segments) {
            val a = p(i, j); val b = p(i + 1, j); val c = p(i + 1, j + 1); val d = p(i, j + 1)
            out += a + b + c
            out += a + c + d
        }
        return out
    }

    @Test
    fun a_mesh_over_the_cap_is_thinned_for_display_but_its_facts_stay_whole() {
        val tris = sphere(rings = 120, segments = 200, r = 25f) // 48 000 triangles
        val bytes = binaryStl(tris)
        val mesh = MeshParsers.stl(bytes, maxTriangles = 6_000)
        assertEquals(48_000, mesh.sourceTriangles)
        assertTrue(mesh.triangles in 1_000..6_000, "drew ${mesh.triangles}")
        assertTrue(mesh.decimated)
        // Bounds are the file's, not the thinned mesh's.
        assertNear(50f, mesh.size[0], 0.05f); assertNear(50f, mesh.size[2], 0.05f)
        // Every drawn corner still lies on the surface, within one grid cell.
        val cell = 50f / 6f
        for (k in 0 until mesh.positions.size / 3) {
            val x = mesh.positions[k * 3]; val y = mesh.positions[k * 3 + 1]; val z = mesh.positions[k * 3 + 2]
            assertTrue(abs(sqrt(x * x + y * y + z * z) - 25f) < cell, "corner off the surface")
        }
    }

    @Test
    fun a_streamed_stl_is_read_in_small_pieces_the_same() {
        val bytes = binaryStl(box(3f, 4f, 5f))
        val trickle = {
            val r = MeshParsers.reader(bytes)
            MeshParsers.ByteReader { buf, off, len -> r.read(buf, off, minOf(len, 7)) }
        }
        val mesh = MeshParsers.stl(bytes.size.toLong(), trickle)
        assertEquals(12, mesh.triangles)
        assertNear(5f, mesh.size[2])
    }
}
