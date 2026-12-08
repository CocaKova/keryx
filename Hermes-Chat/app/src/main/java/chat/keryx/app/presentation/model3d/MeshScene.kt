package chat.keryx.app.presentation.model3d

import android.opengl.GLES20
import android.opengl.Matrix
import chat.keryx.core.mesh.Mesh3D
import chat.keryx.core.mesh.MeshMath
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Where the camera sits around a model (3.2): turned [yaw] degrees about the vertical, raised
 * [pitch] degrees, [zoom] times closer than the framing that fits the whole model.
 */
data class Orbit(val yaw: Float = DEFAULT_YAW, val pitch: Float = DEFAULT_PITCH, val zoom: Float = 1f) {
    companion object {
        /** A three-quarter view from the front left, a little above: how a print is photographed. */
        const val DEFAULT_YAW = -58f
        const val DEFAULT_PITCH = 24f
        const val MIN_PITCH = -80f
        const val MAX_PITCH = 88f
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 8f
    }
}

/**
 * A model on a little studio set, drawn with OpenGL ES 2.0 (3.2): a soft backdrop, a grid on
 * the print bed, a contact shadow, and the mesh in matte "filament" grey under a key light, a
 * fill light, a sky/ground ambient and a cool rim — lights that ride with the camera, so every
 * angle is lit like a product shot. The parts that sit near the bed darken a little, which reads
 * as the model resting on something.
 *
 * Hand-written rather than a scene library: it is one mesh and five draws, and a library that
 * could do more would cost the APK megabytes per ABI for nothing this needs (see the 3.2 notes).
 * ES 2.0 is the whole API surface used, so it runs on every device Keryx installs on.
 *
 * All calls on the GL thread. [upload] once per mesh (the mesh is not kept); [draw] per frame,
 * which callers only ask for when something moved.
 */
internal class MeshScene {
    private var meshProgram = 0
    private var flatProgram = 0
    private var meshVbo = 0
    private var vertexCount = 0
    private var gridVbo = 0
    private var gridCount = 0
    private var center = floatArrayOf(0f, 0f, 0f)
    private var radius = 1f
    private var zMin = 0f
    private var zSpan = 1f
    private var footprint = 1f

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    val ready: Boolean get() = vertexCount > 0

    /** Programs; call again after the GL context was lost (it takes the buffers with it). */
    fun init() {
        meshProgram = program(MESH_VS, MESH_FS)
        flatProgram = program(FLAT_VS, FLAT_FS)
        meshVbo = 0; gridVbo = 0; vertexCount = 0
    }

    /** The mesh onto the GPU, in slices so the phone never holds a second full copy of it. */
    fun upload(mesh: Mesh3D) {
        val ids = IntArray(1)
        if (meshVbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(meshVbo), 0)
        GLES20.glGenBuffers(1, ids, 0)
        meshVbo = ids[0]
        val tris = mesh.triangles
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, meshVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, tris * 3 * STRIDE, null, GLES20.GL_STATIC_DRAW)
        val sliceTris = 16_384
        val slice = ByteBuffer.allocateDirect(sliceTris * 3 * STRIDE).order(ByteOrder.nativeOrder())
        val n = FloatArray(3)
        val p = mesh.positions
        var t = 0
        while (t < tris) {
            slice.clear()
            val end = minOf(tris, t + sliceTris)
            for (i in t until end) {
                MeshMath.faceNormal(p, i, n)
                val nx = (n[0] * 127f).toInt().toByte()
                val ny = (n[1] * 127f).toInt().toByte()
                val nz = (n[2] * 127f).toInt().toByte()
                for (c in 0 until 3) {
                    val o = i * 9 + c * 3
                    slice.putFloat(p[o]).putFloat(p[o + 1]).putFloat(p[o + 2])
                    slice.put(nx).put(ny).put(nz).put(0.toByte())
                }
            }
            slice.flip()
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, t * 3 * STRIDE, slice.remaining(), slice)
            t = end
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        vertexCount = tris * 3
        center = mesh.center
        radius = mesh.radius.coerceAtLeast(1e-3f)
        zMin = mesh.bounds[2]
        zSpan = (mesh.bounds[5] - mesh.bounds[2]).coerceAtLeast(1e-3f)
        val s = mesh.size
        footprint = max(s[0], s[1]).coerceAtLeast(radius * 0.5f)
        buildGrid()
    }

    /** The bed's grid: 10 mm squares (coarser for a big model), fading out from the middle. */
    private fun buildGrid() {
        var step = 10f
        while (footprint / step > 24f) step *= 2f
        val half = (footprint * 0.95f / step).toInt().coerceAtLeast(2) * step
        val lines = ArrayList<Float>()
        val z = zMin - zSpan * 0.002f
        var x = -half
        while (x <= half + 0.01f) {
            lines += listOf(center[0] + x, center[1] - half, z, center[0] + x, center[1] + half, z)
            lines += listOf(center[0] - half, center[1] + x, z, center[0] + half, center[1] + x, z)
            x += step
        }
        val buf = ByteBuffer.allocateDirect(lines.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        lines.forEach { buf.put(it) }
        buf.flip()
        val ids = IntArray(1)
        if (gridVbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(gridVbo), 0)
        GLES20.glGenBuffers(1, ids, 0)
        gridVbo = ids[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, gridVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, lines.size * 4, buf, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        gridCount = lines.size / 3
        gridHalf = half
    }

    private var gridHalf = 1f

    fun draw(width: Int, height: Int, orbit: Orbit) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(BG_BOTTOM[0], BG_BOTTOM[1], BG_BOTTOM[2], 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        drawBackdrop()
        if (!ready) return

        val aspect = width.toFloat() / height.coerceAtLeast(1)
        // Fit the bounding sphere in the narrower side of the view, then zoom.
        val fovY = 30f
        val half = Math.toRadians(fovY / 2.0).toFloat()
        val fitHalf = if (aspect >= 1f) half else kotlin.math.atan(kotlin.math.tan(half) * aspect)
        val dist = radius / sin(fitHalf) * 1.08f / orbit.zoom
        val yaw = Math.toRadians(orbit.yaw.toDouble())
        val pitch = Math.toRadians(orbit.pitch.toDouble())
        val ex = (cos(pitch) * cos(yaw)).toFloat()
        val ey = (cos(pitch) * sin(yaw)).toFloat()
        val ez = sin(pitch).toFloat()
        val eye = floatArrayOf(center[0] + ex * dist, center[1] + ey * dist, center[2] + ez * dist)
        Matrix.perspectiveM(proj, 0, fovY, aspect, (dist - radius * 1.6f).coerceAtLeast(dist * 0.02f), dist + radius * 3f)
        Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], center[0], center[1], center[2], 0f, 0f, 1f)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)

        // Camera basis for the lights: they ride with the view, so every side is lit.
        val toEye = floatArrayOf(ex, ey, ez)
        val right = normalize(floatArrayOf(-ey, ex, 0f).let { if (it[0] == 0f && it[1] == 0f) floatArrayOf(1f, 0f, 0f) else it })
        val up = cross(right, toEye)
        val key = normalize(FloatArray(3) { i -> toEye[i] * 0.75f - right[i] * 0.55f + up[i] * 0.65f })
        val fill = normalize(FloatArray(3) { i -> toEye[i] * 0.6f + right[i] * 0.8f - up[i] * 0.1f })

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        drawShadow()
        drawGrid()
        GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glUseProgram(meshProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProgram, "uMvp"), 1, false, mvp, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(meshProgram, "uKey"), 1, key, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(meshProgram, "uFill"), 1, fill, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(meshProgram, "uEye"), 1, toEye, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(meshProgram, "uBase"), 1, BASE, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(meshProgram, "uHeight"), zMin, zSpan)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, meshVbo)
        val aPos = GLES20.glGetAttribLocation(meshProgram, "aPos")
        val aNor = GLES20.glGetAttribLocation(meshProgram, "aNor")
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, STRIDE, 0)
        GLES20.glEnableVertexAttribArray(aNor)
        GLES20.glVertexAttribPointer(aNor, 3, GLES20.GL_BYTE, true, STRIDE, 12)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNor)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    // ---- the set -------------------------------------------------------------------------

    private val quad = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); flip() }

    /** A vertical wash, lighter overhead: a studio sweep, not a void. */
    private fun drawBackdrop() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        flat(IDENTITY, mode = 0) { aPos ->
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    /** A soft dark pool under the model: it sits on the bed instead of floating above it. */
    private fun drawShadow() {
        val m = FloatArray(16)
        val s = FloatArray(16)
        Matrix.setIdentityM(s, 0)
        Matrix.translateM(s, 0, center[0], center[1], zMin)
        Matrix.scaleM(s, 0, footprint * 0.75f, footprint * 0.75f, 1f)
        Matrix.multiplyMM(m, 0, mvp, 0, s, 0)
        flat(m, mode = 1) { aPos ->
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
    }

    private fun drawGrid() {
        if (gridCount == 0) return
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, gridVbo)
        flat(mvp, mode = 2) { aPos ->
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridCount)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private inline fun flat(matrix: FloatArray, mode: Int, body: (Int) -> Unit) {
        GLES20.glUseProgram(flatProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(flatProgram, "uMvp"), 1, false, matrix, 0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(flatProgram, "uMode"), mode)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(flatProgram, "uTop"), 1, BG_TOP, 0)
        GLES20.glUniform3fv(GLES20.glGetUniformLocation(flatProgram, "uBottom"), 1, BG_BOTTOM, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(flatProgram, "uGrid"), center[0], center[1], gridHalf)
        val aPos = GLES20.glGetAttribLocation(flatProgram, "aPos")
        GLES20.glEnableVertexAttribArray(aPos)
        body(aPos)
        GLES20.glDisableVertexAttribArray(aPos)
    }

    fun release() {
        if (meshVbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(meshVbo), 0)
        if (gridVbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(gridVbo), 0)
        if (meshProgram != 0) GLES20.glDeleteProgram(meshProgram)
        if (flatProgram != 0) GLES20.glDeleteProgram(flatProgram)
        meshVbo = 0; gridVbo = 0; meshProgram = 0; flatProgram = 0; vertexCount = 0
    }

    private fun program(vs: String, fs: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) error("shader: " + GLES20.glGetShaderInfoLog(s))
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) error("program: " + GLES20.glGetProgramInfoLog(p))
        return p
    }

    private fun normalize(v: FloatArray): FloatArray {
        val l = kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).coerceAtLeast(1e-6f)
        return floatArrayOf(v[0] / l, v[1] / l, v[2] / l)
    }

    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0],
    )

    companion object {
        /** Position (3 floats) + normal (3 signed bytes + 1 pad): 16 bytes a corner. */
        private const val STRIDE = 16
        private val IDENTITY = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        /** PLA-grey with a hint of warmth: reads as a printed part, not as a CAD default. */
        private val BASE = floatArrayOf(0.86f, 0.84f, 0.80f)
        val BG_TOP = floatArrayOf(0.20f, 0.215f, 0.24f)
        val BG_BOTTOM = floatArrayOf(0.085f, 0.09f, 0.10f)

        private const val MESH_VS = """
            uniform mat4 uMvp;
            uniform vec2 uHeight;
            attribute vec3 aPos;
            attribute vec3 aNor;
            varying vec3 vNor;
            varying float vH;
            void main() {
                vNor = aNor;
                vH = (aPos.z - uHeight.x) / uHeight.y;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val MESH_FS = """
            precision mediump float;
            uniform vec3 uKey;
            uniform vec3 uFill;
            uniform vec3 uEye;
            uniform vec3 uBase;
            varying vec3 vNor;
            varying float vH;
            void main() {
                vec3 n = normalize(vNor);
                if (!gl_FrontFacing) n = -n;
                float k = dot(n, uKey);
                float key = max(k, 0.0) * 0.8 + (k * 0.5 + 0.5) * 0.2;
                float fill = max(dot(n, uFill), 0.0);
                float sky = mix(0.62, 1.0, n.z * 0.5 + 0.5);
                float rim = pow(1.0 - max(dot(n, uEye), 0.0), 3.0);
                float ao = mix(0.70, 1.0, smoothstep(0.0, 0.22, vH));
                vec3 c = uBase * (0.30 * sky + 0.72 * key + 0.20 * fill) * ao;
                c += vec3(0.80, 0.88, 1.0) * rim * 0.22;
                gl_FragColor = vec4(c, 1.0);
            }
        """

        private const val FLAT_VS = """
            uniform mat4 uMvp;
            attribute vec4 aPos;
            varying vec2 vUv;
            varying vec3 vWorld;
            void main() {
                vUv = aPos.xy;
                vWorld = aPos.xyz;
                gl_Position = uMvp * vec4(aPos.xyz, 1.0);
            }
        """

        // uMode 0: the backdrop wash; 1: the contact shadow; 2: the bed grid.
        private const val FLAT_FS = """
            precision mediump float;
            uniform int uMode;
            uniform vec3 uTop;
            uniform vec3 uBottom;
            uniform vec3 uGrid;
            varying vec2 vUv;
            varying vec3 vWorld;
            void main() {
                if (uMode == 0) {
                    float t = smoothstep(-1.0, 1.0, vUv.y);
                    vec2 c = vUv * vec2(0.8, 1.0) - vec2(0.0, 0.15);
                    float glow = 1.0 - smoothstep(0.0, 1.4, length(c));
                    gl_FragColor = vec4(mix(uBottom, uTop, t) + glow * 0.035, 1.0);
                } else if (uMode == 1) {
                    float d = length(vUv);
                    float a = (1.0 - smoothstep(0.15, 1.0, d)) * 0.55;
                    gl_FragColor = vec4(0.0, 0.0, 0.0, a);
                } else {
                    float d = length(vWorld.xy - uGrid.xy) / uGrid.z;
                    float a = (1.0 - smoothstep(0.35, 1.0, d)) * 0.16;
                    gl_FragColor = vec4(0.75, 0.80, 0.88, a);
                }
            }
        """
    }
}
