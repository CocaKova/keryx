package chat.keryx.app.presentation.model3d

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import chat.keryx.core.mesh.Mesh3D
import chat.keryx.core.protocol.MeshParsers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/** What the card says about a model: its size in mm, its triangles, its bytes. */
data class ModelFacts(val w: Float, val d: Float, val h: Float, val triangles: Int, val bytes: Long) {
    fun encode() = "$w,$d,$h,$triangles,$bytes"

    companion object {
        fun decode(s: String): ModelFacts? = s.trim().split(',').takeIf { it.size == 5 }?.let { p ->
            ModelFacts(
                p[0].toFloatOrNull() ?: return null, p[1].toFloatOrNull() ?: return null,
                p[2].toFloatOrNull() ?: return null, p[3].toIntOrNull() ?: return null, p[4].toLongOrNull() ?: return null,
            )
        }
    }
}

/** A model's card face: its picture (null when the phone could not draw one) and its facts. */
class ModelPreview(val thumb: Bitmap?, val facts: ModelFacts)

/**
 * Reads print files and draws their card pictures (3.2), once each: the picture and the facts
 * are kept beside the file (`<file>.thumb.png`, `<file>.facts`), so a chat scrolled past again,
 * or reopened tomorrow, costs a file read — no parse, no GL. One model at a time, on one thread
 * of its own: a chat with five prints never holds five meshes at once.
 *
 * The picture is drawn off-screen (an EGL pbuffer) by the same [MeshScene] the viewer uses, at
 * twice its size and scaled down, so its edges are smooth without asking the GPU for MSAA.
 * A list never hosts a live GL surface.
 */
object ModelThumbs {
    const val THUMB_W = 560
    const val THUMB_H = 380

    private val gl = Executors.newSingleThreadExecutor { r -> Thread(r, "keryx-model-thumbs") }.asCoroutineDispatcher()
    private val lock = Mutex()

    /** The last mesh read, for the viewer that usually opens right after its card drew. */
    @Volatile private var last: Pair<String, java.lang.ref.SoftReference<Mesh3D>>? = null

    suspend fun preview(file: File): ModelPreview? = lock.withLock {
        withContext(gl) {
            val factsFile = File(file.path + ".facts")
            val thumbFile = File(file.path + ".thumb.png")
            val facts = factsFile.takeIf { it.isFile }?.let { runCatching { ModelFacts.decode(it.readText()) }.getOrNull() }
            if (facts != null) {
                val thumb = thumbFile.takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                return@withContext ModelPreview(thumb, facts)
            }
            val mesh = runCatching { load(file) }.getOrElse { e ->
                android.util.Log.w("KeryxModel", "could not read ${file.name}: ${e.message}"); return@withContext null
            }
            val s = mesh.size
            val made = ModelFacts(s[0], s[1], s[2], mesh.sourceTriangles, file.length())
            runCatching { factsFile.writeText(made.encode()) }
            val thumb = runCatching { render(mesh) }.getOrElse { e ->
                android.util.Log.w("KeryxModel", "no thumbnail for ${file.name}: ${e.message}"); null
            }
            thumb?.let { b -> runCatching { thumbFile.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
            ModelPreview(thumb, made)
        }
    }

    /** The mesh for the viewer: the one the card just read when it is still around. */
    suspend fun mesh(file: File): Mesh3D = lock.withLock {
        last?.takeIf { it.first == file.path }?.second?.get()?.let { return@withLock it }
        withContext(gl) { load(file) }
    }

    /** By extension: STL streamed from disk, OBJ as text, 3MF unzipped to its model parts. */
    private fun load(file: File): Mesh3D {
        val ext = file.name.substringBeforeLast(".thumb").substringAfterLast('.').lowercase()
        val opened = ArrayList<java.io.InputStream>()
        val mesh = try {
            when (ext) {
                "obj" -> MeshParsers.obj(file.readText())
                "3mf" -> MeshParsers.threeMf(threeMfParts(file))
                else -> MeshParsers.stl(file.length(), {
                    // The thinning pass reads the file a second time; each read is its own stream.
                    val input = file.inputStream().buffered(256 * 1024).also(opened::add)
                    MeshParsers.ByteReader { buf, off, len -> input.read(buf, off, len) }
                })
            }
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
        last = file.path to java.lang.ref.SoftReference(mesh)
        return mesh
    }

    /** The XML of every `*.model` part in a 3MF package, capped so a zip bomb stays a zip. */
    private fun threeMfParts(file: File): List<String> {
        val out = ArrayList<String>()
        var budget = 256L shl 20
        java.util.zip.ZipInputStream(file.inputStream().buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory || !e.name.endsWith(".model", ignoreCase = true)) continue
                val bytes = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    budget -= n
                    if (budget < 0) error("3MF too large to read")
                    bytes.write(buf, 0, n)
                }
                out += bytes.toString(Charsets.UTF_8.name())
            }
        }
        return out
    }

    /** One frame of [MeshScene] into a bitmap, off-screen. */
    private fun render(mesh: Mesh3D): Bitmap {
        val w = THUMB_W * 2
        val h = THUMB_H * 2
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "no EGL display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL init failed" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "no EGL config" }
        val config = configs[0]!!
        val context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "no EGL context" }
        val surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
        try {
            check(surface != EGL14.EGL_NO_SURFACE) { "no pbuffer" }
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "makeCurrent failed" }
            val scene = MeshScene()
            scene.init()
            scene.upload(mesh)
            scene.draw(w, h, Orbit())
            GLES20.glFinish()
            val px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
            scene.release()
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            px.rewind()
            raw.copyPixelsFromBuffer(px)
            // GL's rows run bottom-up; flip while scaling down (the scale-down is the anti-aliasing).
            val m = android.graphics.Matrix().apply { postScale(0.5f, -0.5f); postTranslate(0f, THUMB_H.toFloat()) }
            val out = Bitmap.createBitmap(raw, 0, 0, w, h, m, true)
            raw.recycle()
            return out
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }
}
