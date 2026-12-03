package bg.keeper.core.address

/**
 * How the phone reaches an NVR. Decided by the address itself, never guessed from DNS.
 */
enum class Transport { DIRECT, TOR, YGGDRASIL }

/** A validated NVR base address. No credentials, no path: the API lives under `/api/v1` of this origin. */
data class NvrAddress(
    val transport: Transport,
    val scheme: String,
    /** onion host, IPv6 literal without brackets, IPv4 literal or DNS name; lower case */
    val host: String,
    val port: Int,
) {
    val isIpv6Literal: Boolean get() = host.contains(':')

    /** `http://host:port` with brackets around IPv6 literals. */
    val origin: String get() = "$scheme://${if (isIpv6Literal) "[$host]" else host}:$port"

    /** The transport itself authenticates the server and encrypts the traffic (onion / Yggdrasil keys). */
    val transportEncrypted: Boolean get() = transport != Transport.DIRECT || scheme == "https"

    /** For DIRECT: does this look like a home/LAN address (RFC 1918, link-local, ULA, loopback, `.local`)? */
    val looksLikeLocalNetwork: Boolean get() = transport == Transport.DIRECT && isLocalHost(host)
}

sealed class AddressParseResult {
    data class Ok(val address: NvrAddress) : AddressParseResult()
    data class Invalid(val reason: Reason) : AddressParseResult()

    enum class Reason {
        EMPTY, TOO_LONG, CONTROL_CHARACTERS, UNSUPPORTED_SCHEME, HAS_CREDENTIALS, HAS_PATH_OR_QUERY,
        BAD_PORT, BAD_HOST, BAD_ONION, NOT_YGGDRASIL_IPV6,
    }
}

/**
 * Parses what a QR code or a user gives us. Nothing in the input is ever executed or followed:
 * the result is only a host, a port and a transport.
 *
 * Rules (see docs/api-contract.md and the NVR's `network_api.rs`, which puts only `http://<addr>:<port>` into its QR):
 *  * QR mode: a URL with scheme `http` or `https` is required.
 *  * Manual mode: a bare host (`192.168.1.20`, `nvr.local:8080`, `[200:..]`, `xxxx.onion`) is accepted too.
 *  * Port: explicit port wins; a URL without a port uses the scheme default (80/443);
 *    a bare host without a port uses the NVR default 17080.
 *  * `.onion` → TOR (v3 only: 56 base32 characters). IPv6 inside 200::/7 → YGGDRASIL. Everything else → DIRECT.
 *  * Rejected: user info (`user:pass@`), any path other than `/`, query, fragment, whitespace/control characters.
 */
object NvrAddressParser {
    const val DEFAULT_PORT = 17080
    private const val MAX_LEN = 300

    fun parse(raw: String, fromQr: Boolean): AddressParseResult {
        val input = raw.trim()
        if (input.isEmpty()) return invalid(AddressParseResult.Reason.EMPTY)
        if (input.length > MAX_LEN) return invalid(AddressParseResult.Reason.TOO_LONG)
        if (input.any { it.isISOControl() || it.isWhitespace() }) return invalid(AddressParseResult.Reason.CONTROL_CHARACTERS)

        val schemeSep = input.indexOf("://")
        val scheme: String
        val rest: String
        if (schemeSep >= 0) {
            scheme = input.substring(0, schemeSep).lowercase()
            if (scheme != "http" && scheme != "https") return invalid(AddressParseResult.Reason.UNSUPPORTED_SCHEME)
            rest = input.substring(schemeSep + 3)
        } else {
            if (fromQr) return invalid(AddressParseResult.Reason.UNSUPPORTED_SCHEME)
            scheme = "http"
            rest = input
        }

        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authorityEnd < 0) rest else rest.substring(0, authorityEnd)
        val tail = if (authorityEnd < 0) "" else rest.substring(authorityEnd)
        if (tail.isNotEmpty() && tail != "/") return invalid(AddressParseResult.Reason.HAS_PATH_OR_QUERY)
        if (authority.contains('@')) return invalid(AddressParseResult.Reason.HAS_CREDENTIALS)

        val hostPart: String
        val portPart: String?
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return invalid(AddressParseResult.Reason.BAD_HOST)
            hostPart = authority.substring(1, close)
            val after = authority.substring(close + 1)
            portPart = when {
                after.isEmpty() -> null
                after.startsWith(":") -> after.substring(1)
                else -> return invalid(AddressParseResult.Reason.BAD_HOST)
            }
            if (Ipv6.parse(hostPart) == null) return invalid(AddressParseResult.Reason.BAD_HOST)
        } else {
            if (authority.count { it == ':' } > 1) {
                // a bare IPv6 literal without brackets is ambiguous with a port; require brackets
                return invalid(AddressParseResult.Reason.BAD_HOST)
            }
            val colon = authority.lastIndexOf(':')
            hostPart = if (colon >= 0) authority.substring(0, colon) else authority
            portPart = if (colon >= 0) authority.substring(colon + 1) else null
        }

        val port = when {
            portPart != null -> portPart.toIntOrNull()?.takeIf { it in 1..65535 && portPart.all(Char::isDigit) }
                ?: return invalid(AddressParseResult.Reason.BAD_PORT)
            schemeSep >= 0 -> if (scheme == "https") 443 else 80
            else -> DEFAULT_PORT
        }

        val host = hostPart.lowercase()
        if (host.isEmpty()) return invalid(AddressParseResult.Reason.BAD_HOST)

        val transport = when {
            host.endsWith(".onion") -> {
                if (!isValidOnionV3(host)) return invalid(AddressParseResult.Reason.BAD_ONION)
                Transport.TOR
            }
            host.contains(':') -> {
                val bytes = Ipv6.parse(host) ?: return invalid(AddressParseResult.Reason.BAD_HOST)
                if (Ipv6.isYggdrasil(bytes)) Transport.YGGDRASIL else Transport.DIRECT
            }
            else -> {
                if (!isValidIpv4(host) && !isValidDnsName(host)) return invalid(AddressParseResult.Reason.BAD_HOST)
                Transport.DIRECT
            }
        }
        val normalizedHost = if (host.contains(':')) Ipv6.format(Ipv6.parse(host)!!) else host
        return AddressParseResult.Ok(NvrAddress(transport, scheme, normalizedHost, port))
    }

    /** Same rule as the NVR (`identity::valid_onion`): 56 chars of `a-z2-7` + `.onion`. */
    fun isValidOnionV3(host: String): Boolean {
        val id = host.removeSuffix(".onion")
        if (id.length != 56 || id == host) return false
        return id.all { it in 'a'..'z' || it in '2'..'7' }
    }

    fun isValidIpv4(h: String): Boolean {
        val parts = h.split('.')
        return parts.size == 4 && parts.all { p ->
            p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() <= 255 && !(p.length > 1 && p[0] == '0')
        }
    }

    fun isValidDnsName(h: String): Boolean {
        if (h.length > 253 || h.endsWith(".")) return false
        val labels = h.split('.')
        if (labels.last().all(Char::isDigit)) return false // "1.2.3" is a broken IPv4, not a name
        return labels.all { l ->
            l.length in 1..63 && l.first() != '-' && l.last() != '-' &&
                l.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        }
    }

    private fun invalid(r: AddressParseResult.Reason) = AddressParseResult.Invalid(r)
}

fun isLocalHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
    if (NvrAddressParser.isValidIpv4(host)) {
        val o = host.split('.').map { it.toInt() }
        return o[0] == 10 || o[0] == 127 || (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168) ||
            (o[0] == 169 && o[1] == 254) || (o[0] == 100 && o[1] in 64..127)
    }
    val b = Ipv6.parse(host) ?: return false
    val first = b[0].toInt() and 0xff
    val loopback = b.take(15).all { it.toInt() == 0 } && b[15].toInt() == 1
    return loopback || (first and 0xfe) == 0xfc || (first == 0xfe && (b[1].toInt() and 0xc0) == 0x80)
}

/** Minimal IPv6 literal parser (no DNS, no zone ids). */
object Ipv6 {
    fun parse(s: String): ByteArray? {
        if (s.isEmpty() || s.length > 45 || s.contains('%')) return null
        val dbl = s.indexOf("::")
        if (dbl >= 0 && s.indexOf("::", dbl + 1) >= 0) return null
        val hasGap = dbl >= 0
        val parts = if (hasGap) listOf(s.substring(0, dbl), s.substring(dbl + 2)) else listOf(s)
        val words = parts.map { part ->
            if (part.isEmpty()) mutableListOf() else part.split(':').toMutableList()
        }
        if (words.any { list -> list.any { it.isEmpty() } }) return null
        // embedded IPv4 in the very last group (e.g. ::ffff:1.2.3.4) becomes two 16-bit words
        val lastList = words.last()
        if (lastList.isNotEmpty() && lastList.last().contains('.')) {
            val v4 = lastList.removeAt(lastList.size - 1)
            if (!NvrAddressParser.isValidIpv4(v4)) return null
            val o = v4.split('.').map { it.toInt() }
            lastList.add(Integer.toHexString((o[0] shl 8) or o[1]))
            lastList.add(Integer.toHexString((o[2] shl 8) or o[3]))
        }
        if (words.flatten().any { w -> w.length !in 1..4 || !w.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } }) return null
        val head = words[0].map { it.toInt(16) }
        val tail = if (hasGap) words[1].map { it.toInt(16) } else emptyList()
        val total = head.size + tail.size
        if (!hasGap && total != 8) return null
        if (hasGap && total > 7) return null
        val all = head + List(8 - total) { 0 } + tail
        val out = ByteArray(16)
        all.forEachIndexed { i, v -> out[2 * i] = (v shr 8).toByte(); out[2 * i + 1] = v.toByte() }
        return out
    }

    /** Yggdrasil addresses and subnets live in 200::/7 (first byte 0x02 or 0x03). */
    fun isYggdrasil(b: ByteArray): Boolean = ((b[0].toInt() and 0xff) and 0xfe) == 0x02

    /** RFC 5952 canonical text form. */
    fun format(b: ByteArray): String {
        val w = IntArray(8) { ((b[2 * it].toInt() and 0xff) shl 8) or (b[2 * it + 1].toInt() and 0xff) }
        var bestStart = -1
        var bestLen = 0
        var i = 0
        while (i < 8) {
            if (w[i] == 0) {
                var j = i
                while (j < 8 && w[j] == 0) j++
                if (j - i > bestLen && j - i >= 2) { bestStart = i; bestLen = j - i }
                i = j
            } else i++
        }
        val sb = StringBuilder()
        i = 0
        while (i < 8) {
            if (i == bestStart) {
                sb.append("::"); i += bestLen; continue
            }
            if (sb.isNotEmpty() && !sb.endsWith(":")) sb.append(':')
            sb.append(Integer.toHexString(w[i]))
            i++
        }
        return sb.toString()
    }
}
