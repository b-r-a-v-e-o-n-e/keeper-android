package bg.keeper.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

class Socks5Test {
    /** Minimal SOCKS5 server: records the CONNECT request, answers [reply], then echoes one line. */
    private fun server(reply: Int, seen: MutableList<ByteArray>): ServerSocket {
        val ss = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            ss.accept().use { s ->
                val i = s.getInputStream()
                val o = s.getOutputStream()
                val greet = ByteArray(3).also { i.read(it) }
                seen += greet
                o.write(byteArrayOf(5, 0))
                val head = ByteArray(4).also { var n = 0; while (n < 4) n += i.read(it, n, 4 - n) }
                val addrLen = when (head[3].toInt()) { 1 -> 4; 4 -> 16; else -> i.read() }
                val rest = ByteArray(addrLen + 2).also { var n = 0; while (n < it.size) n += i.read(it, n, it.size - n) }
                seen += head + rest
                o.write(byteArrayOf(5, reply.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
                if (reply == 0) {
                    val b = ByteArray(5).also { var n = 0; while (n < 5) n += i.read(it, n, 5 - n) }
                    o.write(b)
                }
            }
        }
        return ss
    }

    @Test fun sendsOnionNameUnresolvedAndCarriesData() {
        val seen = mutableListOf<ByteArray>()
        val ss = server(0, seen)
        val f = Socks5SocketFactory(InetSocketAddress(InetAddress.getLoopbackAddress(), ss.localPort))
        val onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion"
        f.createSocket().use { s ->
            s.connect(InetSocketAddress(Socks5SocketFactory.placeholder(onion), 80), 5000)
            s.getOutputStream().write("hello".toByteArray())
            val back = ByteArray(5).also { var n = 0; while (n < 5) n += s.getInputStream().read(it, n, 5 - n) }
            assertEquals("hello", String(back))
        }
        assertEquals(listOf<Byte>(5, 1, 0), seen[0].toList())
        val req = seen[1]
        assertEquals(3, req[3].toInt()) // domain name
        // (the test server consumed the length byte separately: the name starts at index 4)
        assertEquals(onion, String(req, 4, onion.length))
        assertEquals(80, ((req[4 + onion.length].toInt() and 0xff) shl 8) or (req[5 + onion.length].toInt() and 0xff))
    }

    @Test fun sendsIpv6LiteralAsAddress() {
        val seen = mutableListOf<ByteArray>()
        val ss = server(0, seen)
        val f = Socks5SocketFactory(InetSocketAddress(InetAddress.getLoopbackAddress(), ss.localPort))
        f.createSocket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getByName("200:1234::1"), 443), 5000)
            s.getOutputStream().write("12345".toByteArray())
            s.getInputStream().read(ByteArray(5))
        }
        assertEquals(4, seen[1][3].toInt())
        assertEquals(InetAddress.getByName("200:1234::1"), InetAddress.getByAddress(seen[1].copyOfRange(4, 20)))
    }

    @Test fun torExtendedErrorBecomesReadable() {
        val ss = server(0xF0, mutableListOf())
        val f = Socks5SocketFactory(InetSocketAddress(InetAddress.getLoopbackAddress(), ss.localPort))
        try {
            f.createSocket().connect(InetSocketAddress(Socks5SocketFactory.placeholder("x.onion"), 80), 5000)
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!, e.message!!.contains("descriptor not found"))
        }
    }

    @Test fun refusesNonLoopbackProxy() {
        try {
            Socks5SocketFactory(InetSocketAddress(InetAddress.getByName("192.0.2.1"), 9050))
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
