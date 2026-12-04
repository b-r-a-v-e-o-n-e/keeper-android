package bg.keeper.core.net

import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import javax.net.SocketFactory

/**
 * Our own SOCKS5 client (RFC 1928, no auth, CONNECT only) towards the embedded Tor / Yggdrasil listener.
 * Used instead of java.net's built-in SOCKS support so that:
 *  * the hostname (.onion) always goes to the proxy unresolved - the phone's DNS never sees it;
 *  * the proxy's reply code (incl. Tor's extended onion-service errors 0xF0..0xF7) becomes a readable error.
 *
 * Wiring with OkHttp: proxy = NO_PROXY, socketFactory = [Socks5SocketFactory], dns = [Socks5SocketFactory.placeholder]
 * (a fake 0.0.0.0 that only carries the name; it is never dialled).
 */
class Socks5SocketFactory(private val proxy: InetSocketAddress) : SocketFactory() {
    init {
        require(proxy.address?.isLoopbackAddress == true) { "SOCKS endpoint must be loopback" }
    }

    override fun createSocket(): Socket = Socks5Socket(proxy)
    override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress.createUnresolved(host, port)) }
    override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket = createSocket(host, port)
    override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket = createSocket(address, port)

    companion object {
        private val ZERO = ByteArray(4)

        /** "Resolves" a name for OkHttp without any DNS: the name rides along in the InetAddress, the address is 0.0.0.0. */
        fun placeholder(hostname: String): InetAddress = InetAddress.getByAddress(hostname, ZERO)

        fun isPlaceholder(a: InetAddress?): Boolean = a is Inet4Address && a.address.all { it == 0.toByte() }

        fun replyText(code: Int): String = when (code) {
            0x01 -> "general SOCKS failure"
            0x02 -> "not allowed by the proxy"
            0x03 -> "network unreachable"
            0x04 -> "host unreachable"
            0x05 -> "connection refused by the NVR"
            0x06 -> "TTL expired / timed out"
            0x07 -> "command not supported"
            0x08 -> "address type not supported"
            0xF0 -> "onion service descriptor not found (NVR offline or address wrong)"
            0xF1 -> "onion service descriptor invalid"
            0xF2 -> "onion service introduction failed"
            0xF3 -> "onion service rendezvous failed"
            0xF4 -> "onion service needs client authorization"
            0xF5 -> "onion service client authorization is wrong"
            0xF6 -> "invalid onion address"
            0xF7 -> "onion service introduction timed out"
            else -> "SOCKS error 0x%02x".format(code)
        }
    }
}

/** A plain socket that connects to the SOCKS proxy and performs the CONNECT handshake for the real target. */
class Socks5Socket(private val proxy: InetSocketAddress) : Socket() {
    override fun connect(endpoint: SocketAddress) = connect(endpoint, 0)

    override fun connect(endpoint: SocketAddress, timeout: Int) {
        val target = endpoint as? InetSocketAddress ?: throw IOException("unsupported address type")
        super.connect(proxy, timeout)
        val previousTimeout = soTimeout
        // The handshake includes Tor building a circuit / rendezvous: give it the connect timeout (or 120 s).
        soTimeout = if (timeout > 0) timeout else 120_000
        try {
            handshake(target)
        } catch (e: IOException) {
            close()
            throw e
        } finally {
            if (!isClosed) soTimeout = previousTimeout
        }
    }

    private fun handshake(target: InetSocketAddress) {
        val out = getOutputStream()
        val inp = getInputStream()
        out.write(byteArrayOf(5, 1, 0)) // version 5, one method: no authentication
        out.flush()
        val m = try {
            inp.readExactly(2)
        } catch (e: java.net.SocketTimeoutException) {
            throw java.net.SocketTimeoutException("the embedded Tor/Yggdrasil SOCKS listener did not answer")
        }
        if (m[0] != 5.toByte() || m[1] != 0.toByte()) throw IOException("SOCKS proxy refused (method ${m[1].toInt() and 0xff})")

        val req = java.io.ByteArrayOutputStream()
        req.write(byteArrayOf(5, 1, 0))
        val addr = target.address
        when {
            target.isUnresolved || Socks5SocketFactory.isPlaceholder(addr) -> {
                val name = target.hostString.toByteArray(Charsets.US_ASCII)
                if (name.isEmpty() || name.size > 255) throw IOException("bad host name length")
                req.write(3); req.write(name.size); req.write(name)
            }
            addr is Inet6Address -> { req.write(4); req.write(addr.address) }
            addr is Inet4Address -> { req.write(1); req.write(addr.address) }
            else -> throw IOException("unsupported address")
        }
        req.write(target.port shr 8 and 0xff); req.write(target.port and 0xff)
        out.write(req.toByteArray())
        out.flush()

        val started = System.nanoTime()
        val head = try {
            inp.readExactly(4)
        } catch (e: java.net.SocketTimeoutException) {
            // The proxy accepted the request but could not open the path to the NVR in time.
            val secs = (System.nanoTime() - started) / 1_000_000_000
            throw java.net.SocketTimeoutException("no path to the NVR within $secs s (Tor/Yggdrasil route not found yet)")
        }
        if (head[0] != 5.toByte()) throw IOException("not a SOCKS5 reply")
        val rep = head[1].toInt() and 0xff
        if (rep != 0) throw IOException("SOCKS: " + Socks5SocketFactory.replyText(rep))
        val skip = when (head[3].toInt() and 0xff) {
            1 -> 4
            4 -> 16
            3 -> inp.readExactly(1)[0].toInt() and 0xff
            else -> throw IOException("bad SOCKS reply address type")
        }
        inp.readExactly(skip + 2) // bound address + port, unused
    }
}

private fun InputStream.readExactly(n: Int): ByteArray {
    val b = ByteArray(n)
    var off = 0
    while (off < n) {
        val r = read(b, off, n - off)
        if (r < 0) throw IOException("SOCKS proxy closed the connection")
        off += r
    }
    return b
}
