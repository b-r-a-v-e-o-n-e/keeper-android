package bg.keeper.core.http

import java.io.IOException

/**
 * The one seam between the platform-free core and a real HTTP stack.
 * Android: OkHttp client of the device's transport (DIRECT / Tor SOCKS / Yggdrasil SOCKS), see :transport.
 * JVM tests: java.net.http (see contract tests).
 *
 * Implementations MUST NOT add an `Origin` header (the NVR rejects a foreign Origin, see api-contract §1.2),
 * MUST NOT follow redirects to other hosts, MUST NOT log headers or bodies, and MUST NOT keep cookies of their own:
 * the session cookie is owned by [bg.keeper.core.api.SessionState] and sent explicitly.
 */
fun interface HttpEngine {
    @Throws(IOException::class)
    fun execute(request: HttpRequest): HttpResponse
}

class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
) {
    override fun toString(): String = "HttpRequest($method ${redactQuery(url)})" // never print headers/body
}

class HttpResponse(
    val status: Int,
    headers: Map<String, List<String>>,
    val body: ByteArray,
) {
    private val lower: Map<String, List<String>> = headers.mapKeys { it.key.lowercase() }

    fun header(name: String): String? = lower[name.lowercase()]?.firstOrNull()
    fun headers(name: String): List<String> = lower[name.lowercase()] ?: emptyList()

    override fun toString(): String = "HttpResponse($status, ${body.size} bytes)"
}

internal fun redactQuery(url: String): String = url.substringBefore('?') + if (url.contains('?')) "?…" else ""
