package bg.keeper.app.home

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import bg.keeper.app.devices.transportLabel
import bg.keeper.app.net.Connector
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.KV
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.Section
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.address.Transport
import bg.keeper.core.model.Role
import bg.keeper.core.model.arr
import bg.keeper.core.model.bool
import bg.keeper.core.model.long
import bg.keeper.core.model.obj
import bg.keeper.core.model.str
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private class HomeData(val status: JsonObject, val recorder: JsonObject, val storage: JsonObject, val watchdog: JsonObject?, val cams: JsonObject)

@Composable
fun HomeScreen(onBack: () -> Unit) {
    val c = Connector.active.collectAsState().value ?: return
    val role = c.me?.user?.role ?: Role.VIEWER
    val l = rememberLoad { conn ->
        HomeData(
            status = conn.api.getObject("/system/status"),
            recorder = conn.api.getObject("/recorder/status"),
            storage = conn.api.getObject("/storage/status"),
            watchdog = if (role.atLeast(Role.OPERATOR)) conn.api.getObject("/system/watchdog") else null,
            cams = conn.api.getObject("/cameras"),
        )
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000); l.reload()
        }
    }
    Page(c.device.name, onBack = onBack, actions = {
        OutlinedButton(onClick = { Connector.disconnect() }) { Text(t("Изход", "Sign out")) }
    }) {
        Section(t("Връзка", "Connection")) {
            KV(t("Потребител", "User"), "${c.me?.user?.username} (${c.me?.user?.role?.name?.lowercase()})")
            KV(t("Транспорт", "Transport"), transportLabel(c.transport))
            KV("NVR", c.about?.version?.let { "KEEPER $it" })
            if (c.transport == Transport.DIRECT && !c.device.address.transportEncrypted) {
                Badge(t("Връзката е некриптирана (HTTP). Използвайте Tor/Yggdrasil извън дома.", "This connection is unencrypted (HTTP). Use Tor/Yggdrasil outside home."), KeeperColors.warn)
            }
            if (c.about?.version != null && !c.about!!.version!!.startsWith("0.6")) {
                Badge(t("Приложението е проверено с NVR 0.6 – тази версия може да се различава", "The app was checked against NVR 0.6 - this version may differ"), KeeperColors.warn)
            }
        }
        LoadView(l) { d ->
            val m = d.status.obj("metrics")
            Section(t("Система", "System")) {
                KV("CPU", m?.long("cpu_percent")?.let { "$it %" } ?: m?.get("cpu_percent")?.toString())
                KV(t("Памет", "Memory"), m?.let { "${(it.long("mem_available_kb") ?: 0) / 1024} / ${(it.long("mem_total_kb") ?: 0) / 1024} MiB" })
                KV(t("Температура", "Temperature"), m?.get("temperature_c")?.let { (it as? JsonPrimitive)?.content?.takeIf { v -> v != "null" }?.let { v -> "$v °C" } })
                KV(t("Работи от", "Uptime"), m?.long("uptime_secs")?.let { fmtDuration(it) })
                KV(t("Сесии", "Sessions"), d.status.long("sessions")?.toString())
                KV(t("Активни банове", "Active bans"), d.status.obj("intrusion")?.long("active_bans")?.toString())
                val sd = d.status.arr("sd_warnings").mapNotNull { (it as? JsonPrimitive)?.content }
                if (sd.isNotEmpty()) Badge("SD: " + sd.joinToString(", "), KeeperColors.warn)
            }
            val cams = d.cams.arr("cameras").mapNotNull { it as? JsonObject }
            val online = cams.count { it.obj("status")?.str("state") == "online" }
            val recording = cams.count { it.obj("status")?.bool("recording") == true }
            Section(t("Камери и запис", "Cameras and recording")) {
                KV(t("Камери", "Cameras"), "${cams.size}")
                KV(t("Онлайн", "Online"), "$online")
                KV(t("Записват", "Recording"), "$recording")
                KV(t("Хранилище за запис", "Write target"), d.storage.str("write_target") ?: t("НЯМА", "NONE"))
                KV(t("Хранилища онлайн", "Storage online"), "${d.storage.long("online")} / ${d.storage.long("configured")}")
                d.recorder.str("runtime_error")?.let { Badge(it, KeeperColors.bad) }
                val recCams = d.recorder.obj("cameras")
                recCams?.forEach { (id, v) ->
                    val o = v as? JsonObject ?: return@forEach
                    val gaps = o.long("gaps") ?: 0
                    val dropped = o.long("dropped_segments") ?: 0
                    if (gaps > 0 || dropped > 0) {
                        Badge("$id: " + t("пропуски $gaps, изпуснати $dropped", "gaps $gaps, dropped $dropped"), KeeperColors.warn)
                    }
                }
            }
            d.watchdog?.let { w ->
                Section("Watchdog") {
                    KV(t("Здрав", "Healthy"), if (w.bool("healthy") == true) t("да", "yes") else t("НЕ", "NO"))
                    w.arr("checks").mapNotNull { it as? JsonObject }.forEach { ch ->
                        val state = ch.str("state") ?: ""
                        Text("${if (state == "ok") "✓" else "!"} ${ch.str("id")}: ${ch.str("detail")}", color = if (state == "ok") KeeperColors.ok else KeeperColors.warn)
                    }
                }
            }
        }
    }
}

fun fmtDuration(s: Long): String {
    val d = s / 86_400
    val h = (s % 86_400) / 3600
    val m = (s % 3600) / 60
    return if (d > 0) "${d}d ${h}h" else "${h}h ${m}m"
}
