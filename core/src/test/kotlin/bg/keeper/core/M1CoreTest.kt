package bg.keeper.core

import bg.keeper.core.address.AddressParseResult
import bg.keeper.core.address.NvrAddressParser
import bg.keeper.core.device.DeviceProfile
import bg.keeper.core.net.Peers
import bg.keeper.core.net.TorBootstrap
import bg.keeper.core.playback.ActivityWindow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DeviceProfileTest {
    @Test fun roundTripWithoutSecrets() {
        val a = (NvrAddressParser.parse("http://[200:1:2::3]:17080", true) as AddressParseResult.Ok).address
        val p = DeviceProfile("d1", "Home", a, "admin", rememberPassword = true, liveLimit = 3, lastVersion = "0.6.0", liveLayout = 9)
        val json = DeviceProfile.listToJson(listOf(p)).toString()
        assertFalse(json.contains("password\":\""))
        val back = DeviceProfile.listFromJson(Json.parseToJsonElement(json) as JsonObject)
        assertEquals(listOf(p), back)
    }

    @Test fun brokenEntriesAreDroppedNotGuessed() {
        val o = Json.parseToJsonElement("""{"devices":[{"id":"x","url":"javascript:alert(1)"},{"url":"http://1.2.3.4:1"},{"id":"ok","url":"http://10.0.0.2:17080"}]}""") as JsonObject
        assertEquals(listOf("ok"), DeviceProfile.listFromJson(o).map { it.id })
    }
}

class PeersTest {
    @Test fun validationMatchesNvrRules() {
        assertTrue(Peers.isValid("tls://1.2.3.4:443"))
        assertTrue(Peers.isValid("tcp://[2001:db8::1]:9001"))
        assertTrue(Peers.isValid("wss://peer.example.org:443/ws?key=abc"))
        assertFalse(Peers.isValid("http://1.2.3.4:443"))
        assertFalse(Peers.isValid("tls://1.2.3.4"))
        assertFalse(Peers.isValid("tls://1.2.3.4:0"))
        assertFalse(Peers.isValid("tls://1.2.3.4:443 x"))
        assertFalse(Peers.isValid("tls://[zz::1]:443"))
    }

    @Test fun parseFreeTextList() {
        val text = """
            * `tls://a.example.org:443` - fast
            tcp://[2001:db8::2]:9001, quic://b.example.org:443.
            junk tls://bad tls://c.example.org:8443;
            tls://a.example.org:443
        """.trimIndent()
        assertEquals(
            listOf("tls://a.example.org:443", "tcp://[2001:db8::2]:9001", "quic://b.example.org:443", "tls://c.example.org:8443"),
            Peers.parseList(text),
        )
        assertEquals(listOf("x", "y", "z"), Peers.merge(listOf("x", "y"), listOf("y", "z")))
    }

    @Test fun tcpTargets() {
        assertEquals("1.2.3.4" to 443, Peers.tcpTarget("tls://1.2.3.4:443"))
        assertEquals("2001:db8::1" to 9001, Peers.tcpTarget("tcp://[2001:db8::1]:9001"))
        assertNull(Peers.tcpTarget("quic://1.2.3.4:443"))
    }

    @Test fun torBootstrap() {
        val s = "NOTICE BOOTSTRAP PROGRESS=85 TAG=ap_conn_done SUMMARY=\"Connecting to a relay\""
        assertEquals(85, TorBootstrap.progress(s))
        assertEquals("Connecting to a relay", TorBootstrap.summary(s))
        assertNull(TorBootstrap.progress("garbage"))
        assertNull(TorBootstrap.progress("PROGRESS=101"))
    }
}

class ActivityWindowTest {
    @Test fun spansUtcDays() {
        val day1 = MutableList<Int?>(2880) { null }.also { it[2879] = 7 } // 2026-12-02 23:59:30
        val day2 = MutableList<Int?>(2880) { null }.also { it[0] = 9; it[1] = 3 }
        val from = Instant.parse("2026-12-02T23:59:00Z").epochSecond
        val to = Instant.parse("2026-12-03T00:00:30Z").epochSecond
        val pts = ActivityWindow.points(mapOf("2026-12-02" to day1, "2026-12-03" to day2), from, to)
        assertEquals(listOf(7, 9), pts.map { it.second })
        assertEquals(Instant.parse("2026-12-02T23:59:30Z").epochSecond, pts[0].first)
    }
}
