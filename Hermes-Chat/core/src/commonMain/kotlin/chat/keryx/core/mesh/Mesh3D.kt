package chat.keryx.core.mesh

import kotlin.math.sqrt

/**
 * A mesh ready to draw (3.2): every triangle as its three corners, flat, nine floats apiece,
 * in the file's own units (millimetres, for anything a printer reads). Built by
 * [chat.keryx.core.protocol.MeshParsers].
 *
 * [sourceTriangles] is how many the file has; when that is more than the phone draws, the
 * mesh was thinned for display ([decimated]) and only the drawing is coarser. The facts on
 * the card (size, triangle count) are always the file's own.
 */
class Mesh3D(
    val positions: FloatArray,
    val sourceTriangles: Int,
    /** Bounds of the whole file, min x/y/z then max x/y/z. */
    val bounds: FloatArray,
) {
    val triangles: Int get() = positions.size / 9
    val decimated: Boolean get() = triangles < sourceTriangles

    /** Width, depth, height: the extent along x, y and z. */
    val size: FloatArray get() = floatArrayOf(bounds[3] - bounds[0], bounds[4] - bounds[1], bounds[5] - bounds[2])

    /** The bounding box's centre and half-diagonal, what a camera frames. */
    val center: FloatArray get() = floatArrayOf((bounds[0] + bounds[3]) / 2f, (bounds[1] + bounds[4]) / 2f, (bounds[2] + bounds[5]) / 2f)
    val radius: Float get() = size.let { s -> sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]) / 2f }
}

/** Small geometry the renderer and the parsers share. Pure. */
object MeshMath {
    /**
     * The unit normal of triangle [tri] in [p] (nine floats per triangle), by the right-hand
     * rule over its corners in file order — what STL's winding means by "outside". Written to
     * [out] at [at]. A degenerate triangle (no area) gets (0, 0, 1) rather than NaN.
     */
    fun faceNormal(p: FloatArray, tri: Int, out: FloatArray, at: Int = 0) {
        val o = tri * 9
        val ux = p[o + 3] - p[o]; val uy = p[o + 4] - p[o + 1]; val uz = p[o + 5] - p[o + 2]
        val vx = p[o + 6] - p[o]; val vy = p[o + 7] - p[o + 1]; val vz = p[o + 8] - p[o + 2]
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len < 1e-20f || len.isNaN()) { nx = 0f; ny = 0f; nz = 1f } else { nx /= len; ny /= len; nz /= len }
        out[at] = nx; out[at + 1] = ny; out[at + 2] = nz
    }
}
