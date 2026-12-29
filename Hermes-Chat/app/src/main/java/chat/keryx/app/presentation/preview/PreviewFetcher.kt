package chat.keryx.app.presentation.preview

import android.webkit.WebResourceResponse
import chat.keryx.core.preview.PreviewNet
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A preview's only way to the network ([PreviewNet] is the rule). The WebView's own loader follows
 * redirects without asking and shares its cookies with every page in the app, so it is never used:
 * each file is fetched here, with no cookies, no gateway credentials and none of the app's relaxed
 * certificate settings. A name is resolved once and the connection goes to the addresses that were
 * checked, so a name can't point somewhere else between the check and the request.
 */
internal class PreviewFetcher(private val gatewayHosts: () -> Set<String>) {

    /** One loaded page's allowance. */
    class Allowance { internal val used = AtomicInteger() }

    fun fetch(url: String, allowance: Allowance): WebResourceResponse {
        if (allowance.used.incrementAndGet() > PreviewNet.MAX_REQUESTS) return refused()
        return runCatching { load(url) }.getOrNull() ?: refused()
    }

    private fun load(url: String): WebResourceResponse? {
        val gateways = gatewayHosts()
        var at: HttpUrl = url.toHttpUrlOrNull() ?: return null
        repeat(PreviewNet.MAX_REDIRECTS + 1) {
            if (!PreviewNet.allows(at.scheme, at.host, at.port, gateways)) return null
            client.newCall(Request.Builder().url(at).header("Accept", "*/*").build()).execute().use { resp ->
                if (resp.isRedirect) {
                    at = resp.header("Location")?.let(at::resolve) ?: return null
                    return@repeat
                }
                val body = resp.body ?: return null
                if (!resp.isSuccessful || body.contentLength() > PreviewNet.MAX_BYTES) return null
                val source = body.source()
                if (source.request(PreviewNet.MAX_BYTES + 1)) return null
                val type = body.contentType()
                return WebResourceResponse(
                    type?.let { "${it.type}/${it.subtype}" } ?: "application/octet-stream",
                    type?.charset()?.name(),
                    200, "OK",
                    // The frame has no origin, so a font or a module needs to be told it may be used.
                    mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=3600"),
                    ByteArrayInputStream(source.readByteArray()),
                )
            }
        }
        return null
    }

    companion object {
        fun refused() = WebResourceResponse(
            "text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)),
        )

        private val publicOnly = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname).also { all ->
                if (all.isEmpty() || all.any { !PreviewNet.isPublic(it.address) }) throw UnknownHostException(hostname)
            }
        }

        private val client by lazy {
            OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES)
                .proxy(Proxy.NO_PROXY)
                .dns(publicOnly)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS)
                .build()
        }
    }
}
