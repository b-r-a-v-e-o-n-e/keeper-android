package bg.keeper.transport

import bg.keeper.core.address.NvrAddress
import bg.keeper.core.address.Transport
import bg.keeper.core.http.HttpEngine
import bg.keeper.core.http.HttpRequest
import bg.keeper.core.http.HttpResponse
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** State of an embedded network stack (Tor / Yggdrasil). DIRECT is always [Ready]. */
sealed class StackState {
    data object Stopped : StackState()
    data class Starting(val torBootstrapPercent: Int? = null, val yggPeers: Int? = null) : StackState()
    /** Loopback SOCKS5 endpoint, random port, only for this app. */
    data class Ready(val socks: InetSocketAddress?) : StackState()
    data class Failed(val reason: String) : StackState()
}

/** One embedded network stack. Implementations: [DirectStack] now; Tor in M3, Yggdrasil in M4. */
interface NetworkStack {
    val transport: Transport
    val state: StateFlow<StackState>
    fun start()
    fun stop()
}

/**
 * Builds the one OkHttpClient per (device profile, transport) that API calls, Media3 and export downloads share.
 * Rules (docs/api-contract.md, master prompt §5.4):
 *  * no cookie jar: the NVR session cookie lives in core's SessionState and is added per request;
 *  * no redirects (a KEEPER NVR never redirects; following one could leak the cookie to another host);
 *  * Tor/Ygg: our SOCKS5 client to the embedded stack, hostname passed unresolved - the system DNS never sees .onion;
 *  * per-transport timeouts: DIRECT ~10 s, Yggdrasil ~60 s (first route lookup after start can be slow), Tor ~60 s.
 */
object ClientFactory {
    fun forTransport(transport: Transport, socks: InetSocketAddress?): OkHttpClient {
        val connectSecs = when (transport) {
            Transport.DIRECT -> 10L
            Transport.YGGDRASIL -> 60L
            Transport.TOR -> 60L
        }
        val b = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(transport == Transport.DIRECT)
            .connectTimeout(connectSecs, TimeUnit.SECONDS)
            .readTimeout(connectSecs * 2, TimeUnit.SECONDS)
        if (transport != Transport.DIRECT) {
            requireNotNull(socks) { "transport $transport needs its SOCKS endpoint" }
            // Our own SOCKS5 client (core/net/Socks5.kt): the name goes to Tor/Ygg unresolved, errors are readable.
            // OkHttp is told "no proxy"; its DNS step only wraps the name in a placeholder address, nothing is looked up.
            b.proxy(Proxy.NO_PROXY)
            b.socketFactory(bg.keeper.core.net.Socks5SocketFactory(socks))
            b.dns(object : okhttp3.Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> =
                    listOf(bg.keeper.core.net.Socks5SocketFactory.placeholder(hostname))
            })
        }
        return b.build()
    }
}

/** [HttpEngine] over OkHttp. Never logs; never adds Origin; bodies are read fully (API answers are small). */
class OkHttpEngine(private val client: OkHttpClient) : HttpEngine {
    override fun execute(request: HttpRequest): HttpResponse {
        val b = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) -> b.header(k, v) }
        val body = request.body?.toRequestBody(null)
        b.method(request.method, body ?: if (request.method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody(null) else null)
        client.newCall(b.build()).execute().use { r ->
            val bytes = r.body.bytes()
            return HttpResponse(r.code, r.headers.toMultimap(), bytes)
        }
    }
}

/** DIRECT needs no stack. */
class DirectStack : NetworkStack {
    override val transport = Transport.DIRECT
    override val state: StateFlow<StackState> = kotlinx.coroutines.flow.MutableStateFlow(StackState.Ready(null))
    override fun start() = Unit
    override fun stop() = Unit
}

/** Engine for an address once its stack is ready. */
fun engineFor(address: NvrAddress, stack: NetworkStack): HttpEngine {
    require(stack.transport == address.transport)
    val ready = stack.state.value as? StackState.Ready ?: throw IOException("${address.transport} not ready")
    return OkHttpEngine(ClientFactory.forTransport(address.transport, ready.socks))
}
