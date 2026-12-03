package bg.keeper.core.address

import bg.keeper.core.address.AddressParseResult.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NvrAddressParserTest {
    private val onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx" // 56 chars

    private fun ok(s: String, qr: Boolean = true) = (NvrAddressParser.parse(s, qr) as AddressParseResult.Ok).address
    private fun bad(s: String, qr: Boolean = true) = (NvrAddressParser.parse(s, qr) as AddressParseResult.Invalid).reason

    @Test fun torQrFromNvr() {
        val a = ok("http://$onion.onion:17080")
        assertEquals(Transport.TOR, a.transport)
        assertEquals(17080, a.port)
        assertEquals("http://$onion.onion:17080", a.origin)
        assertTrue(a.transportEncrypted)
    }

    @Test fun yggQrFromNvr() {
        val a = ok("http://[200:1234:5678::abcd]:17080")
        assertEquals(Transport.YGGDRASIL, a.transport)
        assertEquals("200:1234:5678::abcd", a.host)
        assertEquals("http://[200:1234:5678::abcd]:17080", a.origin)
        assertEquals(Transport.YGGDRASIL, ok("http://[3ff:0:0:0:0:0:0:1]:17080").transport)
    }

    @Test fun ipv6OutsideYggIsDirect() {
        assertEquals(Transport.DIRECT, ok("http://[fd00::5]:17080").transport)
        assertEquals(Transport.DIRECT, ok("http://[2001:db8::1]:17080").transport)
        assertEquals(Transport.DIRECT, ok("http://[400::1]:17080").transport)
    }

    @Test fun directLanAndInternet() {
        val a = ok("http://192.168.1.20:17080")
        assertEquals(Transport.DIRECT, a.transport)
        assertFalse(a.transportEncrypted)
        assertTrue(a.looksLikeLocalNetwork)
        assertFalse(ok("http://nvr.example.com:8080").looksLikeLocalNetwork)
        assertTrue(ok("https://nvr.example.com").transportEncrypted)
    }

    @Test fun portDefaults() {
        assertEquals(80, ok("http://192.168.1.20").port)
        assertEquals(443, ok("https://nvr.example.com").port)
        assertEquals(17080, ok("192.168.1.20", qr = false).port)
        assertEquals(17080, ok("$onion.onion", qr = false).port)
        assertEquals(17080, ok("[200::1]", qr = false).port)
        assertEquals(9000, ok("nvr.local:9000", qr = false).port)
    }

    @Test fun trailingSlashAndCaseAccepted() {
        val a = ok("HTTP://${onion.uppercase()}.ONION:17080/")
        assertEquals("$onion.onion", a.host)
    }

    @Test fun manualRequiresNoSchemeButQrDoes() {
        assertEquals(Reason.UNSUPPORTED_SCHEME, bad("192.168.1.20:17080", qr = true))
        ok("192.168.1.20:17080", qr = false)
    }

    @Test fun rejectsDangerousOrForeignContent() {
        assertEquals(Reason.EMPTY, bad("   "))
        assertEquals(Reason.UNSUPPORTED_SCHEME, bad("javascript:alert(1)"))
        assertEquals(Reason.UNSUPPORTED_SCHEME, bad("intent://scan/#Intent;scheme=zxing;end"))
        assertEquals(Reason.UNSUPPORTED_SCHEME, bad("rtsp://192.168.1.2:554/live"))
        assertEquals(Reason.UNSUPPORTED_SCHEME, bad("WIFI:S:home;T:WPA;P:secret;;"))
        assertEquals(Reason.HAS_CREDENTIALS, bad("http://admin:pw@192.168.1.20:17080"))
        assertEquals(Reason.HAS_PATH_OR_QUERY, bad("http://192.168.1.20:17080/api/v1/auth/login"))
        assertEquals(Reason.HAS_PATH_OR_QUERY, bad("http://192.168.1.20:17080?x=1"))
        assertEquals(Reason.HAS_PATH_OR_QUERY, bad("http://192.168.1.20:17080#frag"))
        assertEquals(Reason.CONTROL_CHARACTERS, bad("http://192.168.1.20\n:17080"))
        assertEquals(Reason.CONTROL_CHARACTERS, bad("http://192.168.1.20:17080\u0000"))
        ok("http://192.168.1.20:17080\n") // a trailing newline from a scanner is only trimmed
        assertEquals(Reason.CONTROL_CHARACTERS, bad("http://192.168.1 .20"))
        assertEquals(Reason.TOO_LONG, bad("http://" + "a".repeat(400) + ".com"))
    }

    @Test fun rejectsBadPortsAndHosts() {
        assertEquals(Reason.BAD_PORT, bad("http://192.168.1.20:0"))
        assertEquals(Reason.BAD_PORT, bad("http://192.168.1.20:65536"))
        assertEquals(Reason.BAD_PORT, bad("http://192.168.1.20:+80"))
        assertEquals(Reason.BAD_PORT, bad("http://192.168.1.20:"))
        assertEquals(Reason.BAD_HOST, bad("http://300.1.1.1:17080"))
        assertEquals(Reason.BAD_HOST, bad("http://1.2.3:17080"))
        assertEquals(Reason.BAD_HOST, bad("http://-bad-.com:17080"))
        assertEquals(Reason.BAD_HOST, bad("http://[zz::1]:17080"))
        assertEquals(Reason.BAD_HOST, bad("http://[200::1:17080"))
        assertEquals(Reason.BAD_HOST, bad("200::1", qr = false)) // unbracketed IPv6 is ambiguous
        assertEquals(Reason.BAD_HOST, bad("http://[fe80::1%25wlan0]:17080"))
        assertEquals(Reason.BAD_HOST, bad("http://:17080"))
    }

    @Test fun onionMustBeV3() {
        assertEquals(Reason.BAD_ONION, bad("http://abcdefghij234567.onion:17080")) // v2, 16 chars
        assertEquals(Reason.BAD_ONION, bad("http://${onion.dropLast(1)}1.onion:17080")) // '1' not base32
        assertEquals(Reason.BAD_ONION, bad("http://sub.$onion.onion:17080"))
    }

    @Test fun ipv6CanonicalForm() {
        assertEquals("200:0:0:1::", Ipv6.format(Ipv6.parse("0200:0000:0000:0001:0000:0000:0000:0000")!!))
        assertEquals("::1", Ipv6.format(Ipv6.parse("0:0:0:0:0:0:0:1")!!))
        assertEquals("::ffff:102:304", Ipv6.format(Ipv6.parse("::ffff:1.2.3.4")!!))
        assertEquals("2001:db8::1:0:0:1", Ipv6.format(Ipv6.parse("2001:db8:0:0:1:0:0:1")!!))
        assertEquals(null, Ipv6.parse("1:2:3:4:5:6:7:8:9"))
        assertEquals(null, Ipv6.parse("1::2::3"))
        assertEquals(null, Ipv6.parse("1:2:3:4:5:6:7::8")) // :: must stand for at least one group
        assertEquals(null, Ipv6.parse("12345::"))
    }

    @Test fun localNetworkHeuristics() {
        for (h in listOf("10.0.0.1", "172.16.5.5", "172.31.0.1", "192.168.0.10", "127.0.0.1", "169.254.1.1", "nvr.local")) {
            assertTrue(h, isLocalHost(h))
        }
        for (h in listOf("172.32.0.1", "8.8.8.8", "nvr.example.com")) assertFalse(h, isLocalHost(h))
        assertTrue(isLocalHost("fd12::1"))
        assertTrue(isLocalHost("fe80::1"))
        assertFalse(isLocalHost("200::1"))
    }
}
