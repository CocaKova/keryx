package chat.keryx.core.model

/**
 * What the full-screen page viewer takes away from a page before it runs. The page may use the web
 * (a font, a chart library, a map), and it may read the files beside it ([ArtifactBase]); these are
 * the ways out that the viewer's own request and link rules never see (3.2.1).
 */
object PageFence {

    /**
     * No form that posts itself somewhere: a POST passes the link rule unseen, so a page could
     * submit to a machine on the home network, or the gateway, with nobody touching it. It leaves
     * everything else to the page.
     */
    const val POLICY = "form-action 'none'; connect-src 'self' https: wss: data: blob:; webrtc 'block'"

    /**
     * Run in every document before its own script: no WebRTC. It is outside every policy, reads the
     * phone's own network address, and talks to whatever it is pointed at. A blank frame a page makes
     * still has it, unless the page is [SEALED].
     */
    const val NO_PEERS = "(function(){" +
        "['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel','RTCIceTransport','RTCDtlsTransport'," +
        "'RTCSctpTransport','RTCRtpSender','RTCRtpReceiver','RTCSessionDescription','RTCIceCandidate','WebTransport']" +
        ".forEach(function(n){try{delete window[n]}catch(e){}" +
        "try{Object.defineProperty(window,n,{value:undefined,writable:false,configurable:false})}catch(e){}})})()"

    /**
     * The response header of every document while a page may read yours. In a sandbox without
     * `allow-same-origin` a page can't reach into a frame it makes (a blank one is made before any
     * script of ours, WebRTC and all), and it has no storage, so nothing it read is there for
     * the next page. Only a header can say `sandbox`; a `<meta>` can't.
     */
    const val SEALED = "sandbox allow-scripts allow-forms allow-modals; $POLICY"

    /** A sandboxed page that touches `localStorage` dies of it: it gets one that lasts as long as it does. */
    const val PAPER_STORAGE = "(function(){['localStorage','sessionStorage'].forEach(function(n){" +
        "try{if(window[n])return}catch(e){}var m=new Map(),f={" +
        "getItem:function(k){k=String(k);return m.has(k)?m.get(k):null},setItem:function(k,v){m.set(String(k),String(v))}," +
        "removeItem:function(k){m.delete(String(k))},clear:function(){m.clear()},key:function(i){return Array.from(m.keys())[i]||null}};" +
        "var s=new Proxy(f,{get:function(t,k){return k==='length'?m.size:k in t?t[k]:m.has(k)?m.get(k):undefined}," +
        "set:function(t,k,v){m.set(String(k),String(v));return true},deleteProperty:function(t,k){m.delete(k);return true}," +
        "has:function(t,k){return k in t||m.has(k)},ownKeys:function(){return Array.from(m.keys())}," +
        "getOwnPropertyDescriptor:function(t,k){return m.has(k)?{value:m.get(k),writable:true,enumerable:true,configurable:true}:undefined}});" +
        "try{Object.defineProperty(window,n,{value:s,configurable:true})}catch(e){}})})()"

    /** [html] with both in it, ahead of anything it runs. */
    fun fenced(html: String): String = afterDoctype(
        html, "<meta http-equiv=\"Content-Security-Policy\" content=\"$POLICY\"><script>$NO_PEERS</script>",
    )

    /** [extra] where a parser still puts it first in the head, without costing the page its doctype
     *  (a page that loses it is laid out by the rules of the nineties). */
    fun afterDoctype(html: String, extra: String): String {
        val end = DOCTYPE.find(html)?.range?.last ?: return extra + html
        return html.substring(0, end + 1) + extra + html.substring(end + 1)
    }

    private val DOCTYPE = Regex("""^\uFEFF?\s*(?:<!--[\s\S]*?-->\s*)*<!doctype[^>]*>""", RegexOption.IGNORE_CASE)
}
