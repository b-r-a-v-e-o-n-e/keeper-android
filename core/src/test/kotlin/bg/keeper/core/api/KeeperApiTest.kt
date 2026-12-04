package bg.keeper.core.api

import bg.keeper.core.address.AddressParseResult
import bg.keeper.core.address.NvrAddressParser
import bg.keeper.core.http.HttpEngine
import bg.keeper.core.http.HttpRequest
import bg.keeper.core.http.HttpResponse
import bg.keeper.core.model.Role
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Scripted fake NVR: answers are taken in order; every request is recorded for assertions. */
private class FakeEngine(vararg answers: HttpResponse) : HttpEngine {
    val queue = ArrayDeque(answers.toList())
    val seen = ArrayList<HttpRequest>()
    override fun execute(request: HttpRequest): HttpResponse {
        seen += request
        return queue.removeFirstOrNull() ?: error("unexpected request ${request.method} ${request.url}")
    }
}

private fun resp(status: Int, body: String, vararg headers: Pair<String, String>) =
    HttpResponse(status, headers.groupBy({ it.first }, { it.second }), body.toByteArray())

private const val USER = """{"id":1,"username":"admin","role":"admin","disabled":false,"theme":"auto","language":"bg","created_at":1}"""
private fun loginOk(token: String = "tok1", csrf: String = "c1") =
    resp(200, """{"user":$USER,"csrf":"$csrf"}""", "Set-Cookie" to "pinvr_sid=$token; Path=/; HttpOnly; SameSite=Strict; Max-Age=43200")

class KeeperApiTest {
    private val addr = (NvrAddressParser.parse("http://192.168.1.20:17080", true) as AddressParseResult.Ok).address

    private fun failureOf(block: () -> Unit): ApiFailure {
        try {
            block(); fail("expected ApiException")
        } catch (e: ApiException) {
            return e.failure
        }
        error("unreachable")
    }

    @Test fun loginStoresCookieAndCsrfAndNeverSendsOrigin() {
        val e = FakeEngine(loginOk(), resp(200, """{"ok":true,"saved":true}"""))
        val api = KeeperApi(addr, e)
        val out = api.login("admin", "admin-password-1".toCharArray())
        assertTrue(out is LoginOutcome.SignedIn)
        assertEquals(Role.ADMIN, api.session.user!!.role)
        api.send("PATCH", "/me/preferences", JsonObject(mapOf("theme" to JsonPrimitive("dark"), "language" to JsonPrimitive("bg"))))
        val r = e.seen[1]
        assertEquals("http://192.168.1.20:17080/api/v1/me/preferences", r.url)
        assertEquals("pinvr_sid=tok1", r.headers["Cookie"])
        assertEquals("c1", r.headers["X-CSRF-Token"])
        assertTrue(e.seen.none { req -> req.headers.keys.any { it.equals("Origin", true) } })
        assertFalse("login must not carry a cookie", e.seen[0].headers.containsKey("Cookie"))
    }

    @Test fun getDoesNotSendCsrf() {
        val e = FakeEngine(loginOk(), resp(200, """{"cameras":[]}"""))
        val api = KeeperApi(addr, e)
        api.login("admin", "x".toCharArray())
        api.getObject("/cameras")
        assertNull(e.seen[1].headers["X-CSRF-Token"])
    }

    @Test fun secondFactorFlow() {
        val e = FakeEngine(
            resp(200, """{"need_2fa":true,"challenge":"ch"}"""),
            resp(401, """{"error":"invalid_code"}"""),
            loginOk("tok2"),
        )
        val api = KeeperApi(addr, e)
        val out = api.login("viewer1", "pw".toCharArray()) as LoginOutcome.NeedSecondFactor
        assertFalse(api.session.isSignedIn)
        assertEquals(ApiFailure.InvalidSecondFactorCode, failureOf { api.submitSecondFactor(out.challenge, "000000") })
        api.submitSecondFactor(out.challenge, "123456")
        assertEquals("pinvr_sid=tok2", api.session.cookieHeader())
        assertTrue(api.session.secondFactorAccount)
        assertFalse(out.toString().contains("ch\""))
    }

    @Test fun wrongPasswordAndBanAreNeverRetried() {
        val e = FakeEngine(
            resp(401, """{"error":"invalid_credentials"}"""),
            resp(429, """{"error":"rate_limited"}""", "Retry-After" to "899"),
        )
        val api = KeeperApi(addr, e)
        assertEquals(ApiFailure.InvalidCredentials, failureOf { api.login("a", "b".toCharArray()) })
        assertEquals(ApiFailure.RateLimited(899), failureOf { api.login("a", "b".toCharArray()) })
        assertEquals(2, e.seen.size)
    }

    @Test fun csrfRejectionRefreshesTokenAndRetriesOnce() {
        val e = FakeEngine(
            loginOk(csrf = "old"),
            resp(403, """{"error":"csrf"}"""),
            resp(200, """{"user":$USER,"csrf":"new","two_factor":false}"""),
            resp(200, """{"ok":true}"""),
        )
        val api = KeeperApi(addr, e)
        api.login("admin", "x".toCharArray())
        api.send("POST", "/system/time/sync", null)
        assertEquals("new", e.seen[3].headers["X-CSRF-Token"])
        assertEquals(4, e.seen.size)
    }

    @Test fun expiredSessionWithoutRememberedPasswordGoesToLogin() {
        val e = FakeEngine(loginOk(), resp(401, """{"error":"unauthorized"}"""))
        val api = KeeperApi(addr, e)
        api.login("admin", "x".toCharArray())
        assertEquals(ApiFailure.SessionExpired, failureOf { api.getObject("/cameras") })
        assertFalse(api.session.isSignedIn)
        assertEquals(2, e.seen.size)
    }

    @Test fun expiredSessionWithRememberedPasswordReloginsOnce() {
        val e = FakeEngine(
            loginOk("t1"),
            resp(401, """{"error":"unauthorized"}"""),
            loginOk("t2"),
            resp(200, """{"cameras":[]}"""),
        )
        val pw = "admin-password-1".toCharArray()
        val api = KeeperApi(addr, e, remembered = { "admin" to pw.copyOf() })
        api.login("admin", pw.copyOf())
        api.getObject("/cameras")
        assertEquals("pinvr_sid=t2", e.seen[3].headers["Cookie"])
    }

    @Test fun twoFactorAccountsAreNeverReloggedSilently() {
        val e = FakeEngine(
            resp(200, """{"need_2fa":true,"challenge":"ch"}"""),
            loginOk("t1"),
            resp(401, """{"error":"unauthorized"}"""),
        )
        val api = KeeperApi(addr, e, remembered = { "viewer1" to "pw".toCharArray() })
        api.login("viewer1", "pw".toCharArray())
        api.submitSecondFactor("ch", "123456")
        assertEquals(ApiFailure.SessionExpired, failureOf { api.getObject("/cameras") })
        assertEquals(3, e.seen.size)
    }

    @Test fun mapsTransportFailuresAndForeignServers() {
        val api = KeeperApi(addr, { throw IOException("boom") })
        assertEquals(ApiFailure.Unreachable("IOException: boom"), failureOf { api.setupStatus() })
        val html = KeeperApi(addr, FakeEngine(resp(200, "<html>router login</html>")))
        assertEquals(ApiFailure.Unexpected(200), failureOf { html.setupStatus() })
    }

    @Test fun logoutClearsLocalSessionEvenWhenOffline() {
        var calls = 0
        val api = KeeperApi(addr, { calls++; if (calls == 1) loginOk() else throw IOException("offline") })
        api.login("admin", "x".toCharArray())
        api.logout()
        assertFalse(api.session.isSignedIn)
    }

    @Test fun setCookieParsing() {
        assertEquals("abc", SetCookie.sessionToken(listOf("pinvr_sid=abc; Path=/; HttpOnly")))
        assertNull(SetCookie.sessionToken(listOf("pinvr_sid=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0")))
        assertNull(SetCookie.sessionToken(listOf("other=1")))
        assertNull(SetCookie.sessionToken(listOf("pinvr_sid=abc; Max-Age=0")))
    }

    @Test fun queryEncoding() {
        assertEquals("?path=cam%2F2026%2F12%2F03%2F18%2Fa.mp4&date=2026-12-03", KeeperApi.query("path" to "cam/2026/12/03/18/a.mp4", "date" to "2026-12-03"))
    }

    @Test fun toStringsLeakNothing() {
        val api = KeeperApi(addr, FakeEngine(loginOk("secret-token", "secret-csrf")))
        api.login("admin", "x".toCharArray())
        assertFalse(api.session.toString().contains("secret"))
        assertFalse(HttpRequest("POST", "http://h/api/v1/x?path=a", mapOf("Cookie" to "pinvr_sid=secret")).toString().contains("secret"))
        assertFalse(HttpRequest("GET", "http://h/api/v1/x?path=a").toString().contains("path=a"))
    }
}

class ApiErrorsTest {
    @Test fun classification() {
        assertEquals(ApiFailure.SessionExpired, ApiErrors.classify(401, "unauthorized", null, "/cameras"))
        assertEquals(ApiFailure.InvalidCredentials, ApiErrors.classify(401, "invalid_credentials", null, "/auth/login"))
        assertEquals(ApiFailure.InvalidSecondFactorCode, ApiErrors.classify(401, "invalid_code", null, "/auth/2fa"))
        assertEquals(ApiFailure.InvalidSecondFactorCode, ApiErrors.classify(400, "invalid_code", null, "/me/2fa/enable"))
        assertEquals(ApiFailure.NetworkDenied, ApiErrors.classify(403, "network_denied", null, "/auth/me"))
        assertEquals(ApiFailure.CsrfRejected, ApiErrors.classify(403, "csrf", null, "/x"))
        assertEquals(ApiFailure.NoCameraAccess, ApiErrors.classify(403, "no_access", null, "/cameras/a/snapshot"))
        assertEquals(ApiFailure.Refused("wrong_password"), ApiErrors.classify(403, "wrong_password", null, "/me/password"))
        assertEquals(ApiFailure.RateLimited(899), ApiErrors.classify(429, "rate_limited", "899", "/auth/login"))
        assertEquals(ApiFailure.ExportBusy, ApiErrors.classify(429, "export_busy", null, "/cameras/a/export"))
        assertEquals(ApiFailure.RateLimited(null), ApiErrors.classify(429, null, "Wed, 21 Oct 2015 07:28:00 GMT", "/x"))
        assertEquals(ApiFailure.NotFound("no_address"), ApiErrors.classify(404, "no_address", null, "/network/qr"))
        assertEquals(ApiFailure.Conflict("last_admin"), ApiErrors.classify(409, "last_admin", null, "/users/1"))
        assertEquals(ApiFailure.Invalid("url_has_credentials"), ApiErrors.classify(400, "url_has_credentials", null, "/cameras"))
        assertEquals(ApiFailure.ServerError(502, "no_frame"), ApiErrors.classify(502, "no_frame", null, "/cameras/a/snapshot"))
        assertEquals(ApiFailure.Unexpected(302), ApiErrors.classify(302, null, null, "/x"))
    }

    @Test fun retryAfterBounds() {
        assertEquals(0L, ApiErrors.parseRetryAfter("0"))
        assertNull(ApiErrors.parseRetryAfter("-5"))
        assertNull(ApiErrors.parseRetryAfter("99999999999"))
        assertNull(ApiErrors.parseRetryAfter(null))
    }
}
