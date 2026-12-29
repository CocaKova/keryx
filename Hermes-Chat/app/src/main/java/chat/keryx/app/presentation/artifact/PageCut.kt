package chat.keryx.app.presentation.artifact

import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.util.concurrent.Executor

/**
 * Runs a page that reads a document saved beside it with no network at all (3.2.1).
 *
 * Refusing its requests isn't enough. A `<link rel=preconnect>` is no request, so nothing asks
 * about it, and its host name can carry words out; an upload or a connection opened before the
 * read stays open after it. So the page is started over: a new view, in a sandbox
 * ([chat.keryx.core.model.PageFence.SEALED]), with every connection the app's WebViews would make
 * pointed at a proxy that isn't there before its first line.
 *
 * The proxy is the process's setting, not one view's: the page that is cut off is stopped before
 * anything else in the app browses.
 *
 * Main thread only.
 */
internal object PageCut {
    private enum class Net { OPEN, CUTTING, CUT, MENDING }

    /** A port nothing may listen on without being root. */
    private const val NOWHERE = "http://127.0.0.1:1"

    private val main = Handler(Looper.getMainLooper())
    private val onMain = Executor { main.post(it) }
    private var net = Net.OPEN
    private var reader: Any? = null
    private var stopReader: () -> Unit = {}
    private val readers = ArrayList<() -> Unit>()
    private val browsers = ArrayList<() -> Unit>()

    /** Without both, a page is given no document at all. */
    val supported: Boolean by lazy {
        runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }.getOrDefault(false)
    }

    /** [run] once nothing [who]'s page does can reach the network. [stop] ends the page. */
    fun sealed(who: Any, stop: () -> Unit, run: () -> Unit) {
        if (!supported) return stop()
        stopAnother(who)
        reader = who
        stopReader = stop
        readers += run
        settle()
    }

    /** [run] with the network there. */
    fun browse(who: Any, run: () -> Unit) {
        stopAnother(who)
        browsers += run
        settle()
    }

    /** [who]'s page is gone (its view destroyed). */
    fun closed(who: Any) {
        if (reader !== who) return
        letGo()
        settle()
    }

    private fun stopAnother(who: Any) {
        if (reader == null || reader === who) return
        val stop = stopReader
        letGo()
        stop()
    }

    private fun letGo() {
        reader = null
        stopReader = {}
        readers.clear()
    }

    /** One change at a time: WebView makes them in the background and says when it has. */
    private fun settle() {
        when (net) {
            Net.CUTTING, Net.MENDING -> Unit
            Net.OPEN -> if (reader == null) browsers.runAll() else {
                net = Net.CUTTING
                // Loopback skips a proxy unless told not to: the gateway can be there.
                val nowhere = ProxyConfig.Builder().addProxyRule(NOWHERE).removeImplicitRules().build()
                ProxyController.getInstance().setProxyOverride(nowhere, onMain) { net = Net.CUT; settle() }
            }
            Net.CUT -> if (reader != null) readers.runAll() else {
                net = Net.MENDING
                ProxyController.getInstance().clearProxyOverride(onMain) { net = Net.OPEN; settle() }
            }
        }
    }

    private fun ArrayList<() -> Unit>.runAll() {
        val run = toList()
        clear()
        run.forEach { it() }
    }
}
