package bg.keeper.app.devices

import androidx.activity.compose.BackHandler
import bg.keeper.app.settings.TransportScreen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import bg.keeper.app.admin.NvrSettingsScreen
import bg.keeper.app.live.DeviceLiveScreen
import bg.keeper.app.net.Thumbs
import bg.keeper.app.ui.KI
import bg.keeper.app.ui.KIcon
import bg.keeper.app.ui.KTopBar
import bg.keeper.app.ui.StatusPill
import bg.keeper.app.ui.theme.LocalKeeper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bg.keeper.app.Keeper
import bg.keeper.app.LocalNav
import bg.keeper.app.net.ConnectResult
import bg.keeper.app.net.Connector
import bg.keeper.app.settings.AppSettingsScreen
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.Confirm
import bg.keeper.app.ui.ErrorText
import bg.keeper.app.ui.Field
import bg.keeper.app.ui.InfoText
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.SwitchRow
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.address.AddressParseResult
import bg.keeper.core.address.NvrAddressParser
import bg.keeper.core.address.Transport
import bg.keeper.core.api.ApiException
import bg.keeper.core.api.KeeperApi
import bg.keeper.core.connection.ConnectionState
import bg.keeper.core.connection.FailureReason
import bg.keeper.core.device.DeviceProfile
import bg.keeper.transport.ClientFactory
import bg.keeper.transport.OkHttpEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

fun transportLabel(t: Transport) = when (t) {
    Transport.DIRECT -> "LAN / Internet"
    Transport.TOR -> "Tor"
    Transport.YGGDRASIL -> "Yggdrasil"
}

fun reasonText(r: FailureReason) = when (r) {
    FailureReason.NO_NETWORK -> t("Телефонът няма мрежа", "The phone has no network")
    FailureReason.TOR_NOT_READY -> t("Tor не е готов", "Tor is not ready")
    FailureReason.YGG_NO_PEERS -> t("Yggdrasil няма свързани peers", "Yggdrasil has no connected peers")
    FailureReason.UNREACHABLE -> t("Адресът не отговаря", "The address does not answer")
    FailureReason.NOT_A_KEEPER_NVR -> t("Отговаря, но не като KEEPER NVR", "Something answers, but not a KEEPER NVR")
    FailureReason.WRONG_CREDENTIALS -> t("Грешни потребител/парола", "Wrong user/password")
    FailureReason.WRONG_SECOND_FACTOR -> t("Грешен 2FA код", "Wrong 2FA code")
    FailureReason.NETWORK_DENIED -> t("NVR-ът не допуска тази мрежа за вашата роля", "The NVR does not allow this network for your role")
    FailureReason.BANNED -> t("Входът е блокиран временно", "Sign-in temporarily blocked")
    FailureReason.SESSION_EXPIRED -> t("Сесията изтече", "Session expired")
    FailureReason.OTHER -> t("Грешка", "Error")
}

/** Device list like the reference app: scan + add in the bar, one card per NVR with its last frame. */
@Composable
fun DevicesScreen() {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val devices by Keeper.devices.list.collectAsState()
    val active by Connector.active.collectAsState()
    val state by Connector.state.collectAsState()
    var connectTo by remember { mutableStateOf<DeviceProfile?>(null) }
    var then by remember { mutableStateOf<(() -> Unit)?>(null) }
    val x = LocalKeeper.current

    fun open(d: DeviceProfile, next: () -> Unit) {
        if (active?.device?.id == d.id) next() else {
            then = next; connectTo = d
        }
    }

    androidx.compose.material3.Scaffold(
        topBar = {
            KTopBar(
                "KEEPER",
                onBack = null,
                navigation = {
                    IconButton(onClick = { nav.push { EditDeviceScreen(null, onBack = { nav.pop() }, startScan = true) } }) {
                        KIcon(KI.QR, MaterialTheme.colorScheme.onSurface, size = 26.dp)
                    }
                },
                actions = {
                    IconButton(onClick = { nav.push { EditDeviceScreen(null, onBack = { nav.pop() }) } }) {
                        KIcon(KI.ADD, MaterialTheme.colorScheme.onSurface, size = 26.dp)
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        Column(
            Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (devices.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    KIcon(KI.NVR, MaterialTheme.colorScheme.onSurfaceVariant, size = 56.dp)
                    Text(t("Няма добавени NVR устройства.", "No NVR added yet."))
                    Button(onClick = { nav.push { EditDeviceScreen(null, onBack = { nav.pop() }, startScan = true) } }) { Text(t("Сканирай QR код", "Scan QR code")) }
                    TextButton(onClick = { nav.push { EditDeviceScreen(null, onBack = { nav.pop() }) } }) { Text(t("Въведи адрес ръчно", "Enter address manually")) }
                }
            }
            devices.sortedByDescending { it.lastSeen ?: 0 }.forEach { d ->
                val isActive = active?.device?.id == d.id
                val thumb = remember(d.id, isActive) {
                    val f = Thumbs.file(ctx, d.id)
                    if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path)?.asImageBitmap() else null
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(x.card).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        KIcon(KI.NVR, x.iconTint, size = 30.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(d.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                        IconButton(onClick = { nav.push { EditDeviceScreen(d, onBack = { nav.pop() }) } }) { KIcon(KI.EDIT, x.iconTint, size = 26.dp) }
                        IconButton(onClick = { open(d) { nav.push { NvrSettingsScreen(onBack = { nav.pop() }) } } }) { KIcon(KI.GEAR, x.iconTint, size = 26.dp) }
                    }
                    Box(Modifier.fillMaxWidth().padding(start = 44.dp).height(0.7.dp).background(x.divider))
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp, start = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.width(160.dp).height(90.dp).clip(RoundedCornerShape(4.dp)).background(KeeperColors.tile)
                                .clickable { open(d) { nav.push { DeviceLiveScreen(onBack = { nav.pop() }) } } },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumb != null) {
                                androidx.compose.foundation.Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                            Box(Modifier.size(42.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f)).border(1.5.dp, androidx.compose.ui.graphics.Color.White, CircleShape), contentAlignment = Alignment.Center) {
                                KIcon(KI.PLAY, androidx.compose.ui.graphics.Color.White, size = 20.dp)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (isActive) StatusPill(t("Свързан", "Online"), MaterialTheme.colorScheme.primary)
                            else StatusPill(transportShort(d.address.transport), MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                            if (!d.address.transportEncrypted) Badge("HTTP", KeeperColors.warn)
                        }
                    }
                }
            }
            if (state is ConnectionState.TransportStarting || state is ConnectionState.Authenticating) {
                Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(); Text("  " + stateText(state)) }
            }
        }
    }
    connectTo?.let { d ->
        ConnectDialog(d, onDismiss = { connectTo = null; then = null }, onConnected = {
            connectTo = null
            then?.invoke(); then = null
        })
    }
}

fun transportShort(t: Transport) = when (t) {
    Transport.DIRECT -> "LAN"
    Transport.TOR -> "Tor"
    Transport.YGGDRASIL -> "Ygg"
}

fun stateText(s: ConnectionState): String = when (s) {
    ConnectionState.Disconnected -> t("Няма връзка", "Disconnected")
    is ConnectionState.TransportStarting -> when (s.transport) {
        Transport.TOR -> t("Стартиране на Tor…", "Starting Tor…") + (Keeper.stacks.tor.state.value.let { st -> (st as? bg.keeper.transport.StackState.Starting)?.torBootstrapPercent?.let { " $it %" } } ?: "")
        Transport.YGGDRASIL -> t("Стартиране на Yggdrasil…", "Starting Yggdrasil…") +
            (Keeper.stacks.ygg.state.value.let { st -> (st as? bg.keeper.transport.StackState.Starting)?.yggPeers?.let { t(" peers: $it", " peers: $it") } } ?: "")
        Transport.DIRECT -> t("Свързване…", "Connecting…")
    }
    is ConnectionState.TransportReady -> t("Транспортът е готов", "Transport ready")
    ConnectionState.Authenticating -> t("Вход…", "Signing in…")
    ConnectionState.NeedSecondFactor -> t("Нужен е 2FA код", "2FA code needed")
    is ConnectionState.Connected -> t("Свързан като ${s.username}", "Connected as ${s.username}")
    is ConnectionState.Failed -> reasonText(s.reason)
}

/** Password (unless remembered) → connect → optional 2FA code. Never retries a login automatically. */
@Composable
fun ConnectDialog(d: DeviceProfile, onDismiss: () -> Unit, onConnected: () -> Unit = onDismiss) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val remembered = remember(d.id) { if (d.rememberPassword) Keeper.secrets.get("pw_${d.id}") else null }
    var pw by remember { mutableStateOf(remembered?.let { String(it) } ?: "") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var need2fa by remember { mutableStateOf<ConnectResult.NeedCode?>(null) }
    var transportProblem by remember { mutableStateOf(false) }
    val nav = LocalNav.current
    val state by Connector.state.collectAsState()
    bg.keeper.app.ui.SecureScreen()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(d.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${d.username} @ ${d.address.origin}")
                if (need2fa == null) {
                    Field(t("Парола", "Password"), pw, { pw = it }, password = true)
                } else {
                    Text(t("Въведете 6-цифрен код от приложението-автентикатор или резервен код.", "Enter the 6-digit code from your authenticator app or a recovery code."))
                    Field(t("Код", "Code"), code, { code = it })
                }
                if (busy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(); Text("  " + stateText(state)) }
                ErrorText(err)
                if (d.address.transport == Transport.TOR) Text(t("Tor: първото свързване може да отнеме до минута.", "Tor: the first connection can take up to a minute."), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true; err = null
                scope.launch {
                    // One NVR at a time: leave the previous one first.
                    Connector.active.value?.let { if (it.device.id != d.id && need2fa == null) Connector.disconnect() }
                    val r = need2fa?.let { Connector.secondFactor(it, code.trim()) } ?: Connector.connect(ctx, d, pw.toCharArray())
                    busy = false
                    when (r) {
                        is ConnectResult.Ok -> onConnected()
                        is ConnectResult.NeedCode -> need2fa = r
                        is ConnectResult.Failed -> {
                            err = reasonText(r.reason) + (r.detail?.let { "\n$it" } ?: "")
                            transportProblem = r.reason == FailureReason.YGG_NO_PEERS || r.reason == FailureReason.TOR_NOT_READY
                            if (r.reason == FailureReason.WRONG_SECOND_FACTOR) code = ""
                        }
                    }
                }
            }) { Text(if (need2fa == null) t("Вход", "Sign in") else t("Потвърди", "Verify")) }
        },
        dismissButton = {
            Row {
                if (transportProblem) {
                    TextButton(enabled = !busy, onClick = {
                        onDismiss()
                        nav.push { TransportScreen(onBack = { nav.pop() }) }
                    }) { Text(t("Tor/Yggdrasil", "Tor/Yggdrasil")) }
                }
                TextButton(enabled = !busy, onClick = onDismiss) { Text(t("Отказ", "Cancel")) }
            }
        },
    )
}

/** Add or edit a device: QR scan (address only) or manual entry, credentials, connection test, first-run setup. */
@Composable
fun EditDeviceScreen(existing: DeviceProfile?, onBack: () -> Unit, startScan: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(existing?.address?.origin ?: "") }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var user by remember { mutableStateOf(existing?.username ?: "admin") }
    var pw by remember { mutableStateOf("") }
    var rememberPw by remember { mutableStateOf(existing?.rememberPassword ?: false) }
    var limit by remember { mutableStateOf(existing?.liveLimit?.toString() ?: "") }
    var err by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var setupNeeded by remember { mutableStateOf(false) }
    val nav = LocalNav.current
    bg.keeper.app.ui.SecureScreen()

    var scanning by remember { mutableStateOf(startScan) }
    fun onScanned(text: String) {
        when (val p = NvrAddressParser.parse(text, fromQr = true)) {
            is AddressParseResult.Ok -> {
                url = p.address.origin; err = null
                if (name.isBlank()) name = DeviceProfile.defaultName(p.address)
            }
            is AddressParseResult.Invalid -> err = t("Този QR код не е адрес на KEEPER NVR", "This QR code is not a KEEPER NVR address") + " (${p.reason})"
        }
    }

    fun build(): DeviceProfile? {
        val p = NvrAddressParser.parse(url, fromQr = false)
        if (p !is AddressParseResult.Invalid && user.isNotBlank()) {
            val a = (p as AddressParseResult.Ok).address
            return DeviceProfile(
                id = existing?.id ?: Keeper.devices.newId(),
                name = name.ifBlank { DeviceProfile.defaultName(a) },
                address = a,
                username = user.trim(),
                rememberPassword = rememberPw,
                liveLimit = limit.toIntOrNull(),
                lastVersion = existing?.lastVersion,
                lastSeen = existing?.lastSeen,
                liveLayout = existing?.liveLayout ?: 4,
            )
        }
        err = if (p is AddressParseResult.Invalid) t("Невалиден адрес", "Invalid address") + " (${p.reason})" else t("Въведете потребител", "Enter a user name")
        return null
    }

    fun save(d: DeviceProfile) {
        Keeper.devices.upsert(d)
        if (d.rememberPassword && pw.isNotEmpty()) Keeper.secrets.put("pw_${d.id}", pw.toCharArray())
        if (!d.rememberPassword) Keeper.secrets.remove("pw_${d.id}")
    }

    if (scanning) {
        BackHandler { scanning = false }
        QrScanScreen(
            prompt = t("Насочете камерата към QR кода от Мрежа → Tor/Yggdrasil в NVR-а", "Point the camera at the QR code from Network → Tor/Yggdrasil on the NVR"),
            onResult = { scanning = false; onScanned(it) },
            onBack = { scanning = false },
        )
        return
    }

    Page(if (existing == null) t("Нов NVR", "New NVR") else existing.name, onBack = onBack) {
        OutlinedButton(onClick = { scanning = true }, modifier = Modifier.fillMaxWidth()) { Text(t("Сканирай QR код", "Scan QR code")) }
        Field(t("Адрес (IP/име[:порт], .onion или [ygg])", "Address (IP/name[:port], .onion or [ygg])"), url, { url = it })
        val parsed = NvrAddressParser.parse(url, fromQr = false)
        if (parsed is AddressParseResult.Ok) {
            Text(t("Транспорт: ", "Transport: ") + transportLabel(parsed.address.transport))
            if (!parsed.address.transportEncrypted) {
                Badge(
                    if (parsed.address.looksLikeLocalNetwork) t("HTTP в LAN – некриптирано", "HTTP on LAN - unencrypted")
                    else t("ВНИМАНИЕ: некриптиран HTTP през Интернет", "WARNING: unencrypted HTTP over the Internet"),
                    KeeperColors.warn,
                )
            }
        }
        Field(t("Име", "Name"), name, { name = it })
        Field(t("Потребител", "User"), user, { user = it })
        Field(t("Парола", "Password"), pw, { pw = it }, password = true)
        SwitchRow(t("Запомни паролата (криптирана в Android Keystore)", "Remember password (encrypted in Android Keystore)"), rememberPw, { rememberPw = it })
        Field(t("Макс. едновременни live потоци (празно = по подразбиране)", "Max simultaneous live streams (empty = default)"), limit, { limit = it.filter(Char::isDigit) }, number = true)
        ErrorText(err)
        InfoText(info)
        if (busy) CircularProgressIndicator()
        ButtonRow {
            Button(enabled = !busy, onClick = {
                val d = build() ?: return@Button
                save(d); onBack()
            }) { Text(t("Запази", "Save")) }
            OutlinedButton(enabled = !busy, onClick = {
                val d = build() ?: return@OutlinedButton
                busy = true; err = null; info = null
                scope.launch {
                    // reachability + first-run check (public endpoint), then a real sign-in
                    val setup = withContext(Dispatchers.IO) {
                        try {
                            val st = Keeper.stacks.ready(d.address.transport, 180_000)
                            val socks = (st as? bg.keeper.transport.StackState.Ready)?.socks
                            if (d.address.transport != Transport.DIRECT && socks == null) null
                            else KeeperApi(d.address, OkHttpEngine(ClientFactory.forTransport(d.address.transport, socks))).setupStatus()
                        } catch (_: Exception) {
                            null
                        }
                    }
                    if (setup != null && !setup.initialized) {
                        busy = false; setupNeeded = true; return@launch
                    }
                    when (val r = Connector.connect(ctx, d, pw.toCharArray())) {
                        is ConnectResult.Ok -> {
                            save(d); info = t("Свързан успешно", "Connected"); busy = false
                            nav.clear(); nav.push { DeviceLiveScreen(onBack = { nav.pop() }) }
                        }
                        is ConnectResult.NeedCode -> {
                            save(d); busy = false; info = t("Паролата е вярна; нужен е 2FA код – влезте от списъка", "Password OK; a 2FA code is needed - sign in from the list")
                        }
                        is ConnectResult.Failed -> {
                            busy = false; err = reasonText(r.reason) + (r.detail?.let { "\n$it" } ?: "")
                            if (r.reason == FailureReason.YGG_NO_PEERS || r.reason == FailureReason.TOR_NOT_READY) {
                                nav.push { TransportScreen(onBack = { nav.pop() }) }
                            }
                        }
                    }
                }
            }) { Text(t("Тест на връзката", "Test connection")) }
        }
        if (existing != null) {
            TextButton(onClick = { confirmDelete = true }) { Text(t("Изтрий устройството", "Delete device"), color = MaterialTheme.colorScheme.error) }
        }
        if (setupNeeded) {
            FirstRunSetup(build(), onDone = { setupNeeded = false; info = t("Администраторът е създаден – запазете и влезте", "Administrator created - save and sign in") })
        }
    }
    if (confirmDelete && existing != null) {
        Confirm(t("Изтриване", "Delete"), t("Да изтрия ли ${existing.name} от телефона? NVR-ът не се променя.", "Delete ${existing.name} from this phone? The NVR is not changed."), onConfirm = {
            Keeper.devices.remove(existing.id); Thumbs.remove(ctx, existing.id); onBack()
        }, onDismiss = { confirmDelete = false })
    }
}

/** First-run wizard (NVR has no users yet). The NVR only allows this from the LAN; the token is printed in its console. */
@Composable
private fun FirstRunSetup(d: DeviceProfile?, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("admin") }
    var pw by remember { mutableStateOf("") }
    var lang by remember { mutableStateOf("bg") }
    var err by remember { mutableStateOf<String?>(null) }
    bg.keeper.app.ui.Section(t("Първоначална настройка на NVR", "First-run NVR setup")) {
        Text(t("Този NVR още няма администратор. Setup токенът се показва в конзолата/лога на NVR-а. Работи само от LAN.", "This NVR has no administrator yet. The setup token is shown in the NVR console/log. Works from the LAN only."))
        Field(t("Setup токен", "Setup token"), token, { token = it })
        Field(t("Администратор", "Administrator"), user, { user = it })
        Field(t("Парола (10–128 знака)", "Password (10-128 chars)"), pw, { pw = it }, password = true)
        Choice(t("Език на NVR", "NVR language"), listOf("bg" to "Български", "en" to "English"), lang) { lang = it }
        ErrorText(err)
        Button(onClick = {
            val dev = d ?: return@Button
            scope.launch {
                err = withContext(Dispatchers.IO) {
                    try {
                        val api = KeeperApi(dev.address, OkHttpEngine(ClientFactory.forTransport(Transport.DIRECT, null)))
                        val body = JsonObject(mapOf("token" to JsonPrimitive(token.trim()), "username" to JsonPrimitive(user.trim()), "password" to JsonPrimitive(pw), "language" to JsonPrimitive(lang)))
                        val r = OkHttpEngine(ClientFactory.forTransport(Transport.DIRECT, null)).execute(
                            bg.keeper.core.http.HttpRequest("POST", api.url("/setup/admin"), mapOf("Content-Type" to "application/json"), body.toString().toByteArray()),
                        )
                        if (r.status == 200) null else "HTTP ${r.status}: " + String(r.body).take(120)
                    } catch (e: ApiException) {
                        e.message
                    } catch (e: Exception) {
                        e.message
                    }
                }
                if (err == null) onDone()
            }
        }) { Text(t("Създай администратор", "Create administrator")) }
    }
}

@Composable
fun Checked(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label)
    }
}
