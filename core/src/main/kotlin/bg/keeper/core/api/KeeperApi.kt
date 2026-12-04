package bg.keeper.core.api

import bg.keeper.core.address.NvrAddress
import bg.keeper.core.http.HttpEngine
import bg.keeper.core.http.HttpRequest
import bg.keeper.core.http.HttpResponse
import bg.keeper.core.model.Decode
import bg.keeper.core.model.Me
import bg.keeper.core.model.SetupStatus
import bg.keeper.core.model.User
import bg.keeper.core.model.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Session of ONE device profile on ONE transport. RAM only: never persisted, never logged.
 * The NVR binds a session to the network it was created on (LAN/Tor/Ygg), so a profile that switches transport
 * gets a fresh [SessionState] and logs in again.
 */
class SessionState {
    @Volatile var cookie: String? = null
        internal set
    @Volatile var csrf: String? = null
        internal set
    @Volatile var user: User? = null
        internal set

    /** True when the last successful login needed a second factor: such a session cannot be renewed silently. */
    @Volatile var secondFactorAccount: Boolean = false
        internal set

    val isSignedIn: Boolean get() = cookie != null && csrf != null

    fun clear() {
        cookie = null; csrf = null; user = null
    }

    /** Header value for media requests (HLS, recordings, export) made outside [KeeperApi]. */
    fun cookieHeader(): String? = cookie?.let { "${KeeperApi.COOKIE_NAME}=$it" }

    override fun toString(): String = "SessionState(signedIn=$isSignedIn, user=${user?.username})"
}

/**
 * Source of a remembered password for silent re-login. Returns null when the user did not opt in to
 * "remember password" (default off, master prompt §8) – then an expired session goes back to the login screen.
 */
fun interface RememberedCredentials {
    fun get(): Pair<String, CharArray>?
}

sealed class LoginOutcome {
    data class SignedIn(val user: User) : LoginOutcome()
    data class NeedSecondFactor(val challenge: String) : LoginOutcome() {
        override fun toString() = "NeedSecondFactor(<challenge>)"
    }
}

/**
 * Typed client of the KEEPER NVR REST API (`/api/v1`). Blocking: call it from a background dispatcher.
 *
 * Behaviour (docs/api-contract.md §9):
 *  * sends the session cookie and, for non-GET, `X-CSRF-Token`; never an `Origin` header;
 *  * 403 `csrf` → refresh the token with `GET /auth/me` → retry once;
 *  * 401 `unauthorized` → one silent re-login, only with remembered credentials and only for accounts without 2FA;
 *  * never retries a login on `invalid_credentials` or `429` (the NVR bans the IP; over Tor that is every Tor user);
 *  * only idempotent GETs may be retried by the caller after [ApiFailure.Unreachable].
 */
class KeeperApi(
    val address: NvrAddress,
    private val engine: HttpEngine,
    val session: SessionState = SessionState(),
    private val remembered: RememberedCredentials? = null,
) {
    companion object {
        const val COOKIE_NAME = "pinvr_sid"
        const val API_PREFIX = "/api/v1"
        private val json = Json { ignoreUnknownKeys = true; isLenient = false }

        fun query(vararg pairs: Pair<String, Any>): String =
            pairs.joinToString("&", prefix = "?") { (k, v) ->
                URLEncoder.encode(k, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(v.toString(), StandardCharsets.UTF_8)
            }
    }

    fun url(path: String): String = address.origin + API_PREFIX + path

    // ------------------------------------------------------------------------------------------- public / auth

    /** Public reachability probe; also tells whether the first-run wizard is needed. */
    fun setupStatus(): SetupStatus = Decode.setupStatus(expectObject(raw("GET", "/setup/status", null, authed = false), "/setup/status"))

    fun login(username: String, password: CharArray): LoginOutcome {
        val body = jsonBody("username" to username, "password" to String(password))
        val r = raw("POST", "/auth/login", body, authed = false)
        val o = expectObject(r, "/auth/login")
        if (o["need_2fa"] == JsonPrimitive(true)) {
            val challenge = o.str("challenge") ?: throw ApiException(ApiFailure.Unexpected(r.status))
            session.secondFactorAccount = true
            return LoginOutcome.NeedSecondFactor(challenge)
        }
        return adoptSession(r, o, secondFactor = false)
    }

    fun submitSecondFactor(challenge: String, code: String): LoginOutcome.SignedIn {
        val r = raw("POST", "/auth/2fa", jsonBody("challenge" to challenge, "code" to code), authed = false)
        return adoptSession(r, expectObject(r, "/auth/2fa"), secondFactor = true)
    }

    /** Validates the session and refreshes user + CSRF token. */
    fun me(): Me {
        val o = getObject("/auth/me")
        o.str("csrf")?.let { session.csrf = it }
        return Decode.me(o).also { session.user = it.user }
    }

    /** Best effort: the local session is dropped even when the NVR cannot be reached. */
    fun logout() {
        try {
            if (session.isSignedIn) send("POST", "/auth/logout", null)
        } catch (_: ApiException) {
        } finally {
            session.clear()
        }
    }

    // ------------------------------------------------------------------------------------------- generic calls

    fun getObject(path: String): JsonObject = expectObject(call("GET", path, null), path)

    fun send(method: String, path: String, body: JsonElement?): JsonObject = expectObject(call(method, path, body), path)

    /** Authenticated GET that returns bytes (snapshot JPEG, QR SVG). Non-2xx → [ApiException]. */
    fun getBytes(path: String, extraHeaders: Map<String, String> = emptyMap()): HttpResponse {
        val r = call("GET", path, null, extraHeaders)
        if (r.status !in 200..299) throw ApiException(failureOf(r, path))
        return r
    }

    // ------------------------------------------------------------------------------------------- internals

    private fun call(method: String, path: String, body: JsonElement?, extra: Map<String, String> = emptyMap()): HttpResponse {
        if (!session.isSignedIn && !silentRelogin()) throw ApiException(ApiFailure.SessionExpired)
        var r = raw(method, path, body, authed = true, extra = extra)
        if (r.status in 200..299) return r

        var f = failureOf(r, path)
        if (f == ApiFailure.CsrfRejected && method != "GET") {
            me() // refreshes csrf (throws SessionExpired if the session is gone)
            r = raw(method, path, body, authed = true, extra = extra)
            if (r.status in 200..299) return r
            f = failureOf(r, path)
        }
        if (f == ApiFailure.SessionExpired) {
            session.clear()
            if (silentRelogin()) {
                r = raw(method, path, body, authed = true, extra = extra)
                if (r.status in 200..299) return r
                f = failureOf(r, path)
            }
        }
        return r.takeIf { it.status in 200..299 } ?: throw ApiException(f)
    }

    /** One attempt, never on 2FA accounts. A remembered-but-wrong password surfaces as InvalidCredentials. */
    private fun silentRelogin(): Boolean {
        if (session.secondFactorAccount) return false
        val (user, pw) = remembered?.get() ?: return false
        return try {
            when (val out = login(user, pw)) {
                is LoginOutcome.SignedIn -> true
                is LoginOutcome.NeedSecondFactor -> throw ApiException(ApiFailure.SecondFactorRequired(out.challenge))
            }
        } finally {
            pw.fill('\u0000')
        }
    }

    private fun adoptSession(r: HttpResponse, o: JsonObject, secondFactor: Boolean): LoginOutcome.SignedIn {
        val cookie = SetCookie.sessionToken(r.headers("set-cookie"))
        val csrf = o.str("csrf")
        val userObj = o["user"] as? JsonObject
        if (cookie.isNullOrEmpty() || csrf == null || userObj == null) throw ApiException(ApiFailure.Unexpected(r.status))
        session.cookie = cookie
        session.csrf = csrf
        session.user = Decode.user(userObj)
        session.secondFactorAccount = secondFactor
        return LoginOutcome.SignedIn(session.user!!)
    }

    private fun raw(
        method: String,
        path: String,
        body: JsonElement?,
        authed: Boolean,
        extra: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val h = LinkedHashMap<String, String>()
        h["Accept"] = "application/json"
        if (body != null) h["Content-Type"] = "application/json"
        if (authed) {
            session.cookieHeader()?.let { h["Cookie"] = it }
            if (method != "GET" && method != "HEAD") session.csrf?.let { h["X-CSRF-Token"] = it }
        }
        h.putAll(extra)
        val bytes = body?.let { json.encodeToString(JsonElement.serializer(), it).toByteArray(StandardCharsets.UTF_8) }
        val r = try {
            engine.execute(HttpRequest(method, url(path), h, bytes))
        } catch (e: IOException) {
            throw ApiException(ApiFailure.Unreachable(e.javaClass.simpleName + (e.message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(160)}" } ?: "")))
        }
        if (r.status !in 200..299 && !authed) throw ApiException(failureOf(r, path))
        return r
    }

    private fun failureOf(r: HttpResponse, path: String): ApiFailure {
        val code = parseObject(r)?.str("error")
        return ApiErrors.classify(r.status, code, r.header("retry-after"), path)
    }

    private fun expectObject(r: HttpResponse, path: String): JsonObject {
        if (r.status !in 200..299) throw ApiException(failureOf(r, path))
        return parseObject(r) ?: throw ApiException(ApiFailure.Unexpected(r.status))
    }

    private fun parseObject(r: HttpResponse): JsonObject? = try {
        json.parseToJsonElement(String(r.body, StandardCharsets.UTF_8)) as? JsonObject
    } catch (_: Exception) {
        null
    }

    private fun jsonBody(vararg kv: Pair<String, String>): JsonObject = JsonObject(kv.associate { it.first to JsonPrimitive(it.second) })
}

/** Extracts the `pinvr_sid` value from Set-Cookie headers. `Max-Age=0` / empty value = cleared. */
object SetCookie {
    fun sessionToken(headers: List<String>): String? {
        for (h in headers) {
            val first = h.substringBefore(';').trim()
            val name = first.substringBefore('=', "").trim()
            if (name != KeeperApi.COOKIE_NAME) continue
            val value = first.substringAfter('=', "").trim()
            val attrs = h.split(';').drop(1).map { it.trim().lowercase() }
            if (value.isEmpty() || attrs.any { it == "max-age=0" }) return null
            return value
        }
        return null
    }
}
