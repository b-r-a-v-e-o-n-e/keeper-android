package bg.keeper.core.net

/**
 * Yggdrasil peer URIs, same rules as the NVR (`network/yggdrasil.rs`: valid_peer_uri, parse_peer_list),
 * so a list that the NVR accepts is accepted here too and vice versa.
 */
object Peers {
    val SCHEMES = listOf("tcp", "tls", "quic", "ws", "wss")
    private const val MAX_LEN = 300

    /**
     * EXAMPLES ONLY - not "the truth" (master prompt §5.2). Shown to the user marked as examples, removable.
     * Taken from the public peer list format; reachability is never assumed, it is tested.
     */
    val EXAMPLES: List<String> = emptyList()

    /**
     * Peers the app starts with until the user changes the list (chosen by the project owner, 2026-12-04, from the
     * public peer list). Their reachability is not assumed: the transport screen tests them; any can be removed.
     */
    val DEFAULTS: List<String> = listOf(
        "tcp://y.zbin.eu:7743",
        "quic://ygg-ke.8px.sk:4321",
        "tls://ygg-ke.8px.sk:4321",
        "tls://waw01.yggdrasil.hosted-by.skhron.eu:8884?key=030602cee88a761c68f5f14e1dad430f25238a703b69dc382321a38f833035b0",
        "tcp://waw01.yggdrasil.hosted-by.skhron.eu:8883?key=030602cee88a761c68f5f14e1dad430f25238a703b69dc382321a38f833035b0",
        "tcp://vpn.itrus.su:7991",
        "tls://vpn.itrus.su:7992",
        "tls://ygg1.mk16.de:1338?key=0000000087ee9949eeab56bd430ee8f324cad55abf3993ed9b9be63ce693e18a",
        "tcp://ygg1.mk16.de:1337?key=0000000087ee9949eeab56bd430ee8f324cad55abf3993ed9b9be63ce693e18a",
        "tls://37.205.14.171:993?key=0009e16b9e3afe7b13c3612560410434d3dfc70c8a8a0a63e51e0470cb8124f6",
        "tls://[2a03:3b40:fe:ab::1]:993?key=0009e16b9e3afe7b13c3612560410434d3dfc70c8a8a0a63e51e0470cb8124f6",
    )

    fun isValid(u: String): Boolean {
        if (u.length > MAX_LEN || u.any { it.isISOControl() || it.isWhitespace() }) return false
        val sep = u.indexOf("://")
        if (sep < 0) return false
        val scheme = u.substring(0, sep)
        if (scheme !in SCHEMES) return false
        val rest = u.substring(sep + 3)
        val authorityPath = rest.substringBefore('?')
        val query = if (rest.contains('?')) rest.substringAfter('?') else ""
        val authority = authorityPath.substringBefore('/')
        val host: String
        val port: String
        if (authority.startsWith("[")) {
            val close = authority.indexOf("]:")
            if (close < 0) return false
            host = authority.substring(1, close)
            port = authority.substring(close + 2)
        } else {
            val c = authority.lastIndexOf(':')
            if (c < 0) return false
            host = authority.substring(0, c)
            port = authority.substring(c + 1)
        }
        val p = port.toIntOrNull() ?: return false
        if (p !in 1..65535 || !port.all(Char::isDigit) || !validHost(host)) return false
        return query.isEmpty() || query.all { it.isLetterOrDigit() || it in "=&._-%:+" }
    }

    /** Extracts every valid peer URI from free text (pasted list, markdown, HTML), de-duplicated, in order. */
    fun parseList(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (line in text.lines()) {
            var rest = line
            while (true) {
                val idx = SCHEMES.mapNotNull { s -> rest.indexOf("$s://").takeIf { it >= 0 } }.minOrNull() ?: break
                val tail = rest.substring(idx)
                val end = tail.indexOfFirst { it.isWhitespace() || it in "`\"'<>|)," }.let { if (it < 0) tail.length else it }
                val cand = tail.substring(0, end).trimEnd('.', ';')
                if (isValid(cand)) out += cand
                rest = tail.substring(maxOf(end, 1))
            }
        }
        return out.toList()
    }

    /** Merge imported peers into the existing list: never replaces or reorders what is there. */
    fun merge(existing: List<String>, imported: List<String>): List<String> = (existing + imported).distinct()

    /** host:port for a TCP reachability test, null for QUIC (UDP cannot be tested by connect). */
    fun tcpTarget(uri: String): Pair<String, Int>? {
        if (!isValid(uri) || uri.startsWith("quic://")) return null
        val authority = uri.substringAfter("://").substringBefore('/').substringBefore('?')
        return if (authority.startsWith("[")) {
            authority.substring(1, authority.indexOf(']')) to authority.substringAfter("]:").toInt()
        } else {
            authority.substringBeforeLast(':') to authority.substringAfterLast(':').toInt()
        }
    }

    private fun validHost(h: String): Boolean {
        if (h.isEmpty() || h.length > 253) return false
        if (h.contains(':')) return bg.keeper.core.address.Ipv6.parse(h) != null
        return h.all { it.isLetterOrDigit() || it == '.' || it == '-' } && !h.startsWith('-') && !h.startsWith('.')
    }
}

/** Tor bootstrap state from the control port answer to `GETINFO status/bootstrap-phase`. */
object TorBootstrap {
    /** e.g. `NOTICE BOOTSTRAP PROGRESS=85 TAG=ap_conn_done SUMMARY="Connecting to a relay"` → 85 */
    fun progress(phase: String?): Int? {
        val m = Regex("PROGRESS=(\\d{1,3})").find(phase ?: return null) ?: return null
        return m.groupValues[1].toInt().takeIf { it in 0..100 }
    }

    fun summary(phase: String?): String? = phase?.let { Regex("SUMMARY=\"([^\"]*)\"").find(it)?.groupValues?.get(1) }
}
