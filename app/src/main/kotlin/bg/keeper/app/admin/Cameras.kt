package bg.keeper.app.admin

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import bg.keeper.app.LocalNav
import bg.keeper.app.net.Connector
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.Field
import bg.keeper.app.ui.KV
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.MsgView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.Section
import bg.keeper.app.ui.SliderRow
import bg.keeper.app.ui.SwitchRow
import bg.keeper.app.ui.act
import bg.keeper.app.ui.jo
import bg.keeper.app.ui.prim
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.rememberMsg
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.model.CamState
import bg.keeper.core.model.Decode
import bg.keeper.core.model.Role
import bg.keeper.core.model.arr
import bg.keeper.core.model.bool
import bg.keeper.core.model.long
import bg.keeper.core.model.obj
import bg.keeper.core.model.str
import bg.keeper.core.schedule.WeekSchedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.time.DayOfWeek

/** Camera list (tab). Admin can add/edit; others see status. */
@Composable
fun CamerasScreen(onBack: (() -> Unit)?) {
    val nav = LocalNav.current
    val l = rememberLoad { it.api.getObject("/cameras") }
    val admin = role() == Role.ADMIN
    Page(t("Камери", "Cameras"), onBack = onBack) {
        LoadView(l) { list ->
            Decode.cameras(list).forEach { cam ->
                Card(Modifier.fillMaxWidth().clickable(enabled = admin && cam.access) {
                    nav.push { CameraEditScreen(Decode.rawCamera(list, cam.id), onBack = { nav.pop(); l.reload() }) }
                }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(cam.name, style = MaterialTheme.typography.titleMedium)
                        if (!cam.access) Text("NO ACCESS") else {
                            val s = cam.status
                            val col = when (s?.state) {
                                CamState.ONLINE -> KeeperColors.ok
                                CamState.DEGRADED, CamState.STARTING, CamState.CONNECTING -> KeeperColors.warn
                                else -> KeeperColors.bad
                            }
                            Badge("${s?.state?.name?.lowercase() ?: "?"} · ${s?.videoCodec ?: "?"}${if (s?.transcoding == true) " → H.264" else ""} · ${cam.recordMode ?: ""} · ${cam.modeNow ?: ""}", col)
                            if (s?.recording == true) Text(t("● записва", "● recording"), color = KeeperColors.bad)
                            s?.error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            }
            if (admin) Button(onClick = { nav.push { CameraEditScreen(null, onBack = { nav.pop(); l.reload() }) } }) { Text(t("Добави камера", "Add camera")) }
        }
    }
}

private fun JsonObject.s(k: String) = str(k) ?: ""

/** Full camera editor: stream, recording mode + weekly schedule, motion (zones on a snapshot), live transcoding. */
@Composable
fun CameraEditScreen(existing: JsonObject?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val e = existing ?: JsonObject(emptyMap())
    val id = e.str("id")
    var name by remember { mutableStateOf(e.s("name")) }
    var enabled by remember { mutableStateOf(e.bool("enabled") ?: true) }
    var kind by remember { mutableStateOf(e.str("kind") ?: "rtsp") }
    var url by remember { mutableStateOf(e.s("url")) }
    var subUrl by remember { mutableStateOf(e.s("sub_url")) }
    var snapUrl by remember { mutableStateOf(e.s("snapshot_url")) }
    var user by remember { mutableStateOf(e.s("username")) }
    var pass by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf(e.str("rtsp_transport") ?: "auto") }
    var onvif by remember { mutableStateOf(e.s("onvif_endpoint")) }
    var record by remember { mutableStateOf(e.bool("record") ?: true) }
    var seg by remember { mutableStateOf((e.long("segment_secs") ?: 60).toInt()) }
    var retention by remember { mutableStateOf((e.long("retention_days") ?: 7).toString()) }
    var mode by remember { mutableStateOf(e.str("record_mode") ?: "continuous") }
    var schedule by remember { mutableStateOf(WeekSchedule.fromWire(e.arr("schedule").mapNotNull { it.prim()?.toIntOrNull() }) ?: WeekSchedule.filled()) }
    val mo = e.obj("motion") ?: JsonObject(emptyMap())
    var mEnabled by remember { mutableStateOf(mo.bool("enabled") ?: false) }
    var sens by remember { mutableStateOf((mo.long("sensitivity") ?: 50).toFloat()) }
    var minArea by remember { mutableStateOf(mo["min_area"].prim()?.toFloatOrNull() ?: 0.5f) }
    var minDur by remember { mutableStateOf((mo.long("min_duration_ms") ?: 500).toFloat()) }
    var cool by remember { mutableStateOf((mo.long("cooldown_s") ?: 5).toFloat()) }
    var pre by remember { mutableStateOf((mo.long("pre_s") ?: 5).toFloat()) }
    var post by remember { mutableStateOf((mo.long("post_s") ?: 10).toFloat()) }
    val zones = remember { mutableStateListOf<Zone>().apply { addAll(mo.arr("zones").mapNotNull { (it as? JsonObject)?.let(Zone::from) }) } }
    val tc = e.obj("transcode")
    var tcOn by remember { mutableStateOf(tc?.bool("enabled") ?: false) }
    var tcProfile by remember { mutableStateOf(tc?.str("profile") ?: "balanced") }
    val m = rememberMsg()
    var testResult by remember { mutableStateOf<String?>(null) }
    val nav = LocalNav.current

    fun body(): JsonObject = jo(
        "id" to (id ?: ""),
        "name" to name.trim(), "enabled" to enabled, "kind" to kind, "url" to url.trim(), "sub_url" to subUrl.trim(),
        "snapshot_url" to snapUrl.trim(), "username" to user, "password" to pass, "rtsp_transport" to transport,
        "onvif_endpoint" to onvif.trim(), "record" to record, "segment_secs" to seg, "retention_days" to (retention.toIntOrNull() ?: 7),
        "record_mode" to mode, "schedule" to (if (mode == "schedule") schedule.toWire() else emptyList<Int>()),
        "motion" to jo(
            "enabled" to mEnabled, "sensitivity" to sens.toInt(), "min_area" to minArea, "min_duration_ms" to minDur.toInt(),
            "cooldown_s" to cool.toInt(), "pre_s" to pre.toInt(), "post_s" to post.toInt(), "zones" to zones.map { it.json() },
        ),
        "transcode" to jo("enabled" to tcOn, "profile" to tcProfile),
    )

    Page(if (id == null) t("Нова камера", "New camera") else name, onBack = onBack) {
        if (id == null) OutlinedButton(onClick = { nav.push { OnvifScreen(onPick = { u, sub, usr, pw -> url = u; subUrl = sub; user = usr; pass = pw; nav.pop() }, onBack = { nav.pop() }) } }) { Text(t("Търси ONVIF / добави по IP", "ONVIF search / add by IP")) }
        Section(t("Поток", "Stream")) {
            Field(t("Име", "Name"), name, { name = it })
            SwitchRow(t("Включена", "Enabled"), enabled, { enabled = it })
            Choice(t("Вид", "Kind"), listOf("rtsp" to "RTSP", "mjpeg" to "MJPEG", "rtmp" to "RTMP", "hls" to "HLS"), kind) { kind = it }
            Field(t("Основен поток URL (без потребител/парола)", "Main stream URL (no user/password)"), url, { url = it })
            Field(t("Под-поток URL (по избор)", "Sub stream URL (optional)"), subUrl, { subUrl = it })
            Field(t("Snapshot URL (по избор)", "Snapshot URL (optional)"), snapUrl, { snapUrl = it })
            Field(t("Потребител на камерата", "Camera user"), user, { user = it })
            Field(if (e.bool("has_password") == true) t("Парола (празно = без промяна)", "Password (empty = unchanged)") else t("Парола", "Password"), pass, { pass = it }, password = true)
            Choice("RTSP transport", listOf("auto" to "auto", "tcp" to "TCP", "udp" to "UDP"), transport) { transport = it }
            Field("ONVIF endpoint", onvif, { onvif = it })
            OutlinedButton(onClick = {
                m.start(); testResult = null
                scope.act(m.done("")) { conn ->
                    val r = conn.api.send("POST", "/cameras/test", body())
                    fun line(o: JsonObject?) = o?.let { if (it.bool("ok") == true) "OK " + (it.obj("info")?.let { i -> "${i.str("video_codec") ?: ""} ${i.long("width") ?: ""}x${i.long("height") ?: ""}" } ?: "") else t("ГРЕШКА ", "ERROR ") + (it["error"]?.toString() ?: "") } ?: "—"
                    testResult = t("Основен: ", "Main: ") + line(r.obj("main")) + "\n" + t("Под-поток: ", "Sub: ") + line(r.obj("sub"))
                }
            }) { Text(t("Тест на потока", "Test stream")) }
            testResult?.let { Text(it) }
        }
        Section(t("Запис", "Recording")) {
            SwitchRow(t("Записвай", "Record"), record, { record = it })
            Choice(t("Сегмент", "Segment"), listOf(10, 30, 60, 120, 300, 600).map { it to "$it s" }, seg) { seg = it }
            Field(t("Пазене (дни, 0 = завинаги)", "Retention (days, 0 = forever)"), retention, { retention = it.filter(Char::isDigit) }, number = true)
            Choice(t("Режим", "Mode"), listOf("continuous" to t("Непрекъснат", "Continuous"), "motion" to t("По движение", "Motion"), "schedule" to t("По график", "Schedule")), mode) { mode = it }
            if (mode == "schedule") ScheduleEditor(schedule) { schedule = it }
        }
        Section(t("Движение", "Motion")) {
            SwitchRow(t("Детектор (и за събития)", "Detector (also for events)"), mEnabled, { mEnabled = it })
            SliderRow(t("Чувствителност", "Sensitivity"), sens, 1f..100f, format = { "${it.toInt()}" }) { sens = it }
            SliderRow(t("Мин. площ", "Min area"), minArea, 0.05f..50f, format = { "%.2f %%".format(it) }) { minArea = it }
            SliderRow(t("Мин. продължителност", "Min duration"), minDur, 0f..10000f, format = { "${it.toInt()} ms" }) { minDur = it }
            SliderRow("Cooldown", cool, 0f..600f, format = { "${it.toInt()} s" }) { cool = it }
            SliderRow(t("Преди", "Pre"), pre, 0f..30f, format = { "${it.toInt()} s" }) { pre = it }
            SliderRow(t("След", "Post"), post, 0f..300f, format = { "${it.toInt()} s" }) { post = it }
            if (id != null) {
                ZonesEditor(id, zones)
                MotionMeter(id)
            }
        }
        Section(t("Прекодиране на live (H.264)", "Live transcoding (H.264)")) {
            Text(t("Само live изгледът се прекодира; записът остава оригинален. Натоварва процесора на NVR-а постоянно.", "Only the live view is transcoded; recording stays original. Costs NVR CPU all the time."), style = MaterialTheme.typography.bodySmall)
            SwitchRow(t("Включено", "Enabled"), tcOn, { tcOn = it })
            Choice(t("Профил", "Profile"), listOf(
                "quality" to t("Качество (1920px, 4 Mbit/s)", "Quality (1920px, 4 Mbit/s)"),
                "balanced" to t("Баланс (1280px, 15 fps, 1.5 Mbit/s)", "Balanced (1280px, 15 fps, 1.5 Mbit/s)"),
                "light" to t("Лек (960px, 10 fps, 800 kbit/s)", "Light (960px, 10 fps, 800 kbit/s)"),
                "minimal" to t("Минимален (640px, 5 fps, 400 kbit/s)", "Minimal (640px, 5 fps, 400 kbit/s)"),
            ), tcProfile) { tcProfile = it }
        }
        MsgView(m)
        ButtonRow {
            Button(onClick = {
                m.start()
                scope.act({ err -> m.done(t("Запазено", "Saved"))(err); if (err == null) onBack() }) { conn ->
                    if (id == null) conn.api.send("POST", "/cameras", body()) else conn.api.send("PUT", "/cameras/$id", body())
                }
            }) { Text(t("Запази", "Save")) }
            if (id != null) DangerButton(t("Изтрий", "Delete"), t("Да изтрия ли камерата? Записите остават в хранилището.", "Delete this camera? Recordings stay on the storage.")) {
                m.start(); scope.act({ err -> m.done("")(err); if (err == null) onBack() }) { it.api.send("DELETE", "/cameras/$id", null) }
            }
        }
    }
}

/** 7×48 grid in the NVR's local time; tap or drag to paint with the selected mode. */
@Composable
fun ScheduleEditor(s: WeekSchedule, onChange: (WeekSchedule) -> Unit) {
    var brush by remember { mutableIntStateOf(1) }
    val days = listOf(t("Пн", "Mo"), t("Вт", "Tu"), t("Ср", "We"), t("Чт", "Th"), t("Пт", "Fr"), t("Сб", "Sa"), t("Нд", "Su"))
    Text(t("Часовете са в часовата зона на NVR-а (Настройки → Дата и час).", "Hours are in the NVR's time zone (Settings → Date and time)."), style = MaterialTheme.typography.bodySmall)
    Choice(t("Четка", "Brush"), listOf(0 to t("Изкл.", "Off"), 1 to t("Непрекъснат", "Continuous"), 2 to t("Движение", "Motion")), brush) { brush = it }
    var cur by remember { mutableStateOf(s) }
    LaunchedEffect(s) { cur = s }
    Row {
        Column(Modifier.padding(end = 4.dp), verticalArrangement = Arrangement.SpaceEvenly) { days.forEach { Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.height(22.dp)) } }
        Canvas(
            Modifier.fillMaxWidth().height(154.dp)
                .pointerInput(brush) {
                    fun cell(o: Offset): Pair<DayOfWeek, Int>? {
                        val d = (o.y / size.height * 7).toInt()
                        val h = (o.x / size.width * 48).toInt()
                        return if (d in 0..6 && h in 0..47) DayOfWeek.of(d + 1) to h else null
                    }
                    detectTapGestures { o -> cell(o)?.let { (d, h) -> cur = cur.paint(d, h, d, h, brush.toByte()); onChange(cur) } }
                }
                .pointerInput(brush) {
                    fun cell(o: Offset): Pair<DayOfWeek, Int>? {
                        val d = (o.y / size.height * 7).toInt()
                        val h = (o.x / size.width * 48).toInt()
                        return if (d in 0..6 && h in 0..47) DayOfWeek.of(d + 1) to h else null
                    }
                    detectDragGestures(onDragEnd = { onChange(cur) }) { change, _ ->
                        cell(change.position)?.let { (d, h) -> cur = cur.paint(d, h, d, h, brush.toByte()) }
                    }
                },
        ) {
            val cw = size.width / 48
            val ch = size.height / 7
            for (d in 0..6) for (h in 0..47) {
                val v = cur[DayOfWeek.of(d + 1), h]
                val col = when (v.toInt()) {
                    1 -> KeeperColors.accentDark
                    2 -> KeeperColors.warn
                    else -> Color(0xFF2A2F34)
                }
                drawRect(col, Offset(h * cw + 0.5f, d * ch + 0.5f), Size(cw - 1f, ch - 1f))
            }
            for (h in 0..24) drawLine(Color.Black, Offset(h * 2 * cw, 0f), Offset(h * 2 * cw, size.height), strokeWidth = if (h % 6 == 0) 2f else 0.5f)
        }
    }
    Text("0h · 6h · 12h · 18h · 24h", style = MaterialTheme.typography.labelSmall)
}

data class Zone(val kind: String, val x: Float, val y: Float, val w: Float, val h: Float) {
    fun json() = jo("kind" to kind, "x" to x, "y" to y, "w" to w, "h" to h)

    companion object {
        fun from(o: JsonObject) = Zone(o.s("kind").ifEmpty { "include" }, o["x"].prim()?.toFloatOrNull() ?: 0f, o["y"].prim()?.toFloatOrNull() ?: 0f, o["w"].prim()?.toFloatOrNull() ?: 0f, o["h"].prim()?.toFloatOrNull() ?: 0f)
    }
}

/** Draw include/exclude rectangles over a live snapshot (drag = new zone, tap inside = delete). */
@Composable
fun ZonesEditor(camId: String, zones: MutableList<Zone>) {
    var bmp by remember { mutableStateOf<ImageBitmap?>(null) }
    var kind by remember { mutableStateOf("include") }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    LaunchedEffect(camId) {
        val c = Connector.active.value ?: return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) {
            try {
                val b = c.api.getBytes("/cameras/$camId/snapshot").body
                BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
    Text(t("Зони: плъзнете за нова зона, докоснете зона за изтриване (макс. 16)", "Zones: drag to add, tap a zone to delete (max 16)"), style = MaterialTheme.typography.bodySmall)
    Choice(t("Вид зона", "Zone kind"), listOf("include" to t("Включи", "Include"), "exclude" to t("Изключи", "Exclude")), kind) { kind = it }
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(KeeperColors.tile)) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(kind) {
                    detectTapGestures { o ->
                        val x = o.x / size.width
                        val y = o.y / size.height
                        zones.indexOfLast { x in it.x..(it.x + it.w) && y in it.y..(it.y + it.h) }.takeIf { it >= 0 }?.let { zones.removeAt(it) }
                    }
                }
                .pointerInput(kind) {
                    detectDragGestures(
                        onDragStart = { o -> drag = o to o },
                        onDragEnd = {
                            drag?.let { (a, b) ->
                                val x0 = (minOf(a.x, b.x) / size.width).coerceIn(0f, 1f)
                                val y0 = (minOf(a.y, b.y) / size.height).coerceIn(0f, 1f)
                                val x1 = (maxOf(a.x, b.x) / size.width).coerceIn(0f, 1f)
                                val y1 = (maxOf(a.y, b.y) / size.height).coerceIn(0f, 1f)
                                if (x1 - x0 >= 0.01f && y1 - y0 >= 0.01f && zones.size < 16) zones.add(Zone(kind, x0, y0, x1 - x0, y1 - y0))
                            }
                            drag = null
                        },
                    ) { change, _ -> drag = drag?.let { it.first to change.position } }
                },
        ) {
            zones.forEach { z ->
                val col = if (z.kind == "exclude") KeeperColors.bad else KeeperColors.ok
                drawRect(col.copy(alpha = 0.25f), Offset(z.x * size.width, z.y * size.height), Size(z.w * size.width, z.h * size.height))
                drawRect(col, Offset(z.x * size.width, z.y * size.height), Size(z.w * size.width, z.h * size.height), style = Stroke(2f))
            }
            drag?.let { (a, b) -> drawRect(Color.White, Offset(minOf(a.x, b.x), minOf(a.y, b.y)), Size(kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y)), style = Stroke(2f)) }
        }
    }
}

/** Live motion meter from `/cameras/{id}/motion` (polled every second). */
@Composable
fun MotionMeter(camId: String) {
    var score by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(camId) {
        val c = Connector.active.value ?: return@LaunchedEffect
        while (true) {
            score = withContext(Dispatchers.IO) {
                try {
                    val o = c.api.getObject("/cameras/$camId/motion")
                    val s = o.obj("status")
                    if (s == null) t("детекторът не работи", "detector not running") else "score ${s["score"].prim()} · largest ${s["largest"].prim()} · ${if (s.bool("active") == true) t("ДВИЖЕНИЕ", "MOTION") else "—"}"
                } catch (_: Exception) {
                    null
                }
            }
            delay(1_000)
        }
    }
    score?.let { KV(t("Движение сега", "Motion now"), it) }
}

/** ONVIF WS-Discovery + probe by host, same errors as the web UI (Auth / Connect / Fault). */
@Composable
fun OnvifScreen(onPick: (String, String, String, String) -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("admin") }
    var pw by remember { mutableStateOf("") }
    var probe by remember { mutableStateOf<JsonObject?>(null) }
    val m = rememberMsg()
    Page("ONVIF", onBack = onBack) {
        Button(onClick = { m.start(); scope.act(m.done("")) { devices = it.api.send("POST", "/onvif/discover", jo()).arr("devices").mapNotNull { d -> d as? JsonObject } } }) { Text(t("Търси в LAN на NVR-а", "Search the NVR's LAN")) }
        devices.forEach { d ->
            val ep = d.str("xaddr") ?: d.str("host") ?: ""
            TextButton(onClick = { host = ep }) { Text("${d.str("name") ?: ""} ${d.str("hardware") ?: ""}\n$ep") }
        }
        Field(t("Хост или ONVIF URL", "Host or ONVIF URL"), host, { host = it })
        Field(t("Потребител", "User"), user, { user = it })
        Field(t("Парола", "Password"), pw, { pw = it }, password = true)
        Button(onClick = {
            m.start(); probe = null
            scope.act(m.done("")) { probe = it.api.send("POST", "/onvif/probe", jo("endpoint" to host.trim(), "username" to user, "password" to pw)) }
        }) { Text(t("Провери", "Probe")) }
        MsgView(m)
        probe?.let { p ->
            if (p.bool("ok") == true) {
                // suggested = indexes into probe.profiles (onvif::suggest)
                val profiles = p.obj("probe")?.arr("profiles")?.mapNotNull { it as? JsonObject }.orEmpty()
                val sug = p.obj("suggested")
                val main = sug?.long("main")?.toInt()?.let { profiles.getOrNull(it)?.str("stream_uri") } ?: ""
                val sub = sug?.long("sub")?.toInt()?.let { profiles.getOrNull(it)?.str("stream_uri") } ?: ""
                KV(t("Основен", "Main"), main)
                KV(t("Под-поток", "Sub"), sub)
                Button(onClick = { onPick(main, sub, user, pw) }) { Text(t("Използвай", "Use")) }
            } else {
                Text(when (p.str("error")) {
                    "Auth" -> t("Камерата отказа потребител/парола", "The camera refused the user/password")
                    "Connect" -> t("Камерата не отговаря", "The camera does not answer")
                    else -> t("ONVIF грешка", "ONVIF fault")
                }, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
