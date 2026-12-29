package chat.keryx.core.preview

/**
 * What a preview's page may load from the network. Stock Hermes lets one load anything; a phone
 * also sits on a home network, a VPN and next to the gateway, so here it is narrower: static
 * files (a chart library, a font, a picture) over https on the usual port, from a host that is on
 * the public internet by name AND by every address it resolves to. The app fetches them itself,
 * hop by hop, so a redirect meets the same rule as the first address.
 */
object PreviewNet {
    const val MAX_BYTES = 4L * 1024 * 1024
    const val MAX_REQUESTS = 64
    const val MAX_REDIRECTS = 4

    private val PRIVATE_SUFFIXES = listOf(
        "localhost", "local", "lan", "internal", "intranet", "home", "corp", "private", "arpa", "test", "invalid",
        "example", "onion", "ts.net",
    )

    /** May a page ask for something at this address, before its name is resolved? */
    fun allows(scheme: String, host: String, port: Int, gatewayHosts: Set<String> = emptySet()): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (scheme.lowercase() != "https" || port != 443) return false
        if (h.isEmpty() || '.' !in h || ':' in h || h.startsWith("[")) return false
        // An address written as a number, in any of its spellings, is never a public file host.
        if (h.substringAfterLast('.').let { it.isEmpty() || it.first().isDigit() }) return false
        if (PRIVATE_SUFFIXES.any { h == it || h.endsWith(".$it") }) return false
        return gatewayHosts.none { it.lowercase().trimEnd('.') == h }
    }

    /** Is this address (4 or 16 bytes) out on the public internet? Unknown shapes are not. */
    fun isPublic(address: ByteArray): Boolean = when (address.size) {
        4 -> isPublic4(IntArray(4) { address[it].toInt() and 0xff })
        16 -> isPublic6(IntArray(16) { address[it].toInt() and 0xff })
        else -> false
    }

    private fun isPublic4(b: IntArray): Boolean = when {
        b[0] == 0 || b[0] == 10 || b[0] == 127 || b[0] >= 224 -> false
        b[0] == 100 && b[1] in 64..127 -> false // carrier NAT, and VPNs that borrow it
        b[0] == 169 && b[1] == 254 -> false
        b[0] == 172 && b[1] in 16..31 -> false
        b[0] == 192 && b[1] == 168 -> false
        b[0] == 192 && b[1] == 0 && (b[2] == 0 || b[2] == 2) -> false
        b[0] == 192 && b[1] == 88 && b[2] == 99 -> false
        b[0] == 198 && b[1] in 18..19 -> false
        b[0] == 198 && b[1] == 51 && b[2] == 100 -> false
        b[0] == 203 && b[1] == 0 && b[2] == 113 -> false
        else -> true
    }

    private fun isPublic6(b: IntArray): Boolean {
        val tail = b.copyOfRange(12, 16)
        // IPv4 inside IPv6: mapped, and the translation prefix IPv6-only carriers hand out.
        if ((0..9).all { b[it] == 0 } && b[10] == 0xff && b[11] == 0xff) return isPublic4(tail)
        if (b[0] == 0 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b && (4..11).all { b[it] == 0 }) return isPublic4(tail)
        if (b[0] and 0xe0 != 0x20) return false // only 2000::/3 is global unicast
        if (b[0] == 0x20 && b[1] == 0x02) return false // 6to4
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0) return false // Teredo
        if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0d && b[3] == 0xb8) return false // documentation
        return true
    }
}
