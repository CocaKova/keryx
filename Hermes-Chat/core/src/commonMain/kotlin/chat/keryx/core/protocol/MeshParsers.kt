package chat.keryx.core.protocol

import chat.keryx.core.mesh.Mesh3D
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 3D print files read into a [Mesh3D] (3.2): STL (binary and ASCII), OBJ, and the meshes of a
 * 3MF. Pure Kotlin, so the parsing, the bounds and the thinning are tested off the phone.
 *
 * Memory is the budget that matters on a phone. An STL is read as a stream ([ByteReader]),
 * never held whole, and the drawn mesh is capped at [DISPLAY_MAX] triangles. A file over the
 * cap is thinned FOR DISPLAY ONLY by vertex clustering: corners snap to a grid, triangles that
 * collapse drop out, so the surface stays closed where uniform sampling would leave holes. The
 * facts (size, count) always come from the whole file.
 */
object MeshParsers {

    /** What the phone draws at most: ~36 MB of floats, a few frames' work for a phone GPU. */
    const val DISPLAY_MAX = 750_000

    /** Bytes in, like `InputStream.read`: up to [len] into [buf] at [off]; -1 at the end. */
    fun interface ByteReader {
        fun read(buf: ByteArray, off: Int, len: Int): Int
    }

    /** Every triangle of a file, nine floats at a time; may be walked more than once. */
    fun interface Triangles {
        fun forEach(sink: (FloatArray) -> Unit)
    }

    class Unreadable(message: String) : Exception(message)

    // ---- STL ---------------------------------------------------------------------------

    /**
     * An STL of [size] bytes. [open] hands a fresh reader each time it is called (the thinning
     * pass reads the file twice). Binary is told from ASCII by the one test that holds: the
     * header's triangle count times 50, plus 84, is the file's size. (Many binary files start
     * with the word `solid` too.)
     */
    fun stl(size: Long, open: () -> ByteReader, maxTriangles: Int = DISPLAY_MAX): Mesh3D {
        val head = ByteArray(84)
        val got = readFully(open(), head, 84)
        if (got >= 84) {
            val count = le32(head, 80).toLong() and 0xFFFFFFFFL
            if (count > 0 && 84 + count * 50 <= size && (84 + count * 50 == size || !startsWithSolid(head))) {
                return build(binaryStl(open, count.toInt()), maxTriangles, count.toInt())
            }
        }
        if (!startsWithSolid(head)) throw Unreadable("not an STL")
        return build(asciiStl(open), maxTriangles, null)
    }

    /** The same, from bytes already in memory. */
    fun stl(bytes: ByteArray, maxTriangles: Int = DISPLAY_MAX): Mesh3D =
        stl(bytes.size.toLong(), { reader(bytes) }, maxTriangles)

    fun reader(bytes: ByteArray): ByteReader {
        var pos = 0
        return ByteReader { buf, off, len ->
            if (pos >= bytes.size) -1 else {
                val n = minOf(len, bytes.size - pos)
                bytes.copyInto(buf, off, pos, pos + n)
                pos += n
                n
            }
        }
    }

    private fun startsWithSolid(head: ByteArray): Boolean {
        var i = 0
        while (i < head.size && head[i].toInt().toChar().isWhitespace()) i++
        return i + 5 <= head.size && head.decodeToString(i, i + 5).equals("solid", ignoreCase = true)
    }

    private fun binaryStl(open: () -> ByteReader, count: Int) = Triangles { sink ->
        val r = open()
        val skip = ByteArray(84)
        if (readFully(r, skip, 84) < 84) return@Triangles
        val chunk = ByteArray(50 * 2048)
        val tri = FloatArray(9)
        var left = count
        while (left > 0) {
            val want = minOf(left, 2048) * 50
            val n = readFully(r, chunk, want)
            val whole = n / 50
            for (t in 0 until whole) {
                val o = t * 50 + 12 // past the stored normal: the winding is what we trust
                for (k in 0 until 9) tri[k] = Float.fromBits(le32(chunk, o + k * 4))
                sink(tri)
            }
            left -= whole
            if (n < want) break
        }
    }

    /** ASCII STL: every `vertex x y z`, three to a facet; everything else is ignored. */
    private fun asciiStl(open: () -> ByteReader) = Triangles { sink ->
        val tokens = Tokens(open())
        val tri = FloatArray(9)
        var k = 0
        while (true) {
            val t = tokens.next() ?: break
            if (!t.equals("vertex", ignoreCase = true)) continue
            for (a in 0 until 3) tri[k++] = tokens.next()?.toFloatOrNull() ?: throw Unreadable("bad vertex")
            if (k == 9) { sink(tri); k = 0 }
        }
    }

    /** Whitespace-separated words from a byte stream, ASCII only (STL's ASCII form is). */
    private class Tokens(private val r: ByteReader) {
        private val buf = ByteArray(64 * 1024)
        private var len = 0
        private var pos = 0
        private val word = StringBuilder()

        fun next(): String? {
            word.clear()
            while (true) {
                if (pos >= len) {
                    len = r.read(buf, 0, buf.size)
                    pos = 0
                    if (len <= 0) return if (word.isEmpty()) null else word.toString()
                }
                val c = (buf[pos++].toInt() and 0xFF).toChar()
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                    if (word.isNotEmpty()) return word.toString()
                } else if (word.length < 64) {
                    word.append(c)
                }
            }
        }
    }

    // ---- OBJ ---------------------------------------------------------------------------

    /** Wavefront OBJ: `v` lines and `f` faces (fanned into triangles; `a/b/c` and negative indices). */
    fun obj(text: String, maxTriangles: Int = DISPLAY_MAX): Mesh3D {
        val v = Floats()
        val faces = ArrayList<IntArray>()
        var count = 0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("v ") || line.startsWith("v\t")) {
                val p = line.substring(2).trim().split(WS)
                if (p.size < 3) continue
                v.add(p[0].toFloatOrNull() ?: 0f); v.add(p[1].toFloatOrNull() ?: 0f); v.add(p[2].toFloatOrNull() ?: 0f)
            } else if (line.startsWith("f ") || line.startsWith("f\t")) {
                val idx = line.substring(2).trim().split(WS).mapNotNull { it.substringBefore('/').toIntOrNull() }
                if (idx.size < 3) continue
                val known = v.size / 3
                faces += IntArray(idx.size) { i -> idx[i].let { if (it < 0) known + it else it - 1 } }
                count += idx.size - 2
            }
        }
        if (count == 0) throw Unreadable("no faces")
        val verts = v.toArray()
        return build(fans(verts, faces), maxTriangles, count)
    }

    // ---- 3MF ---------------------------------------------------------------------------

    private val MODEL_UNIT = Regex("""<model\b[^>]*\bunit\s*=\s*"(\w+)"""")
    private val MESH = Regex("""<mesh\b[\s\S]*?</mesh>""")
    private val VERTEX = Regex("""<vertex\b([^>]*)/?>""")
    private val TRIANGLE = Regex("""<triangle\b([^>]*)/?>""")
    private val ATTR = Regex("""\b(\w+)\s*=\s*"([^"]*)"""")

    /**
     * The meshes of a 3MF's model parts ([models]: each `*.model` file's XML, the package
     * already unzipped). Scaled to millimetres by the model's `unit`. Build transforms are not
     * applied: a multi-part plate shows its parts where each was modelled.
     */
    fun threeMf(models: List<String>, maxTriangles: Int = DISPLAY_MAX): Mesh3D {
        val v = Floats()
        val faces = ArrayList<IntArray>()
        for (xml in models) {
            val scale = when (MODEL_UNIT.find(xml)?.groupValues?.get(1)?.lowercase()) {
                "micron" -> 0.001f
                "centimeter" -> 10f
                "inch" -> 25.4f
                "foot" -> 304.8f
                "meter" -> 1000f
                else -> 1f
            }
            for (mesh in MESH.findAll(xml)) {
                val base = v.size / 3
                for (m in VERTEX.findAll(mesh.value)) {
                    val a = attrs(m.groupValues[1])
                    v.add((a["x"]?.toFloatOrNull() ?: 0f) * scale)
                    v.add((a["y"]?.toFloatOrNull() ?: 0f) * scale)
                    v.add((a["z"]?.toFloatOrNull() ?: 0f) * scale)
                }
                for (m in TRIANGLE.findAll(mesh.value)) {
                    val a = attrs(m.groupValues[1])
                    val i1 = a["v1"]?.toIntOrNull() ?: continue
                    val i2 = a["v2"]?.toIntOrNull() ?: continue
                    val i3 = a["v3"]?.toIntOrNull() ?: continue
                    faces += intArrayOf(base + i1, base + i2, base + i3)
                }
            }
        }
        if (faces.isEmpty()) throw Unreadable("no triangles")
        return build(fans(v.toArray(), faces), maxTriangles, faces.size)
    }

    private fun attrs(s: String): Map<String, String> = ATTR.findAll(s).associate { it.groupValues[1] to it.groupValues[2] }

    private fun fans(verts: FloatArray, faces: List<IntArray>) = Triangles { sink ->
        val tri = FloatArray(9)
        val n = verts.size / 3
        for (f in faces) {
            if (f.any { it < 0 || it >= n }) continue
            for (k in 1 until f.size - 1) {
                put(verts, f[0], tri, 0); put(verts, f[k], tri, 3); put(verts, f[k + 1], tri, 6)
                sink(tri)
            }
        }
    }

    private fun put(verts: FloatArray, i: Int, tri: FloatArray, at: Int) {
        tri[at] = verts[i * 3]; tri[at + 1] = verts[i * 3 + 1]; tri[at + 2] = verts[i * 3 + 2]
    }

    // ---- the one builder ---------------------------------------------------------------

    /**
     * One walk for the count and the bounds, keeping the triangles as it goes while they fit
     * under [maxTriangles]; a file over the cap is walked again and clustered. [knownCount]
     * sizes the array up front when the file says how many it has.
     */
    fun build(source: Triangles, maxTriangles: Int = DISPLAY_MAX, knownCount: Int? = null): Mesh3D {
        val b = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        var count = 0
        var kept: Floats? = Floats(if (knownCount != null && knownCount <= maxTriangles) knownCount * 9 else 9 * 1024)
        source.forEach { t ->
            for (c in 0 until 3) {
                for (a in 0 until 3) {
                    val x = t[c * 3 + a]
                    if (x.isNaN() || x.isInfinite()) return@forEach
                    if (x < b[a]) b[a] = x
                    if (x > b[a + 3]) b[a + 3] = x
                }
            }
            count++
            val k = kept
            if (k != null) {
                if (count > maxTriangles) kept = null else k.addAll(t)
            }
        }
        if (count == 0) throw Unreadable("no triangles")
        kept?.let { return Mesh3D(it.toArray(), count, b) }
        return Mesh3D(cluster(source, b, maxTriangles), count, b)
    }

    /**
     * Vertex clustering on a grid over [b]: each corner snaps to its cell's centre, a triangle
     * whose corners share a cell is gone, and a triangle already drawn (same three cells) is
     * drawn once. The grid starts fine and coarsens until the result fits [maxTriangles].
     */
    internal fun cluster(source: Triangles, b: FloatArray, maxTriangles: Int): FloatArray {
        val extent = max(b[3] - b[0], max(b[4] - b[1], b[5] - b[2])).coerceAtLeast(1e-6f)
        // A closed surface on a G-cell grid keeps about 6·G² triangles.
        var grid = sqrt(maxTriangles / 6.0).toInt().coerceIn(8, 1024) * 2
        while (true) {
            val cell = extent / grid
            val out = Floats(minOf(maxTriangles, 1 shl 16) * 9)
            val seen = LongSet()
            var over = false
            val q = LongArray(3)
            source.forEach { t ->
                if (over) return@forEach
                for (c in 0 until 3) {
                    val ix = floor((t[c * 3] - b[0]) / cell).toLong().coerceIn(0, grid.toLong())
                    val iy = floor((t[c * 3 + 1] - b[1]) / cell).toLong().coerceIn(0, grid.toLong())
                    val iz = floor((t[c * 3 + 2] - b[2]) / cell).toLong().coerceIn(0, grid.toLong())
                    q[c] = (ix shl 42) or (iy shl 21) or iz
                }
                if (q[0] == q[1] || q[1] == q[2] || q[0] == q[2]) return@forEach
                // The same three cells in any order (and either winding) are one triangle.
                val lo = minOf(q[0], minOf(q[1], q[2]))
                val hi = maxOf(q[0], maxOf(q[1], q[2]))
                val mid = q[0] xor q[1] xor q[2] xor lo xor hi
                if (!seen.add(mix(lo, mid, hi))) return@forEach
                if (out.size / 9 >= maxTriangles) { over = true; return@forEach }
                for (c in 0 until 3) {
                    out.add(b[0] + ((q[c] shr 42) + 0.5f) * cell)
                    out.add(b[1] + (((q[c] shr 21) and 0x1FFFFF) + 0.5f) * cell)
                    out.add(b[2] + ((q[c] and 0x1FFFFF) + 0.5f) * cell)
                }
            }
            if (!over || grid <= 8) return out.toArray()
            grid = (grid * 0.7f).toInt().coerceAtLeast(8)
        }
    }

    private fun mix(a: Long, b: Long, c: Long): Long {
        var h = a * -0x61c8864680b583ebL
        h = (h xor (h ushr 31)) + b * -0x3d4d51c2d82b14b1L
        h = (h xor (h ushr 29)) + c * 0x165667b19e3779f9L
        return h xor (h ushr 32)
    }

    // ---- plumbing ----------------------------------------------------------------------

    private val WS = Regex("""\s+""")

    private fun readFully(r: ByteReader, buf: ByteArray, len: Int): Int {
        var got = 0
        while (got < len) {
            val n = r.read(buf, got, len - got)
            if (n <= 0) break
            got += n
        }
        return got
    }

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)

    /** A growable FloatArray. */
    internal class Floats(initial: Int = 1024) {
        private var a = FloatArray(initial.coerceAtLeast(9))
        var size = 0
            private set

        fun add(x: Float) {
            if (size == a.size) a = a.copyOf(a.size * 2)
            a[size++] = x
        }

        fun addAll(t: FloatArray) {
            if (size + t.size > a.size) a = a.copyOf(max(a.size * 2, size + t.size))
            t.copyInto(a, size)
            size += t.size
        }

        fun toArray(): FloatArray = if (size == a.size) a else a.copyOf(size)
    }

    /** An open-addressed set of longs (0 stands for "empty", so 0 is nudged to 1). */
    private class LongSet {
        private var keys = LongArray(1 shl 16)
        private var count = 0

        fun add(k0: Long): Boolean {
            val k = if (k0 == 0L) 1L else k0
            if ((count + 1) * 2 > keys.size) grow()
            var i = (k xor (k ushr 29)).toInt() and (keys.size - 1)
            while (true) {
                val cur = keys[i]
                if (cur == 0L) { keys[i] = k; count++; return true }
                if (cur == k) return false
                i = (i + 1) and (keys.size - 1)
            }
        }

        private fun grow() {
            val old = keys
            keys = LongArray(old.size * 2)
            count = 0
            for (k in old) if (k != 0L) add(k)
        }
    }
}
