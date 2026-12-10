package chat.keryx.app.presentation.artifact

import chat.keryx.app.R
import androidx.compose.ui.res.stringResource
import android.annotation.SuppressLint
import android.content.Intent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import chat.keryx.app.KeryxApp
import chat.keryx.app.presentation.ChatViewModel
import chat.keryx.app.presentation.ui.components.KeryxGlyphs
import chat.keryx.app.presentation.ui.components.KeryxRadius
import chat.keryx.app.presentation.ui.components.KeryxSpace
import chat.keryx.app.presentation.ui.components.openExternally
import chat.keryx.app.presentation.ui.nav.KeryxDest
import chat.keryx.app.transport.direct.GatewayRest
import chat.keryx.app.util.saveMediaToDevice
import chat.keryx.app.util.shareMedia
import chat.keryx.core.model.MediaKind
import kotlinx.coroutines.launch
import chat.keryx.app.presentation.ui.components.KeryxType

/**
 * The artifact viewer (2.13): a page the agent wrote, drawn by a WebView inside a [KeryxSpace]
 * on the nav stack, so back returns to the chat exactly where you were.
 *
 * Two sources, tried in this order. Bytes the transport already carries — the media message a
 * `MEDIA:` line became, on either door — are asked of [chat.keryx.app.presentation.MediaDelegate.loadMessageMedia], which
 * is the same cached download the card would have made. Failing that, a path on the gateway
 * host is read over the dashboard's `read-text` (direct door only); a file past the server's
 * preview cap comes down whole through the file download instead, since a mock cut off at
 * 512 KiB is a broken mock.
 *
 * The REST leg is built here from the same settings the transport dials with (the fleet's
 * active gateway, its token or native refresh pair), exactly as the gateway "Test" probe does.
 * The transport's own client is private to it, and a page read is ambient work, not a session's.
 *
 * The WebView is fenced: no file or content access, no JS bridge, and `loadDataWithBaseURL`
 * with a null base, so a relative fetch in the page has no origin to reach the phone through.
 * Network stays on, because a mock that pulls a font or a chart library off a CDN is the
 * common case. Links the page tries to navigate to go to the browser; the viewer stays on
 * the page. No algorithmic darkening: the page is the author's design, and a report the agent
 * set on cream should arrive on cream.
 */
@Composable
fun ArtifactSpace(
    dest: KeryxDest.Artifact,
    viewModel: ChatViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val snack = chat.keryx.app.presentation.ui.components.LocalKeryxSnack.current
    val app = context.applicationContext as? KeryxApp
    val scope = rememberCoroutineScope()
    var reloadTick by remember { mutableIntStateOf(0) }

    // The transport's own REST leg, only where a path can be read — never a second client
    // with its own auth rotation beside the one the door already holds.
    // Read per load, not remembered: a gateway switch or re-dial builds a new client, and a
    // remembered one kept Reload pointed at the old address for good.
    fun rest() =
        if (!viewModel.transportIsDirect) null
        else (app?.transport as? chat.keryx.app.transport.direct.DirectTransport)?.restClient

    val page by produceState<Page>(initialValue = Page.Loading, dest, reloadTick) {
        value = Page.Loading
        // A stalled connection never trips a per-read timeout while bytes still trickle, and
        // "Opening…" with no end left no way out but leaving. Past the deadline it is a failed
        // download with Try again; a media download already under way keeps going and is
        // picked up again by the retry.
        value = kotlinx.coroutines.withTimeoutOrNull(LOAD_DEADLINE_MS) {
            load(dest, rest(), fetchMedia = { room, event -> viewModel.media.loadMessageMedia(room, event) })
        } ?: Page.Failed(null, R.string.work_artifact_err_download)
    }

    var busy by remember { mutableStateOf(false) }
    val ready = page as? Page.Ready

    KeryxSpace(
        title = stringResource(R.string.work_artifact_page),
        hint = chat.keryx.app.presentation.tour.KeryxHints.ARTIFACT,
        onClose = onClose,
        standalone = false,
        liveSlot = {
            Text(
                text = buildString {
                    append(dest.name)
                    ready?.let { append("  ·  ").append(android.text.format.Formatter.formatShortFileSize(context, it.bytes.size.toLong())) }
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.micro,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            // Verbs only once there is a page to act on; a dead Save on a failed load teaches
            // people not to press buttons.
            if (ready != null) {
                val tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (busy) 0.4f else 1f)
                IconButton(onClick = {
                    if (busy) return@IconButton
                    busy = true
                    scope.launch {
                        val where = saveMediaToDevice(context, ready.bytes, dest.name, MediaKind.FILE)
                        snack.show(if (where != null) context.getString(R.string.work_artifact_saved_to, where) else context.getString(R.string.work_artifact_save_failed))
                        busy = false
                    }
                }) { Icon(KeryxGlyphs.Download, contentDescription = stringResource(R.string.work_artifact_save), tint = tint) }
                IconButton(onClick = {
                    if (busy) return@IconButton
                    busy = true
                    scope.launch {
                        if (!shareMedia(context, ready.bytes, dest.name, MediaKind.FILE)) snack.show(context.getString(R.string.work_artifact_share_failed))
                        busy = false
                    }
                }) { Icon(KeryxGlyphs.Share, contentDescription = stringResource(R.string.work_artifact_share), tint = tint) }
                IconButton(onClick = {
                    if (busy) return@IconButton
                    busy = true
                    scope.launch {
                        if (!openExternally(context, ready.bytes, dest.name, MediaKind.FILE)) {
                            snack.show(chat.keryx.app.presentation.ui.components.NO_APP_FOR_FILE)
                        }
                        busy = false
                    }
                }) { Icon(KeryxGlyphs.Exit, contentDescription = stringResource(R.string.work_artifact_open_with), tint = tint) }
            }
            IconButton(onClick = { reloadTick++ }) {
                Icon(
                    KeryxGlyphs.Refresh,
                    contentDescription = stringResource(R.string.work_artifact_reload),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        when (val p = page) {
            Page.Loading -> Text(
                // Honest on both doors: the bytes may come through the room, not the gateway.
                stringResource(R.string.work_artifact_opening_named, dest.name),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
            is Page.Failed -> Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text(
                    stringResource(R.string.work_artifact_open_failed, dest.name),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = KeryxType.bodyLarge,
                )
                Text(
                    p.why ?: stringResource(p.fallback),
                    color = MaterialTheme.colorScheme.error,
                    fontSize = KeryxType.caption,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
                TextButton(onClick = { reloadTick++ }, modifier = Modifier.padding(top = 4.dp)) {
                    Text(stringResource(R.string.work_try_again), fontSize = KeryxType.caption)
                }
            }
            is Page.Ready -> Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(KeryxRadius.card)),
                contentAlignment = Alignment.Center,
            ) {
                val siteRest = rest()
                ArtifactWebView(
                    html = p.html,
                    path = p.path?.takeIf { siteRest != null },
                    fetchSibling = { sibling -> siteRest?.downloadFile(sibling)?.getOrNull() },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** How long a page may take to arrive before the viewer calls it failed. */
private const val LOAD_DEADLINE_MS = 90_000L

/** The loaded page, or why there is none. */
private sealed interface Page {
    data object Loading : Page
    data class Failed(val why: String?, @androidx.annotation.StringRes val fallback: Int = 0) : Page
    /** [path] is set when the page came by path: its folder answers its relative links (2.16). */
    class Ready(val html: String, val bytes: ByteArray, val path: String? = null) : Page
}

private suspend fun load(
    dest: KeryxDest.Artifact,
    rest: GatewayRest?,
    fetchMedia: suspend (roomId: String, eventId: String) -> ByteArray?,
): Page {
    val room = dest.roomId
    val event = dest.eventId
    if (room != null && event != null) {
        // The transport answers null on a failed download (it logs, never throws).
        val bytes = fetchMedia(room, event)
        if (bytes != null) return Page.Ready(bytes.decodeToString(), bytes)
        if (dest.path == null) return Page.Failed(null, R.string.work_artifact_err_room)
    }
    val path = dest.path ?: return Page.Failed(null, R.string.work_artifact_err_nothing)
    if (rest == null) return Page.Failed(null, R.string.work_artifact_err_door)
    val head = rest.readText(path).getOrElse { return Page.Failed(it.message, R.string.work_artifact_err_no_answer) }
    if (!head.truncated) {
        return Page.Ready(head.text, head.text.encodeToByteArray(), path)
    }
    // Past the preview cap: the whole file, not the head of it.
    val bytes = rest.downloadFile(path).getOrElse { return Page.Failed(it.message, R.string.work_artifact_err_download) }
    return Page.Ready(bytes.decodeToString(), bytes, path)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ArtifactWebView(
    html: String,
    modifier: Modifier = Modifier,
    /** The page's own gateway path; null = no siblings (a room file, or no gateway door). */
    path: String? = null,
    fetchSibling: suspend (String) -> ByteArray? = { null },
) {
    val folder = path?.let(chat.keryx.core.model.ArtifactBase::folderOf)
    val base = path?.let(chat.keryx.core.model.ArtifactBase::baseUrl)
    var view by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose { view?.destroy(); view = null }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                // AndroidView hands its view WRAP_CONTENT, and a WebView laid out WRAP_CONTENT gives
                // the page a 0px-tall layout viewport: `100vh`, `height:100%` on html/body and the
                // initial containing block all come out 0 while innerHeight stays real. A page with
                // `html, body { height:100%; overflow:hidden }` then clips everything in flow and
                // shows only its position:fixed layers (a three.js scene drew 60 fps behind a black
                // card; 3.2.0-beta.23). The viewer fills its box, so say so.
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setGeolocationEnabled(false)
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                // A page that fails in its script (an uncaught throw, a rejected import) shows
                // nothing on screen. Its warnings and errors go to logcat under KeryxPage, so a
                // blank page can be read with `adb logcat -s KeryxPage` instead of guessed at.
                webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onConsoleMessage(msg: android.webkit.ConsoleMessage?): Boolean {
                        val m = msg ?: return false
                        val level = m.messageLevel()
                        if (level == android.webkit.ConsoleMessage.MessageLevel.ERROR ||
                            level == android.webkit.ConsoleMessage.MessageLevel.WARNING
                        ) {
                            android.util.Log.w("KeryxPage", "$level ${m.message().take(600)} @${m.lineNumber()}")
                        }
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    // Siblings (2.16): a request on the synthetic origin, inside the page's own
                    // folder, is answered from the gateway's file API. Called off the main
                    // thread, so blocking on the download is allowed here. Anything else is
                    // left to the WebView (the open web) or refused (a path out of the folder).
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                        val url = request?.url ?: return null
                        if (url.host != chat.keryx.core.model.ArtifactBase.HOST) return null
                        val sibling = folder?.let { chat.keryx.core.model.ArtifactBase.resolve(it, url.host, url.path) }
                            ?: return android.webkit.WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        val bytes = kotlinx.coroutines.runBlocking { fetchSibling(sibling) }
                            ?: return android.webkit.WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                        return android.webkit.WebResourceResponse(
                            chat.keryx.core.model.ArtifactBase.mimeOf(sibling), null, java.io.ByteArrayInputStream(bytes),
                        )
                    }

                    // The page may link out; the viewer does not follow. The browser gets the
                    // link, the artifact stays where the eye left it — but only a link a finger
                    // chose, to the web or to mail. The page is agent-written and may carry text
                    // it read off the web: a script or meta-refresh navigating to `tel:`,
                    // `market:` or an app's deep link fired that intent the moment it opened.
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url ?: return false
                        if (!request.isForMainFrame) return false
                        // A link to a sibling page stays in the viewer (served like any sibling).
                        if (folder != null && url.host == chat.keryx.core.model.ArtifactBase.HOST) return false
                        val scheme = url.scheme?.lowercase()
                        if (request.hasGesture() && scheme in setOf("http", "https", "mailto")) {
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                        return true
                    }

                    // The deferred load above boots a page with a real viewport, but a page that
                    // sizes late — or a view resized away and back after load — can still end up
                    // drawing 0x0. Nudge it once the document is finished: a page that re-checks
                    // its size on `resize` heals; one that does not was already sized right.
                    override fun onPageFinished(view: WebView?, url: String?) {
                        view?.evaluateJavascript("window.dispatchEvent(new Event('resize'))", null)
                    }
                }
                view = this
            }
        },
        update = { wv ->
            // Keyed on the text itself: a recomposition with the same page must not reload it
            // and throw away the scroll; a reload that fetched new bytes must.
            if (wv.tag != html) {
                wv.tag = html
                // AndroidView's update runs before the first measure, so the view can still be
                // 0x0 here. A page that sizes its renderer from window.innerWidth at module time
                // (the three.js idiom: setSize(innerWidth, innerHeight) once, re-size only on
                // `resize`) would draw into a 0x0 buffer, and the 0x0 -> real-size change lands
                // while the page is still awaiting its boot — before its resize listener exists —
                // so no event ever heals it (3.2.0-beta.20). Load once the view has
                // a real size instead; the tag guard drops a load a newer page has superseded.
                val load = {
                    if (wv.tag == html && wv.width > 0 && wv.height > 0) {
                        wv.loadDataWithBaseURL(base, html, "text/html", "utf-8", null)
                    }
                }
                if (wv.width > 0 && wv.height > 0) {
                    load()
                } else {
                    wv.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                        override fun onLayoutChange(
                            v: View, left: Int, top: Int, right: Int, bottom: Int,
                            oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
                        ) {
                            if (v.width > 0 && v.height > 0) {
                                v.removeOnLayoutChangeListener(this)
                                load()
                            }
                        }
                    })
                }
            }
        },
    )
}


