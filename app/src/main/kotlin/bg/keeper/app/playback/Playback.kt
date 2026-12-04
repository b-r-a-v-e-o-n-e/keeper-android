package bg.keeper.app.playback

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import bg.keeper.app.ui.KI
import bg.keeper.app.ui.KIcon
import bg.keeper.app.ui.KTopBar
import bg.keeper.app.ui.Load
import bg.keeper.app.ui.RoundAction
import bg.keeper.app.ui.theme.LocalKeeper
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import bg.keeper.app.Keeper
import bg.keeper.app.MainActivity
import bg.keeper.app.R
import bg.keeper.app.net.Connector
import bg.keeper.app.net.RangeDataSource
import bg.keeper.app.net.describe
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.ErrorText
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.address.Transport
import bg.keeper.core.api.ApiException
import bg.keeper.core.api.KeeperApi
import bg.keeper.core.media.ExportDownload
import bg.keeper.core.model.Decode
import bg.keeper.core.model.ExportPlan
import bg.keeper.core.model.Segment
import bg.keeper.core.playback.ActivitySeries
import bg.keeper.core.playback.ActivityWindow
import bg.keeper.core.playback.Coverage
import bg.keeper.core.playback.DayMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private class DayData(val segments: List<Segment>, val activity: List<Pair<Long, Int>>)

private val HM = DateTimeFormatter.ofPattern("HH:mm:ss")

fun fmtTime(t: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochSecond(t).atZone(zone).format(HM)

private val ZOOMS = listOf(24 * 3600L, 12 * 3600L, 6 * 3600L, 2 * 3600L, 3600L, 1800L, 600L)
private val SPEEDS = listOf(1f, 2f, 4f, 8f, 0.5f)

/**
 * Playback like the reference app: video on top, round controls, a ruler you drag under a fixed red needle,
 * +/- zoom, and a month calendar that marks the days with recordings.
 */
@OptIn(UnstableApi::class)
@Composable
fun PlaybackScreen(onBack: () -> Unit, startCamera: String? = null) {
    val c = Connector.active.collectAsState().value ?: return
    val ctx = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val x = LocalKeeper.current
    val scope = rememberCoroutineScope()
    val camsL = rememberLoad { conn -> Decode.cameras(conn.api.getObject("/cameras")).filter { it.access } }
    var camId by remember { mutableStateOf(startCamera) }
    var day by remember { mutableStateOf(LocalDate.now(zone)) }
    var zoom by remember { mutableIntStateOf(2) }
    var center by remember { mutableLongStateOf(Instant.now().epochSecond - 600) }
    var playhead by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var muted by remember { mutableStateOf(true) }
    var showCal by remember { mutableStateOf(false) }
    var exportAsk by remember { mutableStateOf(false) }
    var exportPlan by remember { mutableStateOf<Pair<ExportPlan, Pair<Long, Long>>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var camMenu by remember { mutableStateOf(false) }
    val bounds = DayMapping.localDayBounds(day, zone)
    val span = ZOOMS[zoom]

    val dayL = rememberLoad(camId, day) { conn ->
        val id = camId ?: return@rememberLoad DayData(emptyList(), emptyList())
        val from = bounds.first
        val to = bounds.last + 1
        val days = DayMapping.utcDaysToQuery(from, to)
        val lists = days.map { d -> Decode.segments(conn.api.getObject("/cameras/$id/recordings" + KeeperApi.query("date" to d))) }
        val act = days.drop(1).associateWith { d -> Decode.activity(conn.api.getObject("/cameras/$id/activity" + KeeperApi.query("date" to d))).values }
        DayData(DayMapping.mergeForWindow(lists, from, to), ActivityWindow.points(act, from, to))
    }
    val player = remember {
        ExoPlayer.Builder(ctx).setMediaSourceFactory(ProgressiveMediaSource.Factory(RangeDataSource.Factory(c.mediaClient))).build().apply { volume = 0f }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    var playing by remember { mutableStateOf<List<Segment>>(emptyList()) }
    var isPlaying by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (isActive) {
            val seg = playing.getOrNull(player.currentMediaItemIndex)
            isPlaying = player.isPlaying
            if (seg != null && player.isPlaying) {
                playhead = seg.start + player.currentPosition / 1000
                if (!dragging) center = playhead
            }
            delay(500)
        }
    }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }

    fun playAt(at: Long, segs: List<Segment>) {
        val hit = DayMapping.segmentAtOrAfter(segs, at) ?: run {
            err = t("Няма запис след този момент", "No recording after this moment"); player.pause(); return
        }
        err = null
        val idx = segs.indexOf(hit.first)
        playing = segs
        player.setMediaItems(segs.map { MediaItem.fromUri(c.url("/cameras/$camId/recordings/file" + KeeperApi.query("path" to it.path))) }, idx, hit.second * 1000)
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.playWhenReady = true
        playhead = hit.first.start + hit.second
        center = playhead
    }

    // A new day or camera: put the needle on the first recording of that day (unless it is already inside).
    LaunchedEffect(dayL.value) {
        val d = (dayL.value as? Load.Ok)?.value ?: return@LaunchedEffect
        if (center !in bounds) center = d.segments.minOfOrNull { it.start } ?: (bounds.first + 12 * 3600)
    }

    Scaffold(
        topBar = {
            KTopBar(
                title = t("Записи", "Playback"),
                onBack = onBack,
                actions = {
                    val cams = (camsL.value as? Load.Ok)?.value.orEmpty()
                    Box {
                        TextButton(onClick = { camMenu = true }) {
                            Text((cams.firstOrNull { it.id == camId }?.name ?: "—") + " ▾", maxLines = 1)
                        }
                        DropdownMenu(expanded = camMenu, onDismissRequest = { camMenu = false }) {
                            cams.forEach { cam ->
                                DropdownMenuItem(text = { Text(cam.name) }, onClick = {
                                    camMenu = false; camId = cam.id; player.stop(); playing = emptyList()
                                })
                            }
                        }
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState())) {
            LoadView(camsL) { cams ->
                if (cams.isEmpty()) {
                    Text(t("Нямате достъп до камери.", "You have no camera access."), Modifier.padding(16.dp)); return@LoadView
                }
                if (camId == null || cams.none { it.id == camId }) camId = cams.first().id
            }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = false } }, modifier = Modifier.fillMaxSize())
                if (playing.isEmpty()) {
                    Text(t("Плъзнете линията и натиснете ▶", "Drag the ruler and press ▶"), color = Color.LightGray, modifier = Modifier.align(Alignment.Center))
                }
            }
            // ---- round controls
            Row(Modifier.fillMaxWidth().background(x.card).padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundAction(KI.DOWNLOAD, t("Експорт", "Export"), onClick = { exportAsk = true }, enabled = camId != null)
                RoundAction(if (isPlaying) KI.PAUSE else KI.PLAY, if (isPlaying) t("Пауза", "Pause") else t("Пусни", "Play"), onClick = {
                    val d = (dayL.value as? Load.Ok)?.value
                    when {
                        isPlaying -> player.pause()
                        playing.isNotEmpty() && kotlin.math.abs(center - playhead) < 2 -> player.play()
                        d != null -> playAt(center, d.segments)
                    }
                })
                SpeedAction(speed) {
                    speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size]
                    player.setPlaybackSpeed(speed)
                }
                RoundAction(if (muted) KI.AUDIO_OFF else KI.AUDIO_ON, t("Звук", "Voice"), onClick = { muted = !muted }, active = !muted)
                RoundAction(KI.CALENDAR, t("Дата", "Date"), onClick = { showCal = !showCal }, active = showCal)
            }
            ErrorText(err)
            // ---- ruler
            Column(Modifier.fillMaxWidth().background(x.card).padding(top = 14.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { day = day.minusDays(1) }) { Text("◀") }
                    Text(
                        day.toString(), style = MaterialTheme.typography.titleMedium, textDecoration = TextDecoration.Underline,
                        modifier = Modifier.weight(1f).clickable { showCal = !showCal }, textAlign = TextAlign.Center,
                    )
                    Text(fmtTime(center, zone), style = MaterialTheme.typography.titleMedium, textDecoration = TextDecoration.Underline, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    TextButton(enabled = day < LocalDate.now(zone), onClick = { day = day.plusDays(1) }) { Text("▶") }
                }
                when (val v = dayL.value) {
                    is Load.Ok -> Ruler(
                        v.value, center, span, bounds,
                        onDragStart = { dragging = true },
                        onDrag = { dt -> center = (center - dt).coerceIn(bounds.first, bounds.last) },
                        onDragEnd = { dragging = false; playAt(center, v.value.segments) },
                        onTap = { at -> center = at.coerceIn(bounds.first, bounds.last); playAt(center, v.value.segments) },
                    )
                    is Load.Err -> Column(Modifier.padding(16.dp)) {
                        ErrorText(v.message)
                        TextButton(onClick = { dayL.reload() }) { Text(t("Опитай пак", "Retry")) }
                    }
                    Load.Loading -> Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = zoom < ZOOMS.size - 1, onClick = { zoom++ }) { KIcon(KI.ZOOM_IN, MaterialTheme.colorScheme.onSurfaceVariant, size = 30.dp) }
                    Text(
                        zoomLabel(span) + " · " + t("синьо: запис, жълто: движение", "blue: recorded, yellow: motion"),
                        Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(enabled = zoom > 0, onClick = { zoom-- }) { KIcon(KI.ZOOM_OUT, MaterialTheme.colorScheme.onSurfaceVariant, size = 30.dp) }
                }
                if ((dayL.value as? Load.Ok)?.value?.segments?.isEmpty() == true) {
                    Text(t("Няма записи за този ден.", "No recordings on this day."), Modifier.padding(start = 16.dp, bottom = 10.dp))
                }
            }
            if (showCal) {
                camId?.let { id ->
                    RecordingCalendar(id, day, zone) { picked -> day = picked; showCal = false; player.stop(); playing = emptyList() }
                }
            }
        }
    }

    if (exportAsk) {
        ExportAskDialog(center, zone, onDismiss = { exportAsk = false }) { a, b ->
            exportAsk = false
            scope.launch {
                try {
                    val plan = withContext(Dispatchers.IO) { Decode.exportPlan(c.api.getObject("/cameras/$camId/export/plan" + KeeperApi.query("from" to a, "to" to b))) }
                    exportPlan = plan to (a to b)
                } catch (e: ApiException) {
                    err = describe(e.failure)
                }
            }
        }
    }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    exportPlan?.let { (plan, range) ->
        val cam = camId!!
        AlertDialog(
            onDismissRequest = { exportPlan = null },
            title = { Text(t("Експорт", "Export")) },
            text = {
                Column {
                    Text("${fmtTime(range.first, zone)} – ${fmtTime(range.second, zone)}")
                    Text(t("Записано: ${plan.coveredSecs} от ${plan.requestedSecs} s, ${plan.segments} сегмента", "Recorded: ${plan.coveredSecs} of ${plan.requestedSecs} s, ${plan.segments} segments"))
                    Text(t("Размер: ~${plan.bytes / 1_048_576} MiB", "Size: ~${plan.bytes / 1_048_576} MiB"))
                    if (plan.gaps.isNotEmpty()) Text(t("Пропуски (ще бъдат прескочени): ", "Gaps (skipped): ") + plan.gaps.joinToString { "${fmtTime(it.from, zone)}–${fmtTime(it.to, zone)}" })
                    if (c.transport == Transport.TOR || Connector.isMetered(ctx)) Badge(t("Внимание: голям обем през Tor/мобилни данни", "Warning: large download over Tor/metered network"), KeeperColors.warn)
                    Text(t("Файлът е fMP4 и не може да се продължи при прекъсване. Ще се появи във „Файлове“.", "The file is fragmented MP4 and cannot be resumed if interrupted. It will appear in Files."), style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Button(enabled = plan.segments > 0, onClick = {
                    if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                    ExportService.start(ctx, cam, range.first, range.second, plan.bytes)
                    exportPlan = null
                }) { Text(t("Изтегли", "Download")) }
            },
            dismissButton = { TextButton(onClick = { exportPlan = null }) { Text(t("Отказ", "Cancel")) } },
        )
    }
}

private fun zoomLabel(span: Long) = if (span >= 3600) "${span / 3600} h" else "${span / 60} min"

@Composable
private fun SpeedAction(speed: Float, onClick: () -> Unit) {
    val col = MaterialTheme.colorScheme.onSurface
    Column(Modifier.clickable(onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(52.dp).clip(CircleShape).border(1.3.dp, col, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (speed < 1f) "½X" else "${speed.toInt()}X", color = col, style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(4.dp))
        Text(t("Скорост", "Speed"), style = MaterialTheme.typography.labelMedium, color = col)
    }
}

/** Export from the needle position: pick a length. */
@Composable
private fun ExportAskDialog(from: Long, zone: ZoneId, onDismiss: () -> Unit, onPick: (Long, Long) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Експорт от ${fmtTime(from, zone)}", "Export from ${fmtTime(from, zone)}")) },
        text = {
            Column {
                listOf(1, 5, 10, 30, 60).forEach { min ->
                    TextButton(onClick = { onPick(from, from + min * 60L) }, modifier = Modifier.fillMaxWidth()) {
                        Text(t("$min мин", "$min min"), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Отказ", "Cancel")) } },
    )
}

/** The draggable ruler: recorded time in blue, motion in yellow, hour labels, fixed red needle in the middle. */
@Composable
private fun Ruler(
    d: DayData,
    center: Long,
    span: Long,
    bounds: LongRange,
    onDragStart: () -> Unit,
    onDrag: (Long) -> Unit,
    onDragEnd: () -> Unit,
    onTap: (Long) -> Unit,
) {
    val x = LocalKeeper.current
    val tm = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val zone = remember { ZoneId.systemDefault() }
    val from = center - span / 2
    val to = center + span / 2
    val cover = Coverage.intervals(d.segments, maxOf(from, bounds.first), minOf(to, bounds.last + 1))
    val pts = d.activity.filter { it.first in from until to }
    val step = when {
        span >= 12 * 3600 -> 7200L
        span >= 6 * 3600 -> 3600L
        span >= 2 * 3600 -> 1800L
        span >= 3600 -> 900L
        span >= 1800 -> 300L
        else -> 120L
    }
    // Gesture detectors live across recompositions (the needle moves while dragging): read the latest values.
    val fromNow = rememberUpdatedState(from)
    val dragStart = rememberUpdatedState(onDragStart)
    val drag = rememberUpdatedState(onDrag)
    val dragEnd = rememberUpdatedState(onDragEnd)
    val tap = rememberUpdatedState(onTap)
    Canvas(
        Modifier.fillMaxWidth().height(110.dp).background(x.timelineBg)
            .pointerInput(span) {
                detectHorizontalDragGestures(
                    onDragStart = { dragStart.value() },
                    onDragEnd = { dragEnd.value() },
                    onDragCancel = { dragEnd.value() },
                    onHorizontalDrag = { _, dx -> drag.value((dx / size.width * span).toLong()) },
                )
            }
            .pointerInput(span) { detectTapGestures { o -> tap.value(fromNow.value + (o.x / size.width * span).toLong()) } },
    ) {
        val w = size.width
        val h = size.height
        fun px(t: Long) = (t - from).toFloat() / span * w
        // outside the day
        if (bounds.first > from) drawRect(Color.Gray.copy(alpha = 0.25f), Offset(0f, 0f), Size(px(bounds.first), h))
        if (bounds.last + 1 < to) drawRect(Color.Gray.copy(alpha = 0.25f), Offset(px(bounds.last + 1), 0f), Size(w - px(bounds.last + 1), h))
        // recorded
        cover.forEach { r -> drawRect(x.timelineRec, Offset(px(r.first), 0f), Size((px(r.last + 1) - px(r.first)).coerceAtLeast(1f), h * 0.62f)) }
        // motion
        pts.forEach { (t, v) ->
            if (v > 0) {
                val bh = h * 0.2f * v / 254f
                drawRect(KeeperColors.warn, Offset(px(t), h * 0.62f - bh), Size(maxOf(1.5f, w * 30f / span), bh))
            }
        }
        // ticks + labels
        drawLine(labelColor.copy(alpha = 0.5f), Offset(0f, h * 0.62f), Offset(w, h * 0.62f), 1f)
        var tick = from - Math.floorMod(from + zone.rules.getOffset(Instant.ofEpochSecond(from)).totalSeconds, step) + step
        while (tick < to) {
            val tx = px(tick)
            drawLine(labelColor, Offset(tx, h * 0.62f), Offset(tx, h * 0.74f), 1.5f)
            val label = tm.measure(fmtTime(tick, zone), TextStyle(color = labelColor, fontSize = 10.sp))
            drawText(label, topLeft = Offset(tx - label.size.width / 2f, h * 0.78f))
            tick += step
        }
        // needle
        drawLine(KeeperColors.rec, Offset(w / 2, 0f), Offset(w / 2, h * 0.74f), 3f)
        val tri = Path().apply { moveTo(w / 2 - 9f, 0f); lineTo(w / 2 + 9f, 0f); lineTo(w / 2, 10f); close() }
        drawPath(tri, Color.White)
    }
}

/** Month view; days with recordings (for this camera) are filled blue, today is circled orange. */
@Composable
private fun RecordingCalendar(camId: String, selected: LocalDate, zone: ZoneId, onPick: (LocalDate) -> Unit) {
    val c = Connector.active.collectAsState().value ?: return
    val x = LocalKeeper.current
    var month by remember { mutableStateOf(java.time.YearMonth.from(selected)) }
    val has = remember(camId) { androidx.compose.runtime.mutableStateMapOf<LocalDate, Boolean>() }
    val today = LocalDate.now(zone)
    LaunchedEffect(camId, month) {
        val days = (1..month.lengthOfMonth()).map { month.atDay(it) }.filter { it <= today && it !in has }
        val parallel = if (c.transport == Transport.TOR) 1 else 4
        days.chunked(parallel).forEach { batch ->
            val res = withContext(Dispatchers.IO) {
                batch.map { d ->
                    async {
                        d to try {
                            Decode.segments(c.api.getObject("/cameras/$camId/recordings" + KeeperApi.query("date" to d.toString()))).isNotEmpty()
                        } catch (_: Exception) {
                            false
                        }
                    }
                }.awaitAll()
            }
            res.forEach { (d, v) -> has[d] = v }
        }
    }
    Column(Modifier.fillMaxWidth().background(x.card).padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { month = month.minusMonths(1) }) { Text("◀", color = MaterialTheme.colorScheme.primary) }
            Text("%d-%02d".format(month.year, month.monthValue), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            TextButton(enabled = month < java.time.YearMonth.from(today), onClick = { month = month.plusMonths(1) }) { Text("▶", color = MaterialTheme.colorScheme.primary) }
        }
        val names = if (bg.keeper.app.L.bg) listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Нд") else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        Row(Modifier.fillMaxWidth()) { names.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Bold) } }
        val first = month.atDay(1)
        val lead = first.dayOfWeek.value - 1 // Monday first
        val cells = (0 until 42).map { i -> first.plusDays((i - lead).toLong()) }
        cells.chunked(7).forEach { week ->
            if (week.all { it.month != month.month } && week.first() > first) return@forEach
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                week.forEach { d ->
                    val inMonth = d.month == month.month
                    val rec = has[d] == true
                    val bgc = when {
                        d == selected -> MaterialTheme.colorScheme.primary
                        rec && inMonth -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (inMonth) 0.6f else 0.25f)
                    }
                    Box(Modifier.weight(1f).padding(3.dp).aspectRatio(1.2f), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.fillMaxSize().clip(if (d == today) CircleShape else RoundedCornerShape(3.dp))
                                .background(if (d == today && d != selected) KeeperColors.today else bgc)
                                .clickable(enabled = inMonth && d <= today) { onPick(d) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${d.dayOfMonth}",
                                color = when {
                                    d == selected || d == today || (rec && inMonth) -> Color.White
                                    inMonth -> MaterialTheme.colorScheme.onSurface
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                            )
                        }
                    }
                }
            }
        }
        Text(
            t("Синьо: има записи (по UTC дата на NVR-а). Оранжево: днес.", "Blue: has recordings (by the NVR's UTC date). Orange: today."),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ------------------------------------------------------------------------------------------------- export service

/**
 * Downloads `/cameras/{id}/export` (fMP4 stream, no Content-Length, no Range) into Movies/KEEPER through MediaStore,
 * with a progress notification estimated from the export plan and a Cancel action. Uses the active connection's
 * transport (works over Tor/Yggdrasil too).
 */
class ExportService : Service() {
    companion object {
        private const val ACTION_CANCEL = "bg.keeper.EXPORT_CANCEL"

        fun start(ctx: Context, cam: String, from: Long, to: Long, planBytes: Long) {
            val i = Intent(ctx, ExportService::class.java).putExtra("cam", cam).putExtra("from", from).putExtra("to", to).putExtra("bytes", planBytes)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("InlinedApi", "MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            job?.cancel(); stopSelf(); return START_NOT_STICKY
        }
        val cam = intent?.getStringExtra("cam") ?: return START_NOT_STICKY
        val from = intent.getLongExtra("from", 0)
        val to = intent.getLongExtra("to", 0)
        val planBytes = intent.getLongExtra("bytes", 0)
        val nm = getSystemService(NotificationManager::class.java)
        fun note(text: String, progress: Double?, ongoing: Boolean): Notification {
            val b = Notification.Builder(this, Keeper.CH_EXPORT)
                .setSmallIcon(R.drawable.ic_keeper)
                .setContentTitle(t("Експорт на запис", "Recording export"))
                .setContentText(text)
                .setOngoing(ongoing)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            if (ongoing) {
                val cancel = PendingIntent.getService(this, 2, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
                b.addAction(Notification.Action.Builder(null, t("Отказ", "Cancel"), cancel).build())
                if (progress != null) b.setProgress(100, (progress * 100).toInt(), false) else b.setProgress(0, 0, true)
            }
            return b.build()
        }
        val first = note(t("Започва…", "Starting…"), null, true)
        if (Build.VERSION.SDK_INT >= 34) startForeground(3, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(3, first)
        val conn = Connector.active.value
        if (conn == null) {
            nm.notify(4, note(t("Няма връзка с NVR", "Not connected to the NVR"), null, false)); stopSelf(); return START_NOT_STICKY
        }
        job = scope.launch {
            var uri: android.net.Uri? = null
            val result = try {
                val req = Request.Builder().url(conn.url("/cameras/$cam/export" + KeeperApi.query("from" to from, "to" to to))).build()
                conn.mediaClient.newCall(req).execute().use { r ->
                    if (r.code != 200) {
                        val code = try { (kotlinx.serialization.json.Json.parseToJsonElement(r.body.string()) as? kotlinx.serialization.json.JsonObject)?.get("error")?.toString() } catch (_: Exception) { null }
                        error(if (r.code == 429) t("Вече вървят 2 експорта", "Two exports already running") else "HTTP ${r.code} ${code ?: ""}")
                    }
                    val name = ExportDownload.fileName(r.header("Content-Disposition"), "keeper_export_$from.mp4")
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, name)
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/KEEPER")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                    uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore")
                    contentResolver.openOutputStream(uri!!)!!.use { out ->
                        val input = r.body.byteStream()
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        var lastNote = 0L
                        while (isActive) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            total += n
                            if (System.currentTimeMillis() - lastNote > 1000) {
                                lastNote = System.currentTimeMillis()
                                nm.notify(3, note("${total / 1_048_576} MiB", ExportDownload.estimatedProgress(total, planBytes), true))
                            }
                        }
                        if (!isActive) error(t("Отказано", "Cancelled"))
                    }
                    contentResolver.update(uri!!, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                    t("Записано в Movies/KEEPER/$name", "Saved to Movies/KEEPER/$name")
                }
            } catch (e: Exception) {
                uri?.let { contentResolver.delete(it, null, null) }
                t("Експортът не успя: ", "Export failed: ") + (e.message ?: e.javaClass.simpleName)
            }
            nm.notify(4, note(result, null, false))
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }
}
