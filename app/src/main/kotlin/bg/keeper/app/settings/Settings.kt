package bg.keeper.app.settings

import androidx.biometric.BiometricManager
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import bg.keeper.app.Keeper
import bg.keeper.app.net.NetService
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.Field
import bg.keeper.app.ui.KV
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.Section
import bg.keeper.app.ui.SwitchRow
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.net.Peers
import bg.keeper.transport.StackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.InetSocketAddress
import java.net.Socket

@Composable
fun AppSettingsScreen(onBack: () -> Unit, onTheme: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    var lang by remember { mutableStateOf(Keeper.prefs.language) }
    var theme by remember { mutableStateOf(Keeper.prefs.theme) }
    var lock by remember { mutableStateOf(Keeper.prefs.appLock) }
    var keepBg by remember { mutableStateOf(Keeper.prefs.keepTransportInBackground) }
    val canLock = BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    Page(t("Приложение", "App"), onBack = onBack) {
        Choice(t("Език", "Language"), listOf("auto" to t("Като системата", "System"), "bg" to "Български", "en" to "English"), lang) {
            lang = it; Keeper.prefs.language = it
        }
        Choice(t("Тема", "Theme"), listOf("auto" to t("Авто", "Auto"), "dark" to t("Тъмна", "Dark"), "light" to t("Светла", "Light")), theme) {
            theme = it; Keeper.prefs.theme = it; onTheme(it)
        }
        SwitchRow(t("Заключване с биометрия/PIN при връщане в приложението", "Lock with biometrics/PIN when returning to the app"), lock, { lock = it; Keeper.prefs.appLock = it }, enabled = canLock)
        if (!canLock) Text(t("Телефонът няма зададено заключване на екрана.", "The phone has no screen lock set."), style = MaterialTheme.typography.bodySmall)
        SwitchRow(t("Дръж Tor/Yggdrasil активни във фон", "Keep Tor/Yggdrasil running in the background"), keepBg, { keepBg = it; Keeper.prefs.keepTransportInBackground = it })
        Text(t("Без тази опция Tor и Yggdrasil спират, когато излезете от приложението (пести батерия).", "Without it Tor and Yggdrasil stop when you leave the app (saves battery)."), style = MaterialTheme.typography.bodySmall)
        Section(t("Поверителност", "Privacy")) {
            Text(t("Без телеметрия и без анализи. Паролите се пазят само ако изрично изберете „Запомни“, криптирани с Android Keystore. Сесийните бисквитки са само в паметта.", "No telemetry, no analytics. Passwords are kept only if you choose \"Remember\", encrypted with the Android Keystore. Session cookies live in memory only."))
        }
        Section(t("Версия", "Version")) {
            KV("KEEPER Android", ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName)
            Text(t("Лицензи: Tor (BSD-3, Guardian Project tor-android), Yggdrasil/yggstack (LGPLv3 с изключение за свързване), gVisor (Apache-2.0), ZXing (Apache-2.0), AndroidX/Media3/OkHttp (Apache-2.0).", "Licences: Tor (BSD-3, Guardian Project tor-android), Yggdrasil/yggstack (LGPLv3 with linking exception), gVisor (Apache-2.0), ZXing (Apache-2.0), AndroidX/Media3/OkHttp (Apache-2.0)."), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The phone's own embedded Tor and Yggdrasil (not the NVR's). */
@Composable
fun TransportScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val torState by Keeper.stacks.tor.state.collectAsState()
    val yggState by Keeper.stacks.ygg.state.collectAsState()
    val torLog by Keeper.stacks.tor.log.collectAsState()
    val peers = remember { mutableStateListOf<String>().apply { addAll(Keeper.prefs.yggPeers) } }
    var newPeer by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<Map<String, Long?>>(emptyMap()) }
    var yggPeersJson by remember { mutableStateOf("[]") }
    LaunchedEffect(yggState) {
        while (true) {
            yggPeersJson = Keeper.stacks.ygg.peersJson; delay(3000)
        }
    }
    fun save() {
        Keeper.prefs.yggPeers = peers.toList()
    }
    Page(t("Транспорт на телефона", "Phone transport"), onBack = onBack) {
        Section("Tor") {
            KV(t("Състояние", "State"), stackText(torState))
            Keeper.stacks.tor.bootstrapSummary?.let { KV("Bootstrap", it) }
            ButtonRow {
                Button(onClick = {
                    NetService.start(ctx)
                    if (torState is StackState.Failed) Keeper.stacks.tor.stop()
                    Keeper.stacks.tor.start()
                }) { Text(t("Старт", "Start")) }
                OutlinedButton(onClick = { Keeper.stacks.tor.stop() }) { Text(t("Стоп", "Stop")) }
                TextButton(enabled = torState is StackState.Ready, onClick = { Keeper.stacks.tor.newIdentity() }) { Text(t("Нова идентичност", "New identity")) }
            }
            if (torLog.isNotEmpty()) {
                Text(t("Дневник на Tor (без адреси)", "Tor log (no addresses)"), style = MaterialTheme.typography.titleSmall)
                Text(torLog.takeLast(15).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    ctx.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Tor log", torLog.joinToString("\n")))
                }) { Text(t("Копирай дневника", "Copy log")) }
            }
            Text(t("Tor е бавен: live по 1 поток, експортите отнемат време. SOCKS слуша само на 127.0.0.1 със случаен порт.", "Tor is slow: one live stream at a time, exports take time. SOCKS listens on 127.0.0.1 with a random port only."), style = MaterialTheme.typography.bodySmall)
        }
        Section("Yggdrasil") {
            KV(t("Състояние", "State"), stackText(yggState))
            KV(t("Моят адрес", "My address"), Keeper.stacks.ygg.ownAddress)
            val live = try {
                (Json.parseToJsonElement(yggPeersJson) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            } catch (_: Exception) {
                emptyList()
            }
            live.forEach { p -> KV((p["uri"] as? JsonPrimitive)?.content ?: "?", if ((p["up"] as? JsonPrimitive)?.content == "true") t("свързан", "up") else ((p["last_error"] as? JsonPrimitive)?.content ?: t("не е свързан", "down"))) }
            ButtonRow {
                Button(onClick = {
                    NetService.start(ctx)
                    if (yggState is StackState.Failed) Keeper.stacks.ygg.stop()
                    Keeper.stacks.ygg.start()
                }) { Text(t("Старт", "Start")) }
                OutlinedButton(onClick = { Keeper.stacks.ygg.stop() }) { Text(t("Стоп", "Stop")) }
                TextButton(onClick = { Keeper.stacks.ygg.rotateKey() }) { Text(t("Нов адрес", "New address")) }
            }
            Text(t("NVR-ът не приема входящи връзки: телефонът и NVR-ът трябва да са свързани към обща Yggdrasil мрежа (публични peers).", "The NVR accepts no inbound peerings: phone and NVR must both be connected to the shared Yggdrasil network (public peers)."), style = MaterialTheme.typography.bodySmall)
            Text("Peers", style = MaterialTheme.typography.titleSmall)
            if (peers.isEmpty()) Badge(t("Няма peers – добавете поне един от публичния списък на Yggdrasil", "No peers - add at least one from the public Yggdrasil list"), KeeperColors.warn)
            Text(t("Публичният списък показва кои peers са онлайн. Изберете 2–3 близки (напр. Чехия, Германия), копирайте адресите им (tls://…) и ги поставете в „Импорт“ по-долу.", "The public list shows which peers are online. Pick 2-3 nearby ones (e.g. Czechia, Germany), copy their addresses (tls://…) and paste them into \"Import\" below."), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://publicpeers.neilalexander.dev/")))
            }) { Text(t("Отвори публичния списък (браузър)", "Open the public list (browser)")) }
            peers.toList().forEach { p ->
                KV(p, results[p]?.let { "$it ms" } ?: if (p in results) t("недостъпен", "unreachable") else "")
                TextButton(onClick = { peers.remove(p); save() }) { Text(t("Премахни", "Remove")) }
            }
            Field(t("Нов peer (tls://хост:порт)", "New peer (tls://host:port)"), newPeer, { newPeer = it })
            OutlinedButton(enabled = Peers.isValid(newPeer.trim()) && newPeer.trim() !in peers, onClick = { peers.add(newPeer.trim()); newPeer = ""; save() }) { Text(t("Добави", "Add")) }
            Field(t("Импорт (поставен списък)", "Import (pasted list)"), importText, { importText = it }, singleLine = false)
            ButtonRow {
                OutlinedButton(onClick = {
                    val merged = Peers.merge(peers.toList(), Peers.parseList(importText))
                    peers.clear(); peers.addAll(merged); importText = ""; save()
                }) { Text(t("Импорт", "Import")) }
                OutlinedButton(onClick = {
                    scope.launch {
                        results = withContext(Dispatchers.IO) { peers.toList().associateWith { tcpLatency(it) } }
                    }
                }) { Text(t("Тест (TCP)", "Test (TCP)")) }
                TextButton(enabled = results.isNotEmpty(), onClick = {
                    val best = peers.filter { results[it] != null }.sortedBy { results[it] }.take(3)
                    if (best.isNotEmpty()) {
                        peers.clear(); peers.addAll(best); save()
                    }
                }) { Text(t("Остави 3-те най-бързи", "Keep the 3 fastest")) }
            }
            TextButton(onClick = {
                val merged = Peers.merge(peers.toList(), Peers.DEFAULTS)
                peers.clear(); peers.addAll(merged); save()
            }) { Text(t("Добави стандартните peers", "Add the built-in peers")) }
            Text(t("QUIC peers не могат да се тестват с TCP.", "QUIC peers cannot be tested with TCP."), style = MaterialTheme.typography.bodySmall)
            // Path test: raw TCP through the embedded node to each Yggdrasil NVR (no HTTP, no login).
            val yggDevices = Keeper.devices.list.collectAsState().value.filter { it.address.transport == bg.keeper.core.address.Transport.YGGDRASIL }
            if (yggDevices.isNotEmpty()) {
                Text(t("Път до NVR", "Path to the NVR"), style = MaterialTheme.typography.titleSmall)
                yggDevices.forEach { d ->
                    var result by remember(d.id) { mutableStateOf<String?>(null) }
                    KV(d.name, result ?: "")
                    TextButton(enabled = yggState is StackState.Ready && result != "…", onClick = {
                        result = "…"
                        scope.launch {
                            result = withContext(Dispatchers.IO) { pathTest(d.address.host, d.address.port) }
                        }
                    }) { Text(t("Тест на пътя (до 90 s)", "Test path (up to 90 s)")) }
                }
            }
        }
    }
}

fun stackText(s: StackState): String = when (s) {
    StackState.Stopped -> t("спрян", "stopped")
    is StackState.Starting -> t("стартира", "starting") + (s.torBootstrapPercent?.let { " $it %" } ?: "") + (s.yggPeers?.let { " · peers $it" } ?: "")
    is StackState.Ready -> t("готов", "ready")
    is StackState.Failed -> t("грешка: ", "failed: ") + s.reason
}

/** TCP connect latency from the phone (same method as the NVR; QUIC → null). */
private fun tcpLatency(uri: String): Long? {
    val (host, port) = Peers.tcpTarget(uri) ?: return null
    return try {
        val t0 = System.nanoTime()
        Socket().use { it.connect(InetSocketAddress(host, port), 5000) }
        (System.nanoTime() - t0) / 1_000_000
    } catch (_: Exception) {
        null
    }
}


/** TCP connect to the NVR through the running Yggdrasil node; reports the time or the reason. */
private fun pathTest(host: String, port: Int): String {
    val socks = (Keeper.stacks.ygg.state.value as? StackState.Ready)?.socks ?: return t("Yggdrasil не е готов", "Yggdrasil is not ready")
    val t0 = System.nanoTime()
    return try {
        bg.keeper.core.net.Socks5SocketFactory(socks).createSocket().use {
            it.connect(InetSocketAddress(java.net.InetAddress.getByName(host.trim('[', ']')), port), 90_000)
        }
        t("отговаря", "answers") + " · ${(System.nanoTime() - t0) / 1_000_000} ms"
    } catch (e: Exception) {
        t("няма път", "no path") + ": ${e.message ?: e.javaClass.simpleName}"
    }
}
