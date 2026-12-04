package bg.keeper.app.admin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bg.keeper.app.LocalNav
import bg.keeper.app.devices.transportLabel
import bg.keeper.app.net.Connector
import bg.keeper.app.settings.AppSettingsScreen
import bg.keeper.app.settings.TransportScreen
import bg.keeper.app.t
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.Confirm
import bg.keeper.app.ui.Field
import bg.keeper.app.ui.KV
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.MsgView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.SecureScreen
import bg.keeper.app.ui.Section
import bg.keeper.app.ui.SwitchRow
import bg.keeper.app.ui.act
import bg.keeper.app.ui.jo
import bg.keeper.app.ui.prim
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.rememberMsg
import bg.keeper.core.model.Role
import bg.keeper.core.model.arr
import bg.keeper.core.model.bool
import bg.keeper.core.model.long
import bg.keeper.core.model.obj
import bg.keeper.core.model.str
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun role(): Role = Connector.active.value?.me?.user?.role ?: Role.VIEWER

private val DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
fun fmtDate(t: Long?): String = t?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(DT) } ?: "—"

/** Settings tab: everything the web UI offers, filtered by role. */
@Composable
fun AdminMenu(onTheme: (String) -> Unit) {
    val nav = LocalNav.current
    val c = Connector.active.collectAsState().value ?: return
    val r = role()
    fun go(screen: @Composable () -> Unit) = nav.push(screen)
    Page(t("Настройки", "Settings"), onBack = null) {
        Section(t("Моят профил", "My profile")) {
            KV(t("Потребител", "User"), "${c.me?.user?.username} · ${r.name.lowercase()}")
            Button(onClick = { go { ProfileScreen(onBack = { nav.pop() }) } }) { Text(t("Парола, тема, език, 2FA", "Password, theme, language, 2FA")) }
        }
        Section("NVR") {
            if (r.atLeast(Role.OPERATOR)) MenuButton(t("Хранилища", "Storage")) { go { StorageScreen(onBack = { nav.pop() }) } }
            if (r == Role.ADMIN) MenuButton(t("Потребители и права", "Users and access")) { go { UsersScreen(onBack = { nav.pop() }) } }
            if (r == Role.ADMIN) MenuButton(t("Защита от проникване", "Intrusion protection")) { go { SecurityScreen(onBack = { nav.pop() }) } }
            if (r.atLeast(Role.OPERATOR)) MenuButton(t("Мрежа: Tor, Yggdrasil, достъп", "Network: Tor, Yggdrasil, access")) { go { NvrNetworkScreen(onBack = { nav.pop() }) } }
            if (r == Role.ADMIN) MenuButton(t("Мрежа на устройството (IP, DNS)", "Device network (IP, DNS)")) { go { DeviceNetworkScreen(onBack = { nav.pop() }) } }
            if (r == Role.ADMIN) MenuButton("RTSP re-stream") { go { RestreamScreen(onBack = { nav.pop() }) } }
            MenuButton(t("Дата и час", "Date and time")) { go { TimeScreen(onBack = { nav.pop() }) } }
            if (r.atLeast(Role.OPERATOR)) MenuButton("Watchdog / SD") { go { WatchdogScreen(onBack = { nav.pop() }) } }
            if (r == Role.ADMIN) MenuButton(t("Одит", "Audit log")) { go { AuditScreen(onBack = { nav.pop() }) } }
            MenuButton(t("За NVR-а", "About the NVR")) { go { AboutScreen(onBack = { nav.pop() }) } }
        }
        Section(t("Телефон", "Phone")) {
            KV(t("Устройство", "Device"), "${c.device.name} · ${transportLabel(c.transport)}")
            MenuButton(t("Tor и Yggdrasil на телефона", "Tor and Yggdrasil on this phone")) { go { TransportScreen(onBack = { nav.pop() }) } }
            MenuButton(t("Приложение (език, тема, заключване)", "App (language, theme, lock)")) { go { AppSettingsScreen(onBack = { nav.pop() }, onTheme = onTheme) } }
            OutlinedButton(onClick = { Connector.disconnect() }) { Text(t("Смени устройство / изход", "Switch device / sign out")) }
        }
    }
}

@Composable
fun MenuButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label, modifier = Modifier.fillMaxWidth()) }
}

// ------------------------------------------------------------------------------------------------------ profile

@Composable
fun ProfileScreen(onBack: () -> Unit) {
    SecureScreen()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Connector.active.collectAsState().value ?: return
    val tfa = rememberLoad { it.api.getObject("/me/2fa") }
    var cur by remember { mutableStateOf("") }
    var new1 by remember { mutableStateOf("") }
    var new2 by remember { mutableStateOf("") }
    var theme by remember { mutableStateOf(c.me?.user?.theme ?: "auto") }
    var lang by remember { mutableStateOf(c.me?.user?.language ?: "bg") }
    var pw2fa by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf<JsonObject?>(null) }
    var codes by remember { mutableStateOf<List<String>?>(null) }
    val m1 = rememberMsg()
    val m2 = rememberMsg()
    val m3 = rememberMsg()
    Page(t("Профил", "Profile"), onBack = onBack) {
        Section(t("Смяна на парола", "Change password")) {
            Field(t("Текуща парола", "Current password"), cur, { cur = it }, password = true)
            Field(t("Нова парола (10–128)", "New password (10-128)"), new1, { new1 = it }, password = true)
            Field(t("Повторете", "Repeat"), new2, { new2 = it }, password = true)
            Button(enabled = new1.length >= 10 && new1 == new2, onClick = {
                m1.start()
                scope.act(m1.done(t("Паролата е сменена; другите сесии са прекратени", "Password changed; other sessions ended"))) { it.api.send("POST", "/me/password", jo("current" to cur, "new" to new1)) }
            }) { Text(t("Смени", "Change")) }
            MsgView(m1)
        }
        Section(t("Тема и език (в NVR-а)", "Theme and language (on the NVR)")) {
            Choice(t("Тема", "Theme"), listOf("auto" to t("Авто", "Auto"), "dark" to t("Тъмна", "Dark"), "light" to t("Светла", "Light")), theme) { theme = it }
            Choice(t("Език", "Language"), listOf("bg" to "Български", "en" to "English"), lang) { lang = it }
            Button(onClick = { m2.start(); scope.act(m2.done(t("Запазено", "Saved"))) { it.api.send("PATCH", "/me/preferences", jo("theme" to theme, "language" to lang)) } }) { Text(t("Запази", "Save")) }
            MsgView(m2)
        }
        Section(t("Двуфакторна защита (TOTP)", "Two-factor authentication (TOTP)")) {
            LoadView(tfa) { s ->
                val enabled = s.bool("enabled") == true
                KV(t("Състояние", "State"), if (enabled) t("включена, резервни кодове: ${s.long("recovery_left")}", "on, recovery codes left: ${s.long("recovery_left")}") else t("изключена", "off"))
                Field(t("Парола", "Password"), pw2fa, { pw2fa = it }, password = true)
                if (!enabled && setup == null) {
                    Button(onClick = {
                        m3.start()
                        scope.act({ e -> m3.done("")(e); tfa.reload() }) { conn -> setup = conn.api.send("POST", "/me/2fa/setup", jo("password" to pw2fa)) }
                    }) { Text(t("Започни настройка", "Start setup")) }
                }
                setup?.let { st ->
                    val uri = st.str("uri") ?: ""
                    Text(t("Добавете ключа в приложение-автентикатор и въведете кода.", "Add the key to an authenticator app and enter the code."))
                    val bmp = remember(uri) { BarcodeEncoder().encodeBitmap(uri, BarcodeFormat.QR_CODE, 512, 512) }
                    Image(bmp.asImageBitmap(), contentDescription = "QR", modifier = Modifier.size(220.dp))
                    KV(t("Ключ", "Key"), st.str("secret"))
                    ButtonRow {
                        OutlinedButton(onClick = {
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
                            } catch (_: Exception) {
                                m3.err = t("Няма приложение-автентикатор", "No authenticator app installed")
                            }
                        }) { Text(t("Отвори в автентикатор", "Open in authenticator")) }
                        OutlinedButton(onClick = {
                            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("key", st.str("secret")))
                        }) { Text(t("Копирай ключа", "Copy key")) }
                    }
                }
                if (setup != null || enabled) Field(t("Код (6 цифри или резервен)", "Code (6 digits or recovery)"), code, { code = it })
                if (setup != null) {
                    Button(onClick = {
                        m3.start()
                        scope.act({ e -> m3.done(t("2FA е включена", "2FA enabled"))(e); if (e == null) setup = null; tfa.reload() }) { conn ->
                            val r = conn.api.send("POST", "/me/2fa/enable", jo("code" to code.trim()))
                            codes = r.arr("recovery_codes").mapNotNull { it.prim() }
                        }
                    }) { Text(t("Включи 2FA", "Enable 2FA")) }
                }
                if (enabled) {
                    ButtonRow {
                        OutlinedButton(onClick = {
                            m3.start()
                            scope.act({ e -> m3.done(t("Нови резервни кодове", "New recovery codes"))(e); tfa.reload() }) { conn ->
                                codes = conn.api.send("POST", "/me/2fa/recovery", jo("password" to pw2fa, "code" to code.trim())).arr("recovery_codes").mapNotNull { it.prim() }
                            }
                        }) { Text(t("Нови резервни кодове", "New recovery codes")) }
                        OutlinedButton(onClick = {
                            m3.start()
                            scope.act({ e -> m3.done(t("2FA е изключена", "2FA disabled"))(e); tfa.reload() }) { it.api.send("POST", "/me/2fa/disable", jo("password" to pw2fa, "code" to code.trim())) }
                        }) { Text(t("Изключи 2FA", "Disable 2FA")) }
                    }
                }
                MsgView(m3)
                codes?.let { list ->
                    Section(t("Резервни кодове – показват се САМО сега", "Recovery codes - shown ONLY now")) {
                        Text(t("Запишете ги на хартия. Всеки код работи веднъж. Снимки на екрана са забранени.", "Write them down on paper. Each code works once. Screenshots are blocked."))
                        list.forEach { Text(it, style = MaterialTheme.typography.titleMedium) }
                        TextButton(onClick = { codes = null }) { Text(t("Записах ги", "I wrote them down")) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------ system

@Composable
fun TimeScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val l = rememberLoad { it.api.getObject("/system/time") to it.api.getObject("/system/timezones").arr("zones").mapNotNull { z -> z.prim() } }
    val m = rememberMsg()
    val admin = role() == Role.ADMIN
    Page(t("Дата и час", "Date and time"), onBack = onBack) {
        LoadView(l) { (tm, zones) ->
            val s = tm.obj("settings") ?: JsonObject(emptyMap())
            var zone by remember { mutableStateOf(s.str("timezone") ?: "") }
            var ntp by remember { mutableStateOf(s.bool("ntp_enabled") ?: true) }
            var servers by remember { mutableStateOf(s.arr("servers").mapNotNull { it.prim() }.joinToString(", ")) }
            var interval by remember { mutableStateOf((s.long("interval_min") ?: 60).toString()) }
            var manual by remember { mutableStateOf("") }
            KV(t("Час на NVR", "NVR time"), fmtDate(tm.long("now")))
            KV(t("Зона", "Zone"), (tm.obj("local")?.str("abbreviation") ?: "") + " UTC" + ((tm.obj("local")?.long("utc_offset_secs") ?: 0) / 3600).let { if (it >= 0) "+$it" else "$it" })
            val ntpS = tm.obj("ntp")
            KV("NTP", if (ntpS?.bool("synced") == true) t("синхронизиран", "synced") else (ntpS?.str("error") ?: t("не е синхронизиран", "not synced")))
            if (admin) {
                Choice(t("Часова зона", "Time zone"), listOf("" to t("(системна)", "(system)")) + zones.map { it to it }, zone) { zone = it }
                SwitchRow("NTP", ntp, { ntp = it })
                Field(t("NTP сървъри (запетая)", "NTP servers (comma)"), servers, { servers = it })
                Field(t("Интервал (мин)", "Interval (min)"), interval, { interval = it.filter(Char::isDigit) }, number = true)
                ButtonRow {
                    Button(onClick = {
                        m.start()
                        scope.act({ e -> m.done(t("Запазено", "Saved"))(e); l.reload() }) {
                            it.api.send("PUT", "/system/time/settings", jo("timezone" to zone, "ntp_enabled" to ntp, "servers" to servers.split(',').map { x -> x.trim() }.filter { x -> x.isNotEmpty() }, "interval_min" to (interval.toIntOrNull() ?: 60)))
                        }
                    }) { Text(t("Запази", "Save")) }
                    OutlinedButton(onClick = { m.start(); scope.act({ e -> m.done(t("Синхронизирано", "Synced"))(e); l.reload() }) { it.api.send("POST", "/system/time/sync", null) } }) { Text(t("Синхронизирай", "Sync now")) }
                }
                if (!ntp) {
                    Field(t("Ръчен час (yyyy-MM-dd HH:mm:ss, местно за телефона)", "Manual time (yyyy-MM-dd HH:mm:ss, phone local)"), manual, { manual = it })
                    OutlinedButton(onClick = {
                        val unix = try {
                            java.time.LocalDateTime.parse(manual.trim(), DT).atZone(ZoneId.systemDefault()).toEpochSecond()
                        } catch (_: Exception) {
                            null
                        }
                        if (unix == null) m.err = t("Невалиден формат", "Invalid format") else {
                            m.start(); scope.act({ e -> m.done(t("Часът е зададен", "Time set"))(e); l.reload() }) { it.api.send("POST", "/system/time/set", jo("unix" to unix, "confirm" to true)) }
                        }
                    }) { Text(t("Задай час", "Set time")) }
                }
                MsgView(m)
            }
        }
    }
}

@Composable
fun WatchdogScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val l = rememberLoad { Triple(it.api.getObject("/system/watchdog"), it.api.getObject("/system/sd-protection"), it.api.getObject("/recorder/status")) }
    val m = rememberMsg()
    Page("Watchdog / SD", onBack = onBack) {
        LoadView(l) { (w, sd, rec) ->
            val s = w.obj("settings") ?: JsonObject(emptyMap())
            var enabled by remember { mutableStateOf(s.bool("enabled") ?: true) }
            var restart by remember { mutableStateOf(s.bool("restart_stalled_cameras") ?: true) }
            var exitStall by remember { mutableStateOf(s.bool("exit_on_runtime_stall") ?: true) }
            var stall by remember { mutableStateOf((s.long("stall_secs") ?: 30).toString()) }
            var hw by remember { mutableStateOf(s.bool("hw_watchdog") ?: false) }
            var hwTimeout by remember { mutableStateOf((s.long("hw_timeout_s") ?: 15).toString()) }
            var temp by remember { mutableStateOf(s["temp_warn_c"].prim() ?: "80") }
            Section("Watchdog") {
                w.arr("checks").mapNotNull { it as? JsonObject }.forEach { KV(it.str("id") ?: "", "${it.str("state")}: ${it.str("detail")}") }
                if (role() == Role.ADMIN) {
                    SwitchRow(t("Включен", "Enabled"), enabled, { enabled = it })
                    SwitchRow(t("Рестарт на блокирали камери", "Restart stalled cameras"), restart, { restart = it })
                    SwitchRow(t("Изход при блокиране (systemd рестартира)", "Exit on runtime stall (systemd restarts)"), exitStall, { exitStall = it })
                    Field(t("Блокиране след (s)", "Stall after (s)"), stall, { stall = it.filter(Char::isDigit) }, number = true)
                    SwitchRow(t("Хардуерен watchdog", "Hardware watchdog"), hw, { hw = it })
                    Field(t("HW таймаут (s)", "HW timeout (s)"), hwTimeout, { hwTimeout = it.filter(Char::isDigit) }, number = true)
                    Field(t("Предупреждение за температура (°C)", "Temperature warning (°C)"), temp, { temp = it })
                    Button(onClick = {
                        m.start()
                        scope.act({ e -> m.done(t("Запазено", "Saved"))(e); l.reload() }) {
                            it.api.send("PUT", "/system/watchdog/settings", jo("enabled" to enabled, "restart_stalled_cameras" to restart, "exit_on_runtime_stall" to exitStall, "stall_secs" to (stall.toLongOrNull() ?: 30), "hw_watchdog" to hw, "hw_timeout_s" to (hwTimeout.toIntOrNull() ?: 15), "temp_warn_c" to (temp.toFloatOrNull() ?: 80f)))
                        }
                    }) { Text(t("Запази", "Save")) }
                    MsgView(m)
                }
            }
            Section(t("Защита на SD картата", "SD card protection")) {
                KV(t("Предупреждения", "Warnings"), sd.arr("warnings").mapNotNull { it.prim() }.joinToString(", ").ifEmpty { "—" })
                KV("rootfs", sd.obj("rootfs")?.let { "${it.str("fstype")} ro=${it.bool("read_only")}" })
                KV(t("Последен запис на CONFIG", "Last CONFIG save"), fmtDate(sd.long("last_config_save")))
            }
            Section(t("RAM буфер и пропуски", "RAM buffer and gaps")) {
                KV("max RAM", "${(rec.long("max_ram_bytes") ?: 0) / 1_048_576} MiB")
                rec.obj("cameras")?.forEach { (id, v) ->
                    val o = v as? JsonObject ?: return@forEach
                    KV(id, "buf ${(o.long("ram_buffer_bytes") ?: 0) / 1024} KiB, gaps ${o.long("gaps")}, dropped ${o.long("dropped_segments")}")
                }
            }
        }
    }
}

@Composable
fun AuditScreen(onBack: () -> Unit) {
    val l = rememberLoad { it.api.getObject("/system/audit") }
    Page(t("Одит", "Audit log"), onBack = onBack) {
        Text(t("Само в RAM на NVR-а – последните 500 записа.", "RAM only on the NVR - last 500 entries."), style = MaterialTheme.typography.bodySmall)
        LoadView(l) { a ->
            a.arr("entries").mapNotNull { it as? JsonObject }.forEach { e ->
                Text("${fmtDate(e.long("ts"))}  ${e.str("user")}  ${e.str("ip")}\n${e.str("action")} ${e.str("detail")}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val l = rememberLoad { it.api.getObject("/system/about") }
    Page(t("За NVR-а", "About the NVR"), onBack = onBack) {
        LoadView(l) { a ->
            val h = a.obj("host")
            KV(t("Версия", "Version"), h?.str("version"))
            KV(t("Архитектура", "Architecture"), h?.str("arch"))
            KV("OS", h?.str("os"))
            KV(t("Модел", "Model"), h?.str("model"))
            KV(t("Порт", "Port"), a.long("port")?.toString())
            KV(t("LAN адреси", "LAN addresses"), a.arr("lan_addresses").mapNotNull { it.prim() }.joinToString(", "))
            KV("SD", a.str("sd_state"))
            Text(t("NVR-ът няма стабилен идентификатор на устройството, затова приложението не може криптографски да потвърди, че директен (HTTP) адрес е същото устройство.", "The NVR has no stable device identifier, so the app cannot cryptographically confirm that a direct (HTTP) address is the same device."), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Generic confirm-then-act helper used by several admin screens. */
@Composable
fun DangerButton(label: String, question: String, onConfirm: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { ask = true }) { Text(label, color = MaterialTheme.colorScheme.error) }
    if (ask) Confirm(label, question, onConfirm = onConfirm, onDismiss = { ask = false })
}
