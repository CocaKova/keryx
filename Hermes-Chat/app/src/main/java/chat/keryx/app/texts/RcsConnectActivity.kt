package chat.keryx.app.texts

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModelProvider
import chat.keryx.app.KeryxApp
import chat.keryx.app.KeryxLocale
import chat.keryx.app.R
import chat.keryx.app.presentation.ui.components.KeryxStatus
import chat.keryx.app.presentation.ui.components.KeryxType
import chat.keryx.app.theme.HermesChatTheme
import kotlinx.coroutines.delay

/**
 * Settings → Texts → Google Messages → Connect: signs the server's Google Messages bridge in.
 * Google's own sign-in page runs in a WebView here; once the cookies the bridge asked for are
 * present they go to the gateway, and the WebView's Google session is wiped. Then the emoji
 * check in Google Messages, and done. Cookie names may be shown; values never are.
 */
class RcsConnectActivity : ComponentActivity() {
    private lateinit var vm: RcsConnectViewModel
    private var web: WebView? = null
    private var defaultUa: String? = null
    private var chromeUa = false
    /** The step whose page the WebView has open, so recomposition doesn't reload it. */
    private var loadedStep: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(KeryxLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[RcsConnectViewModel::class.java]
        val settings = (application as KeryxApp).settingsRepository
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val accent = remember(dark) {
                val d = colorFromHex(settings.accentColorHex, Color(0xFFE55A00))
                if (dark) d else settings.accentColorHexLight?.let { colorFromHex(it, d) } ?: d
            }
            val accent2 = remember(dark) {
                val d = colorFromHex(settings.accentColor2Hex, Color(0xFF8B5CF6))
                if (dark) d else settings.accentColor2HexLight?.let { colorFromHex(it, d) } ?: d
            }
            HermesChatTheme(darkTheme = dark, customAccent = accent, customAccent2 = accent2) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding()) { Screen() }
                }
            }
        }
    }

    @Composable
    private fun Screen() {
        val phase by vm.phase.collectAsState()
        when (val p = phase) {
            RcsConnectViewModel.Phase.Starting -> Busy(stringResource(R.string.texts_gm_starting))
            RcsConnectViewModel.Phase.Waiting -> Busy(stringResource(R.string.texts_gm_waiting))
            is RcsConnectViewModel.Phase.SignIn -> SignIn(p)
            is RcsConnectViewModel.Phase.Emoji -> EmojiStep(p.step)
            RcsConnectViewModel.Phase.Done -> Finished()
            is RcsConnectViewModel.Phase.Failed -> Failed(p)
        }
    }

    @Composable
    private fun SignIn(p: RcsConnectViewModel.Phase.SignIn) {
        LaunchedEffect(p.step.stepId, p.step.url) {
            val url = p.step.url ?: return@LaunchedEffect
            val key = p.step.loginId + "/" + p.step.stepId
            if (loadedStep != key) { loadedStep = key; browse(url) }
        }
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                Text(
                    stringResource(R.string.texts_gm_signin_header),
                    fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (p.notYet) {
                    Spacer(Modifier.height(2.dp))
                    Text(stringResource(R.string.texts_gm_not_yet), fontSize = KeryxType.caption, color = KeryxStatus.warn)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (p.posting) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.texts_gm_sending), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                    } else {
                        TextButton(onClick = ::retryAsChrome, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                            Text(stringResource(R.string.texts_gm_retry_chrome), fontSize = KeryxType.caption)
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { collectCookies(auto = false) }) {
                            Text(stringResource(R.string.texts_gm_continue), fontSize = KeryxType.caption)
                        }
                    }
                    TextButton(onClick = { finish() }) { Text(stringResource(R.string.texts_gm_close), fontSize = KeryxType.caption) }
                }
            }
            AndroidView(
                factory = { webView().also { (it.parent as? ViewGroup)?.removeView(it) } },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }

    @Composable
    private fun EmojiStep(step: RcsStep) {
        var noApp by remember { mutableStateOf(false) }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(step.emoji.orEmpty(), fontSize = KeryxType.glyph, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.texts_gm_emoji_body),
                fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (step.instructions.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(step.instructions, fontSize = KeryxType.caption, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = { noApp = !openMessages() }) {
                Text(stringResource(R.string.texts_gm_open_messages), fontSize = KeryxType.body)
            }
            if (noApp) {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.texts_gm_no_messages_app), fontSize = KeryxType.caption, color = KeryxStatus.warn, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.texts_gm_waiting), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { finish() }) { Text(stringResource(R.string.texts_gm_close), fontSize = KeryxType.caption) }
        }
    }

    @Composable
    private fun Busy(label: String) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
            Spacer(Modifier.height(14.dp))
            Text(label, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { finish() }) { Text(stringResource(R.string.texts_gm_close), fontSize = KeryxType.caption) }
        }
    }

    @Composable
    private fun Finished() {
        LaunchedEffect(Unit) {
            setResult(RESULT_OK)
            delay(1_400)
            finish()
        }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("✓", fontSize = KeryxType.splash, color = KeryxStatus.good)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.texts_gm_done), fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }

    @Composable
    private fun Failed(p: RcsConnectViewModel.Phase.Failed) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(R.string.texts_gm_failed_title), fontSize = KeryxType.title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            val why = when {
                p.unknownStep -> stringResource(R.string.texts_gm_unknown_step)
                p.message.isNullOrBlank() -> stringResource(R.string.texts_gm_failed_generic)
                else -> p.message
            }
            Text(why, fontSize = KeryxType.body, color = KeryxStatus.warn, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Row {
                TextButton(onClick = { finish() }) { Text(stringResource(R.string.texts_gm_close)) }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    loadedStep = null
                    vm.start()
                }) { Text(stringResource(R.string.texts_gm_try_again)) }
            }
        }
    }

    // ---- the WebView ---------------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun webView(): WebView = web ?: WebView(this).also { w ->
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
            override fun onPageFinished(view: WebView, url: String?) { collectCookies(auto = true) }
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        defaultUa = w.settings.userAgentString
        if (chromeUa) w.settings.userAgentString = RcsConnectJson.chromeUserAgent(defaultUa.orEmpty())
        web = w
    }

    /** A page still open in the viewer may have the app's WebViews cut off: this ends it first. */
    private fun browse(url: String) = chat.keryx.app.presentation.artifact.PageCut.browse(this) {
        if (!isDestroyed) webView().loadUrl(url)
    }

    /** Some Google sign-in pages refuse an embedded browser by its "; wv" marker; same engine otherwise. */
    private fun retryAsChrome() {
        val p = vm.phase.value as? RcsConnectViewModel.Phase.SignIn ?: return
        val w = webView()
        chromeUa = true
        w.settings.userAgentString = RcsConnectJson.chromeUserAgent(defaultUa ?: w.settings.userAgentString)
        CookieManager.getInstance().removeAllCookies(null)
        p.step.url?.let(::browse)
    }

    /** Every required cookie there → on to the gateway. [auto] = a page load, not a tap. */
    private fun collectCookies(auto: Boolean) {
        val p = vm.phase.value as? RcsConnectViewModel.Phase.SignIn ?: return
        if (p.posting) return
        val cm = CookieManager.getInstance()
        val values = RcsConnectJson.collect(p.step.cookies) { url -> cm.getCookie(url) }
        if (p.step.cookies.isNotEmpty() && RcsConnectJson.missing(p.step.cookies, values).isEmpty()) {
            // A new page for whatever comes next, even under the same ids.
            if (vm.submit(values)) loadedStep = null
        } else if (!auto) vm.notYet()
    }

    private fun openMessages(): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(MESSAGES_PACKAGE) ?: return false
        return runCatching { startActivity(intent) }.isSuccess
    }

    override fun onDestroy() {
        web?.let { w ->
            (w.parent as? ViewGroup)?.removeView(w)
            if (isFinishing) {
                w.clearCache(true)
                w.clearHistory()
                RcsConnectViewModel.wipeWebSession()
            }
            w.destroy()
        }
        web = null
        super.onDestroy()
    }

    private fun colorFromHex(hex: String, fallback: Color): Color =
        runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

    companion object {
        const val MESSAGES_PACKAGE = RcsStore.MESSAGES
    }
}
