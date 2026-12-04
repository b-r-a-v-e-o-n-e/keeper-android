package bg.keeper.app.net

import android.content.Context
import okio.buffer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import bg.keeper.app.Keeper
import bg.keeper.app.t
import bg.keeper.core.address.Transport
import bg.keeper.core.api.ApiException
import bg.keeper.core.api.ApiFailure
import bg.keeper.core.api.KeeperApi
import bg.keeper.core.api.LoginOutcome
import bg.keeper.core.api.RememberedCredentials
import bg.keeper.core.connection.ConnectionState
import bg.keeper.core.connection.FailureReason
import bg.keeper.core.device.DeviceProfile
import bg.keeper.core.media.ContentRange
import bg.keeper.core.media.RangeChunkPlanner
import bg.keeper.core.media.StreamBudget
import bg.keeper.core.model.About
import bg.keeper.core.model.Decode
import bg.keeper.core.model.Me
import bg.keeper.transport.ClientFactory
import bg.keeper.transport.OkHttpEngine
import bg.keeper.transport.StackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/** An authenticated connection to one NVR over one transport. */
class Connection(
    val device: DeviceProfile,
    val client: OkHttpClient,
    val api: KeeperApi,
) {
    @Volatile var me: Me? = null
    @Volatile var about: About? = null

    val transport: Transport get() = device.address.transport
    val budget: StreamBudget get() = device.liveLimit?.let { StreamBudget.of(transport, it) } ?: StreamBudget.defaultFor(transport)

    /** Bytes received by [mediaClient] (live + playback + export): the "KB/s" line of the live screen. */
    val mediaRx = java.util.concurrent.atomic.AtomicLong()

    /** Set once a camera snapshot for the device list thumbnail was stored in this session. */
    @Volatile var thumbSaved = false

    /** OkHttp client for media (HLS, recordings, export): adds the session cookie, only for the NVR's own origin. */
    val mediaClient: OkHttpClient = client.newBuilder().addInterceptor { chain ->
        val req = chain.request()
        val sameOrigin = req.url.host.equals(device.address.host, ignoreCase = true) && req.url.port == device.address.port
        val cookie = api.session.cookieHeader()
        chain.proceed(if (sameOrigin && cookie != null) req.newBuilder().header("Cookie", cookie).build() else req)
    }.addNetworkInterceptor { chain ->
        val r = chain.proceed(chain.request())
        val body = r.body ?: return@addNetworkInterceptor r
        r.newBuilder().body(CountingBody(body, mediaRx)).build()
    }.build()

    fun url(path: String) = api.url(path)
}

/** Result of a connect attempt, for the UI. */
sealed class ConnectResult {
    data class Ok(val connection: Connection) : ConnectResult()
    data class NeedCode(val api: KeeperApi, val challenge: String, val device: DeviceProfile, val client: OkHttpClient) : ConnectResult() {
        override fun toString() = "NeedCode(<challenge>)"
    }
    data class Failed(val reason: FailureReason, val detail: String? = null, val retryAfter: Long? = null) : ConnectResult()
}

object Connector {
    val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val active = MutableStateFlow<Connection?>(null)

    private fun hasNetwork(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isMetered(ctx: Context): Boolean = ctx.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false

    /**
     * The "Test connection" / connect flow (master prompt §4.2-4.3). Never retries a login on its own.
     * [password] is cleared by the caller after use.
     */
    suspend fun connect(ctx: Context, device: DeviceProfile, password: CharArray): ConnectResult = withContext(Dispatchers.IO) {
        val tr = device.address.transport
        if (!hasNetwork(ctx)) return@withContext fail(FailureReason.NO_NETWORK)
        state.value = ConnectionState.TransportStarting(tr)
        val timeout = when (tr) {
            Transport.DIRECT -> 1_000L
            Transport.YGGDRASIL -> 60_000L
            Transport.TOR -> 180_000L
        }
        val st = Keeper.stacks.ready(tr, timeout)
        if (st !is StackState.Ready) {
            val reason = if (tr == Transport.TOR) FailureReason.TOR_NOT_READY else FailureReason.YGG_NO_PEERS
            val detail = (st as? StackState.Failed)?.reason
                ?: (st as? StackState.Starting)?.let { s ->
                    if (tr == Transport.TOR) "bootstrap ${s.torBootstrapPercent ?: 0} %" + (Keeper.stacks.tor.bootstrapSummary?.let { " – $it" } ?: "")
                    else "peers ${s.yggPeers ?: 0}"
                }
            return@withContext fail(reason, detail)
        }
        state.value = ConnectionState.TransportReady(tr)
        val client = ClientFactory.forTransport(tr, st.socks)
        val remembered = if (device.rememberPassword) {
            RememberedCredentials { Keeper.secrets.get("pw_${device.id}")?.let { device.username to it } }
        } else null
        val api = KeeperApi(device.address, OkHttpEngine(client), remembered = remembered)
        state.value = ConnectionState.Authenticating
        try {
            try {
                api.setupStatus()
            } catch (e: ApiException) {
                // Right after Tor/Yggdrasil start the first route to the NVR is often not found in time.
                // setup-status is a GET without side effects, so one more try is safe; login is never retried.
                if (tr == Transport.DIRECT || e.failure !is ApiFailure.Unreachable) throw e
                api.setupStatus()
            }
            when (val out = api.login(device.username, password)) {
                is LoginOutcome.SignedIn -> finish(device, client, api)
                is LoginOutcome.NeedSecondFactor -> {
                    state.value = ConnectionState.NeedSecondFactor
                    ConnectResult.NeedCode(api, out.challenge, device, client)
                }
            }
        } catch (e: ApiException) {
            failure(e.failure)
        }
    }

    suspend fun secondFactor(r: ConnectResult.NeedCode, code: String): ConnectResult = withContext(Dispatchers.IO) {
        try {
            r.api.submitSecondFactor(r.challenge, code)
            finish(r.device, r.client, r.api)
        } catch (e: ApiException) {
            failure(e.failure)
        }
    }

    private fun finish(device: DeviceProfile, client: OkHttpClient, api: KeeperApi): ConnectResult {
        val c = Connection(device, client, api)
        c.me = api.me()
        c.about = try {
            Decode.about(api.getObject("/system/about"))
        } catch (_: ApiException) {
            null
        }
        Keeper.devices.upsert(device.copy(lastSeen = System.currentTimeMillis() / 1000, lastVersion = c.about?.version ?: device.lastVersion))
        Keeper.prefs.lastDeviceId = device.id
        active.value = c
        state.value = ConnectionState.Connected(c.me!!.user.username, device.address.transport, device.address.transportEncrypted)
        return ConnectResult.Ok(c)
    }

    private fun failure(f: ApiFailure): ConnectResult = fail(FailureReason.of(f), describe(f), (f as? ApiFailure.RateLimited)?.retryAfterSecs)

    private fun fail(r: FailureReason, detail: String? = null, retry: Long? = null): ConnectResult {
        state.value = ConnectionState.Failed(r, retry)
        return ConnectResult.Failed(r, detail, retry)
    }

    fun disconnect() {
        active.value?.api?.let { api -> Thread { api.logout() }.start() }
        active.value = null
        state.value = ConnectionState.Disconnected
        if (!Keeper.prefs.keepTransportInBackground) Keeper.stacks.stopRemote()
    }
}

/** Human text for any API failure (BG/EN). */
fun describe(f: ApiFailure): String = when (f) {
    is ApiFailure.Unreachable -> t("NVR-ът не отговаря", "The NVR does not answer") + " (${f.reason})"
    ApiFailure.SessionExpired -> t("Сесията изтече – влезте отново", "Session expired - sign in again")
    ApiFailure.InvalidCredentials -> t("Грешно потребителско име или парола", "Wrong user name or password")
    ApiFailure.InvalidSecondFactorCode -> t("Грешен или изтекъл код", "Wrong or expired code")
    is ApiFailure.SecondFactorRequired -> t("Нужен е код за двуфакторна защита", "A two-factor code is needed")
    ApiFailure.CsrfRejected -> t("Отказано (CSRF)", "Refused (CSRF)")
    ApiFailure.NetworkDenied -> t("NVR-ът не позволява тази мрежа за вашата роля", "The NVR does not allow this network for your role")
    ApiFailure.Forbidden -> t("Нямате права за това", "You are not allowed to do this")
    ApiFailure.NoCameraAccess -> t("Нямате достъп до тази камера", "No access to this camera")
    is ApiFailure.Refused -> refusedText(f.code)
    is ApiFailure.RateLimited -> t("Блокиран вход заради неуспешни опити", "Sign-in blocked after failed attempts") +
        (f.retryAfterSecs?.let { t(" – опитайте след ${(it + 59) / 60} мин", " - try again in ${(it + 59) / 60} min") } ?: "")
    ApiFailure.ExportBusy -> t("Вече вървят 2 експорта – опитайте след малко", "Two exports already running - try again shortly")
    is ApiFailure.NotFound -> t("Не е намерено", "Not found") + " (${f.code})"
    is ApiFailure.Conflict -> conflictText(f.code)
    is ApiFailure.Invalid -> t("Невалидни данни", "Invalid input") + " (${f.code})"
    is ApiFailure.ServerError -> t("Грешка в NVR-а", "NVR error") + " (${f.status}${f.code?.let { " $it" } ?: ""})"
    is ApiFailure.Unexpected -> t("Неочакван отговор – това KEEPER NVR ли е?", "Unexpected answer - is this a KEEPER NVR?") + " (HTTP ${f.status})"
}

private fun refusedText(code: String) = when (code) {
    "wrong_password" -> t("Грешна парола", "Wrong password")
    "bad_setup_token" -> t("Грешен setup токен", "Wrong setup token")
    "wrong_passphrase" -> t("Грешна парола на архива", "Wrong backup passphrase")
    else -> t("Отказано", "Refused") + " ($code)"
}

private fun conflictText(code: String) = when (code) {
    "username_taken" -> t("Името е заето", "User name taken")
    "last_admin" -> t("Не може да се премахне последният администратор", "Cannot remove the last administrator")
    "change_pending" -> t("Вече има чакаща мрежова промяна", "A network change is already pending")
    else -> t("Конфликт", "Conflict") + " ($code)"
}

fun ApiException.text() = describe(failure)

// ------------------------------------------------------------------------------------------- recordings DataSource

/**
 * Media3 DataSource for `/cameras/{id}/recordings/file`. The NVR answers at most 32 MiB per request (206 even
 * without a Range header), so this source always sends an explicit Range, follows Content-Range and transparently
 * fetches the next chunk when one ends before the file does (docs/api-contract.md §6.3).
 */
@UnstableApi
class RangeDataSource(private val client: OkHttpClient) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var response: Response? = null
    private var stream: InputStream? = null
    private var position = 0L
    private var end = 0L // exclusive
    private var opened = false

    class Factory(private val client: OkHttpClient) : DataSource.Factory {
        override fun createDataSource(): DataSource = RangeDataSource(client)
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        position = dataSpec.position
        val first = fetch(position, if (dataSpec.length == C.LENGTH_UNSET.toLong()) null else dataSpec.length)
        val total = first
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.position + dataSpec.length else total
        opened = true
        transferStarted(dataSpec)
        return end - position
    }

    /** Opens a response at [pos]; returns the total file size. */
    private fun fetch(pos: Long, remaining: Long?): Long {
        closeResponse()
        val req = Request.Builder().url(uri.toString()).header("Range", RangeChunkPlanner.rangeHeader(pos, remaining)).build()
        val r = client.newCall(req).execute()
        when (r.code) {
            200 -> {
                if (pos != 0L) {
                    r.close(); throw IOException("server ignored Range")
                }
                response = r
                stream = r.body.byteStream()
                return r.body.contentLength().takeIf { it >= 0 } ?: throw IOException("no length")
            }
            206 -> {
                val cr = ContentRange.parse(r.header("Content-Range")) ?: run { r.close(); throw IOException("206 without Content-Range") }
                if (cr.first != pos) {
                    r.close(); throw IOException("unexpected range")
                }
                response = r
                stream = r.body.byteStream()
                return cr.total ?: throw IOException("unknown total size")
            }
            else -> {
                r.close()
                throw IOException("HTTP ${r.code}")
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        var n = stream?.read(buffer, offset, minOf(length.toLong(), end - position).toInt()) ?: -1
        if (n < 0) {
            // this chunk ended before the file: ask for the next one
            fetch(position, end - position)
            n = stream?.read(buffer, offset, minOf(length.toLong(), end - position).toInt()) ?: -1
            if (n < 0) throw IOException("premature end of recording")
        }
        position += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closeResponse()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeResponse() {
        try {
            stream?.close()
        } catch (_: IOException) {
        }
        response?.close()
        stream = null
        response = null
    }
}


/** Passes a response body through unchanged while counting the bytes read. */
private class CountingBody(private val inner: okhttp3.ResponseBody, private val counter: java.util.concurrent.atomic.AtomicLong) : okhttp3.ResponseBody() {
    private val counted: okio.BufferedSource by lazy {
        val src = object : okio.ForwardingSource(inner.source()) {
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n > 0) counter.addAndGet(n)
                return n
            }
        }
        src.buffer()
    }

    override fun contentType() = inner.contentType()
    override fun contentLength() = inner.contentLength()
    override fun source(): okio.BufferedSource = counted
}

/** Last camera frame of each NVR, kept in the app cache for the device list (never leaves the phone). */
object Thumbs {
    fun file(ctx: Context, deviceId: String) = java.io.File(ctx.cacheDir, "thumb_$deviceId.jpg")

    fun save(ctx: Context, deviceId: String, jpeg: ByteArray) {
        val f = file(ctx, deviceId)
        val tmp = java.io.File(f.path + ".tmp")
        tmp.writeBytes(jpeg)
        tmp.renameTo(f)
    }

    fun remove(ctx: Context, deviceId: String) {
        file(ctx, deviceId).delete()
    }
}
