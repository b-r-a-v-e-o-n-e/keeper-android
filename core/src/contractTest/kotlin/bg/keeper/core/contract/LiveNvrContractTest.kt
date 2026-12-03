package bg.keeper.core.contract

import bg.keeper.core.address.AddressParseResult
import bg.keeper.core.address.NvrAddressParser
import bg.keeper.core.api.ApiException
import bg.keeper.core.api.ApiFailure
import bg.keeper.core.api.KeeperApi
import bg.keeper.core.api.LoginOutcome
import bg.keeper.core.http.HttpEngine
import bg.keeper.core.http.HttpRequest
import bg.keeper.core.http.HttpResponse
import bg.keeper.core.media.ContentRange
import bg.keeper.core.media.RangeChunkPlanner
import bg.keeper.core.model.Decode
import bg.keeper.core.playback.DayMapping
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration
import java.time.Instant

/** java.net.http engine for the JVM contract tests. Same rules as the Android engine: no Origin, no cookie store. */
class JdkEngine : HttpEngine {
    private val client = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    override fun execute(request: HttpRequest): HttpResponse {
        val b = java.net.http.HttpRequest.newBuilder(URI.create(request.url)).timeout(Duration.ofSeconds(60))
        request.headers.forEach { (k, v) -> b.header(k, v) }
        b.method(request.method, request.body?.let { java.net.http.HttpRequest.BodyPublishers.ofByteArray(it) }
            ?: java.net.http.HttpRequest.BodyPublishers.noBody())
        val r = try {
            client.send(b.build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray())
        } catch (e: InterruptedException) {
            throw java.io.IOException(e)
        }
        return HttpResponse(r.statusCode(), r.headers().map(), r.body())
    }
}

/**
 * Runs against a live pinvr v0.6 (see scripts/contract-test.sh, which starts pinvr + camsim and creates the fixtures).
 * Env: KEEPER_NVR_URL, KEEPER_ADMIN_USER, KEEPER_ADMIN_PASS, KEEPER_CAMERA_ID (H.264, recording), KEEPER_BIG_SEGMENT_PATH (optional, > 32 MiB).
 * Skipped (not failed) when KEEPER_NVR_URL is unset.
 */
class LiveNvrContractTest {
    private val env = System.getenv()
    private val url = env["KEEPER_NVR_URL"]

    private fun api(): KeeperApi {
        assumeTrue("KEEPER_NVR_URL not set", url != null)
        val addr = (NvrAddressParser.parse(url!!, fromQr = true) as AddressParseResult.Ok).address
        return KeeperApi(addr, JdkEngine())
    }

    private fun signedIn(): KeeperApi = api().also {
        val out = it.login(env.getValue("KEEPER_ADMIN_USER"), env.getValue("KEEPER_ADMIN_PASS").toCharArray())
        assertTrue(out is LoginOutcome.SignedIn)
    }

    @Test fun setupStatusIsPublic() {
        assertTrue(api().setupStatus().initialized)
    }

    @Test fun loginMeCsrfAndLogout() {
        val api = signedIn()
        val me = api.me()
        assertEquals(env["KEEPER_ADMIN_USER"], me.user.username)
        val r = api.send("PATCH", "/me/preferences", JsonObject(mapOf("theme" to JsonPrimitive("dark"), "language" to JsonPrimitive("bg"))))
        assertEquals(JsonPrimitive(true), r["ok"])
        val cookie = api.session.cookieHeader()!!
        api.logout()
        // the old cookie is dead on the server
        val raw = JdkEngine().execute(HttpRequest("GET", api.url("/auth/me"), mapOf("Cookie" to cookie)))
        assertEquals(401, raw.status)
    }

    @Test fun aboutAndNetworkStatusDecode() {
        val api = signedIn()
        val about = Decode.about(api.getObject("/system/about"))
        assertEquals("0.6.0", about.version)
        val net = Decode.networkStatus(api.getObject("/network/status"))
        assertEquals(17080, net.port)
        try {
            api.getBytes("/network/qr?target=tor")
        } catch (e: ApiException) {
            assertEquals(ApiFailure.NotFound("no_address"), e.failure) // Tor not running in the test NVR
        }
    }

    @Test fun camerasRecordingsAndChunkedDownload() {
        val api = signedIn()
        val camId = env["KEEPER_CAMERA_ID"]
        assumeTrue("KEEPER_CAMERA_ID not set", camId != null)
        val cams = Decode.cameras(api.getObject("/cameras"))
        val cam = cams.single { it.id == camId }
        assertTrue(cam.access)
        assertNotNull(cam.status)

        val now = Instant.now().epochSecond
        val days = DayMapping.utcDaysToQuery(now - 3600, now)
        val lists = days.map { d -> Decode.segments(api.getObject("/cameras/$camId/recordings" + KeeperApi.query("date" to d))) }
        val segs = DayMapping.mergeForWindow(lists, now - 3600, now + 60)
        assertTrue("recordings expected", segs.isNotEmpty())

        val seg = segs.first()
        val got = downloadChunked(api, camId!!, seg.path)
        assertEquals(seg.size, got)

        env["KEEPER_BIG_SEGMENT_PATH"]?.let { big ->
            val first = api.getBytes("/cameras/$camId/recordings/file" + KeeperApi.query("path" to big),
                mapOf("Range" to RangeChunkPlanner.rangeHeader(0, null)))
            assertEquals(206, first.status)
            val cr = ContentRange.parse(first.header("content-range"))!!
            assertEquals(RangeChunkPlanner.MAX_CHUNK, cr.length)
            assertEquals(cr.total, downloadChunked(api, camId, big))
        }

        val plan = Decode.exportPlan(api.getObject("/cameras/$camId/export/plan" + KeeperApi.query("from" to seg.start, "to" to seg.end)))
        assertEquals(1, plan.segments)
        assertEquals(86_400L, plan.maxSpanSecs)
    }

    @Test fun badCsrfIsRepairedTransparently() {
        val api = signedIn()
        val good = api.session.csrf
        val f = api.session.javaClass.getDeclaredField("csrf").apply { isAccessible = true }
        f.set(api.session, "wrong")
        api.send("PATCH", "/me/preferences", JsonObject(mapOf("theme" to JsonPrimitive("auto"), "language" to JsonPrimitive("bg"))))
        assertEquals(good, api.session.csrf)
    }

    @Test fun noOriginHeaderIsSentSoPostsPass() {
        val api = signedIn()
        val e = JdkEngine()
        val evil = e.execute(HttpRequest("PATCH", api.url("/me/preferences"), mapOf(
            "Cookie" to api.session.cookieHeader()!!, "X-CSRF-Token" to api.session.csrf!!, "Origin" to "http://evil.example",
            "Content-Type" to "application/json"), """{"theme":"auto","language":"bg"}""".toByteArray()))
        assertEquals(403, evil.status)
        assertFalse(String(evil.body).isEmpty())
    }

    private fun downloadChunked(api: KeeperApi, camId: String, path: String): Long {
        var pos = 0L
        var total: Long? = null
        var received = 0L
        while (true) {
            val r = api.getBytes("/cameras/$camId/recordings/file" + KeeperApi.query("path" to path),
                mapOf("Range" to RangeChunkPlanner.rangeHeader(pos, null)))
            received += r.body.size
            if (r.status == 200) return received // whole small file
            val cr = ContentRange.parse(r.header("content-range")) ?: error("206 without Content-Range")
            total = cr.total
            pos = RangeChunkPlanner.next(cr, total) ?: return received
        }
    }
}
