package chat.keryx.app.probe

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * DEBUG-ONLY spike (11-13): can Google's Messages sign-in run inside an in-app WebView, and do the
 * cookies the Google Messages bridge needs come back? It shows cookie NAMES only — values are
 * never displayed, logged, stored or sent. "Forget" wipes this WebView's cookies locally (that
 * does not sign the account out anywhere, so nothing else is affected).
 */
class GoogleSignInProbeActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private var chromeUa = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            setPadding(32, 140, 32, 16); setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(28, 26, 34))
            textSize = 13f; text = "Sign in with the Google account Messages uses, then tap Check."
        }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
                override fun onPageFinished(view: WebView, url: String) { report(url) }
            }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        val defaultUa = web.settings.userAgentString

        fun btn(label: String, on: () -> Unit) = Button(this).apply { text = label; isAllCaps = false; setOnClickListener { on() } }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btn("Check") { report(web.url.orEmpty()) })
            addView(btn("Retry as Chrome") {
                chromeUa = true
                // The WebView marker "; wv" is what some Google pages refuse; same engine otherwise.
                web.settings.userAgentString = defaultUa.replace("; wv", "").replace(Regex("Version/[\\d.]+ "), "")
                CookieManager.getInstance().removeAllCookies(null)
                web.loadUrl(START)
            })
            addView(btn("Forget") {
                CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
                status.text = "Cookies wiped from this test page (the account stays signed in elsewhere)."
            })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(bar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        web.loadUrl(START)
    }

    private fun report(url: String) {
        val raw = CookieManager.getInstance().getCookie("https://messages.google.com").orEmpty()
        val names = raw.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.toSet()
        val missing = REQUIRED.filterNot { it in names }
        val where = runCatching { android.net.Uri.parse(url).let { "${it.host}${it.path}" } }.getOrDefault("?")
        val blocked = url.contains("rejected") || url.contains("disallowed_useragent")
        status.text = buildString {
            append(if (chromeUa) "UA: Chrome-like\n" else "UA: default WebView\n")
            append("Page: ").append(where).append('\n')
            if (blocked) append("⚠ Google refused this sign-in page.\n")
            append(
                if (missing.isEmpty()) "✅ All ${REQUIRED.size} cookies the bridge needs are here."
                else "Missing: ${missing.joinToString()} (have ${REQUIRED.size - missing.size} of ${REQUIRED.size})",
            )
        }
    }

    override fun onDestroy() { web.destroy(); super.onDestroy() }

    private companion object {
        const val START = "https://accounts.google.com/AccountChooser?continue=https://messages.google.com/web/config"
        val REQUIRED = listOf("OSID", "SID", "HSID", "SSID", "APISID", "SAPISID")
    }
}
