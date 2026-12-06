package chat.keryx.app.transport.direct

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Screenshots the agent's tools took, kept on the phone by tool call id the moment each call
 * lands. Kept, not re-fetched later, because the browser harness writes every capture of a
 * page to the same `shot.png`: an hour on, that path shows a different screen.
 *
 * Shrunk on the way in (long edge [MAX_EDGE], JPEG): a 1456×819 PNG is ~1 MB and the chat
 * shows it at bubble size, with a pinch-zoom that never needs more. The folder is the app's
 * cache dir (evictable by the system) and trimmed to [BUDGET] bytes, oldest first.
 */
internal class ToolShotStore(private val dir: File?) {

    fun read(toolId: String): ByteArray? = fileOf(toolId)?.takeIf { it.isFile }?.let { f ->
        runCatching { f.readBytes().also { f.setLastModified(System.currentTimeMillis()) } }.getOrNull()
    }

    /** Shrinks and keeps [raw]; returns what was kept (or [raw] when it couldn't be decoded). */
    fun save(toolId: String, raw: ByteArray): ByteArray {
        val small = shrink(raw) ?: raw
        val f = fileOf(toolId) ?: return small
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(small)
            tmp.renameTo(f)
            trim()
        }
        return small
    }

    private fun fileOf(toolId: String): File? {
        if (dir == null || toolId.isBlank()) return null
        // Ids are the model's tool_call ids; keep the name filesystem-plain whatever they hold.
        val safe = toolId.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(120)
        return File(dir, "$safe.jpg")
    }

    private fun trim() {
        val files = dir?.listFiles { f -> f.name.endsWith(".jpg") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= BUDGET) break
            total -= f.length()
            f.delete()
        }
    }

    private fun shrink(raw: ByteArray): ByteArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        if (longEdge <= 0) return null
        var sample = 1
        while (longEdge / (sample * 2) >= MAX_EDGE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val scale = MAX_EDGE.toFloat() / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
                .also { if (it !== bmp) bmp.recycle() }
        } else bmp
        ByteArrayOutputStream().use { out ->
            sized.compress(Bitmap.CompressFormat.JPEG, 85, out)
            sized.recycle()
            out.toByteArray()
        }
    }.getOrNull()

    companion object {
        const val MAX_EDGE = 1600
        const val BUDGET = 48L shl 20
    }
}
