package bg.keeper.app.net

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import bg.keeper.app.Keeper
import bg.keeper.app.MainActivity
import bg.keeper.app.R
import bg.keeper.app.t
import bg.keeper.core.address.Transport
import bg.keeper.core.net.TorBootstrap
import bg.keeper.transport.DirectStack
import bg.keeper.transport.NetworkStack
import bg.keeper.transport.StackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.torproject.jni.TorService
import java.io.File
import java.net.InetSocketAddress

/** Owns the embedded network stacks and keeps the foreground service alive while Tor or Yggdrasil runs. */
class StackManager(private val ctx: Context) {
    val direct = DirectStack()
    val tor = TorStack(ctx)
    val ygg = YggStack(ctx)

    fun of(t: Transport): NetworkStack = when (t) {
        Transport.DIRECT -> direct
        Transport.TOR -> tor
        Transport.YGGDRASIL -> ygg
    }

    /** Starts the stack if needed and waits until it is usable. Returns the final state (Ready or Failed/Starting on timeout). */
    suspend fun ready(t: Transport, timeoutMs: Long): StackState {
        val s = of(t)
        if (t != Transport.DIRECT) {
            NetService.start(ctx)
            if (s.state.value is StackState.Failed) s.stop() // a failed stack is retried from scratch
            s.start()
        }
        return withTimeoutOrNull(timeoutMs) {
            s.state.first { it is StackState.Ready || it is StackState.Failed }
        } ?: s.state.value
    }

    /** Stops Tor and Yggdrasil (user leaves remote access, or app goes to background without "keep in background"). */
    fun stopRemote() {
        tor.stop()
        ygg.stop()
        NetService.stop(ctx)
    }

    val anyRemoteRunning: Boolean
        get() = tor.state.value !is StackState.Stopped || ygg.state.value !is StackState.Stopped
}

// ------------------------------------------------------------------------------------------------------------ Tor

/**
 * Tor via Guardian Project tor-android (TorService, libtor.so). We write our own torrc so that the SOCKS listener is
 * on 127.0.0.1 with a random port; Tor resolves .onion itself (the hostname is passed unresolved through SOCKS5).
 * "Ready" = SOCKS port known AND bootstrap 100 %. That still says nothing about the NVR - only a successful
 * authenticated API answer makes the UI say "Connected".
 */
class TorStack(private val ctx: Context) : NetworkStack {
    override val transport = Transport.TOR
    private val _state = MutableStateFlow<StackState>(StackState.Stopped)
    override val state: StateFlow<StackState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var service: TorService? = null
    private var connection: ServiceConnection? = null
    private var poller: Job? = null
    private var receiverRegistered = false
    @Volatile var lastStatus: String = "OFF"
        private set
    @Volatile var bootstrapSummary: String? = null
        private set
    @Volatile private var lastError: String? = null
    @Volatile private var eventsHooked = false

    /** Tor's own NOTICE/WARN/ERR lines plus status changes (SafeLogging on: no addresses). Shown on the transport screen. */
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private fun log(line: String) {
        val stamp = java.time.LocalTime.now().withNano(0)
        _log.update { (it + "$stamp $line").takeLast(80) }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                TorService.ACTION_STATUS -> {
                    val st = intent.getStringExtra(TorService.EXTRA_STATUS) ?: return
                    if (st != lastStatus) log("status $st")
                    lastStatus = st
                }
                TorService.ACTION_ERROR -> {
                    val e = intent.getStringExtra(Intent.EXTRA_TEXT) ?: "?"
                    lastError = e
                    log("ERROR $e")
                }
            }
        }
    }

    @Synchronized
    override fun start() {
        if (connection != null) return
        writeTorrc()
        lastError = null
        eventsHooked = false
        lastStatus = "OFF"
        log("start")
        _state.value = StackState.Starting(torBootstrapPercent = 0)
        val filter = IntentFilter(TorService.ACTION_STATUS).apply { addAction(TorService.ACTION_ERROR) }
        ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                service = (binder as TorService.LocalBinder).service
                log("service bound")
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service = null
                log("service disconnected")
            }
        }
        connection = conn
        ctx.bindService(Intent(ctx, TorService::class.java), conn, Context.BIND_AUTO_CREATE)
        poller = scope.launch {
            val started = System.currentTimeMillis()
            while (isActive) {
                val s = service
                val port = s?.socksPort ?: -1
                val control = s?.torControlConnection
                if (control != null && !eventsHooked) {
                    eventsHooked = true
                    try {
                        control.addRawEventListener { keyword, data ->
                            if (keyword != "CIRC") log("$keyword $data")
                        }
                        // CIRC stays subscribed: TorService uses it to announce STATUS_ON.
                        control.setEvents(listOf("CIRC", "NOTICE", "WARN", "ERR"))
                    } catch (e: Exception) {
                        log("events: ${e.message}")
                    }
                }
                val phase = try {
                    control?.getInfo("status/bootstrap-phase")
                } catch (_: Exception) {
                    null
                }
                val pct = TorBootstrap.progress(phase)
                val summary = TorBootstrap.summary(phase)
                if (summary != null && summary != bootstrapSummary) log("bootstrap ${pct ?: "?"} % $summary")
                bootstrapSummary = summary
                val stopped = lastStatus == "STOPPING" || (lastError != null && pct != 100)
                _state.value = if (stopped) {
                    StackState.Failed(t("Tor спря", "Tor stopped") + (lastError?.let { ": $it" } ?: ""))
                } else if (port > 0 && pct == 100) {
                    StackState.Ready(InetSocketAddress("127.0.0.1", port))
                } else if (System.currentTimeMillis() - started > 180_000 && pct != 100) {
                    StackState.Failed(t("Tor не успя да се свърже за 3 минути", "Tor did not bootstrap within 3 minutes") + (bootstrapSummary?.let { " ($it)" } ?: ""))
                } else {
                    StackState.Starting(torBootstrapPercent = pct ?: 0)
                }
                delay(if (_state.value is StackState.Ready) 5_000 else 1_000)
            }
        }
    }

    @Synchronized
    override fun stop() {
        poller?.cancel()
        poller = null
        connection?.let {
            try {
                ctx.unbindService(it)
            } catch (_: IllegalArgumentException) {
            }
        }
        connection = null
        service = null
        if (receiverRegistered) {
            try {
                ctx.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
            receiverRegistered = false
        }
        _state.value = StackState.Stopped
    }

    /** New circuits (master prompt §5.1 "Нова идентичност"). */
    fun newIdentity(): Boolean = try {
        service?.torControlConnection?.signal("NEWNYM")
        true
    } catch (_: Exception) {
        false
    }

    private fun writeTorrc() {
        // Same directory TorService uses (context.getDir(TorService.class.getSimpleName())): its torrc overrides torrc-defaults.
        val dir = ctx.getDir("TorService", Context.MODE_PRIVATE)
        File(dir, "torrc").writeText(
            """
            SocksPort 127.0.0.1:auto ExtendedErrors
            HTTPTunnelPort 0
            AvoidDiskWrites 1
            SafeLogging 1
            ClientOnly 1
            """.trimIndent() + "\n",
        )
    }
}

// ------------------------------------------------------------------------------------------------------ Yggdrasil

/**
 * Embedded Yggdrasil node (Go, yggmobile AAR): userspace netstack + loopback SOCKS5, no TUN, no VpnService.
 * Ready = SOCKS port open AND at least one peer up (without peers nothing is reachable).
 */
class YggStack(private val ctx: Context) : NetworkStack {
    override val transport = Transport.YGGDRASIL
    private val _state = MutableStateFlow<StackState>(StackState.Stopped)
    override val state: StateFlow<StackState> = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var node: yggmobile.Node? = null
    private var poller: Job? = null

    val ownAddress: String? get() = node?.address()?.takeIf { it.isNotEmpty() }
    val peersJson: String get() = node?.peersJSON() ?: "[]"

    @Synchronized
    override fun start() {
        if (node != null) return
        val peers = Keeper.prefs.yggPeers
        if (peers.isEmpty()) {
            _state.value = StackState.Failed(t("Няма Yggdrasil peers: добавете поне един в „Tor и Yggdrasil на телефона“ (бутон в Устройства)", "No Yggdrasil peers: add at least one in \"Tor and Yggdrasil on this phone\" (button on Devices)"))
            return
        }
        _state.value = StackState.Starting(yggPeers = 0)
        val key = Keeper.secrets.get("ygg_key")?.let { String(it) } ?: yggmobile.Yggmobile.generatePrivateKey().also {
            Keeper.secrets.put("ygg_key", it.toCharArray())
        }
        val n = yggmobile.Node()
        try {
            n.start(key, kotlinx.serialization.json.JsonArray(peers.map { kotlinx.serialization.json.JsonPrimitive(it) }).toString())
        } catch (e: Exception) {
            _state.value = StackState.Failed("Yggdrasil: ${e.message}")
            return
        }
        node = n
        poller = scope.launch {
            val started = System.currentTimeMillis()
            while (isActive) {
                val up = n.activePeers().toInt()
                val port = n.socksPort().toInt()
                _state.value = when {
                    port > 0 && up > 0 -> StackState.Ready(InetSocketAddress("127.0.0.1", port))
                    System.currentTimeMillis() - started > 60_000 -> StackState.Failed(t("Нито един Yggdrasil peer не отговаря", "No Yggdrasil peer is reachable"))
                    else -> StackState.Starting(yggPeers = up)
                }
                delay(if (_state.value is StackState.Ready) 5_000 else 1_000)
            }
        }
    }

    @Synchronized
    override fun stop() {
        poller?.cancel()
        poller = null
        node?.stop()
        node = null
        _state.value = StackState.Stopped
    }

    /** Throws the old key away: the phone gets a new Yggdrasil address (master prompt §5.2 "ротация"). */
    fun rotateKey() {
        stop()
        Keeper.secrets.remove("ygg_key")
    }
}

// ------------------------------------------------------------------------------------------------- foreground service

/** Keeps the process alive while an embedded stack runs; the notification offers "Stop". */
class NetService : Service() {
    companion object {
        private const val ACTION_STOP = "bg.keeper.STOP_NET"

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, NetService::class.java))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, NetService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("InlinedApi")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Keeper.stacks.tor.stop()
            Keeper.stacks.ygg.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NetService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, Keeper.CH_NET)
            .setSmallIcon(R.drawable.ic_keeper)
            .setContentTitle("KEEPER")
            .setContentText(t("Tor / Yggdrasil е активен", "Tor / Yggdrasil is running"))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, t("Спри", "Stop"), stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        return START_NOT_STICKY
    }
}
