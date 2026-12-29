package chat.keryx.app.transport.direct

import java.io.File

/**
 * Files a turn wrote, kept on the phone (3.2 turn outputs), by the call that wrote them and
 * their path: a reopened chat shows the render, the song or the print file as that turn left
 * it, with no second trip to the host — and a later turn that writes the same path again keeps
 * its own copy instead of changing the older turn's.
 *
 * Originals, not shrunk: a mesh or a song has to stay byte-exact, and a picture is decoded at
 * bubble size by the chat anyway. The folder is the app's cache dir (the system may clear it)
 * and is trimmed to [BUDGET] bytes, oldest first. Derived files (a model's thumbnail and its
 * facts) live beside their file and go with it.
 */
internal class OutputStore(private val dir: File?) {

    /** The kept copy of [path] as written by [toolId], when there is one. */
    fun existing(toolId: String, path: String): File? =
        fileOf(toolId, path)?.takeIf { it.isFile && it.length() > 0L }?.also { it.setLastModified(System.currentTimeMillis()) }

    /** Where that copy goes (the caller streams into it). */
    fun fileOf(toolId: String, path: String): File? {
        if (dir == null || path.isBlank()) return null
        val safe = toolId.ifBlank { "call" }.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(80)
        val ext = path.substringAfterLast('/').substringAfterLast('.', "bin").lowercase()
            .replace(Regex("[^a-z0-9]"), "").take(5).ifBlank { "bin" }
        return File(dir, "${safe}_${hash(path)}.$ext")
    }

    /** Drops the oldest files until the folder fits [BUDGET]; [keep] is never dropped. */
    fun trim(keep: File?) {
        val files = dir?.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= BUDGET) break
            if (keep != null && (f == keep || f.name.startsWith(keep.nameWithoutExtension + "."))) continue
            total -= f.length()
            f.delete()
        }
    }

    private fun hash(path: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-1")
        return md.digest(path.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val BUDGET = 384L shl 20
    }
}
