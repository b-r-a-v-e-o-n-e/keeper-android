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

@OptIn(UnstableApi::class)
@Composable
fun PlaybackScreen() {
    val c = Connector.active.collectAsState().value ?: return
    val ctx = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val camsL = rememberLoad { conn -> Decode.cameras(conn.api.getObject("/cameras")).filter { it.access } }
    var camId by remember { mutableStateOf<String?>(null) }
    var day by remember { mutableStateOf(LocalDate.now(zone)) }
    var hours by remember { mutableFloatStateOf(24f) }
    var viewStart by remember { mutableLongStateOf(0L) }
    var playhead by remember { mutableLongStateOf(0L) }
    var markFrom by remember { mutableStateOf<Long?>(null) }
    var markTo by remember { mutableStateOf<Long?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    var exportPlan by remember { mutableStateOf<Pair<ExportPlan, Pair<Long, Long>>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val bounds = DayMapping.localDayBounds(day, zone)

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
        ExoPlayer.Builder(ctx).setMediaSourceFactory(ProgressiveMediaSource.Factory(RangeDataSource.Factory(c.mediaClient))).build()
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    var playing by remember { mutableStateOf<List<Segment>>(emptyList()) }
    LaunchedEffect(player) {
        while (isActive) {
            val seg = playing.getOrNull(player.currentMediaItemIndex)
            if (seg != null && player.isPlaying) playhead = seg.start + player.currentPosition / 1000
            delay(500)
        }
    }

    fun playAt(at: Long, segs: List<Segment>) {
        val hit = DayMapping.segmentAtOrAfter(segs, at) ?: run { err = t("Няма запис след този момент", "No recording after this moment"); return }
        err = null
        val idx = segs.indexOf(hit.first)
        playing = segs
        player.setMediaItems(segs.map { MediaItem.fromUri(c.url("/cameras/$camId/recordings/file" + KeeperApi.query("path" to it.path))) }, idx, hit.second * 1000)
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.playWhenReady = true
        playhead = at
    }

    Page(t("Записи", "Playback"), onBack = null) {
        LoadView(camsL) { cams ->
            if (cams.isEmpty()) {
                Text(t("Нямате достъп до камери.", "You have no camera access.")); return@LoadView
            }
            if (camId == null) camId = cams.first().id
            Choice(t("Камера", "Camera"), cams.map { it.id to it.name }, camId) { camId = it; player.stop(); playing = emptyList() }
        }
        ButtonRow {
            TextButton(onClick = { day = day.minusDays(1) }) { Text("◀") }
            Text(day.toString())
            TextButton(enabled = day < LocalDate.now(zone), onClick = { day = day.plusDays(1) }) { Text("▶") }
            TextButton(onClick = { day = LocalDate.now(zone) }) { Text(t("Днес", "Today")) }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(KeeperColors.tile)) {
            AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = true } }, modifier = Modifier.fillMaxSize())
        }
        Text("${fmtTime(playhead, zone)}  ·  ${t("скорост", "speed")} ${speed}×", style = MaterialTheme.typography.bodyMedium)
        ButtonRow {
            OutlinedButton(onClick = { player.seekToPreviousMediaItem() }) { Text("⏮") }
            OutlinedButton(onClick = { player.seekToNextMediaItem() }) { Text("⏭") }
            listOf(0.5f, 1f, 2f, 4f, 8f).forEach { s ->
                TextButton(onClick = { speed = s; player.setPlaybackSpeed(s) }) { Text(if (s == speed) "[$s×]" else "$s×") }
            }
        }
        ButtonRow {
            listOf(24f, 12f, 6f, 1f).forEach { h ->
                TextButton(onClick = { hours = h; viewStart = (playhead - (h * 1800).toLong()).coerceIn(bounds.first, bounds.last + 1 - (h * 3600).toLong()) }) { Text(if (h == hours) "[${h.toInt()}h]" else "${h.toInt()}h") }
            }
        }
        LoadView(dayL) { d ->
            val span = (hours * 3600).toLong()
            val start = if (hours >= 24f) bounds.first else viewStart.coerceIn(bounds.first, bounds.last + 1 - span)
            Timeline(d, start, span, playhead, markFrom, markTo, onTap = { at -> playAt(at, d.segments) }, onPan = { dx ->
                if (hours < 24f) viewStart = (start - (dx * span).toLong()).coerceIn(bounds.first, bounds.last + 1 - span)
            })
            Text(t("Зелено: запис · жълто: движение · бяла линия: позиция", "Green: recorded · yellow: motion · white line: position"), style = MaterialTheme.typography.labelSmall)
            if (d.segments.isEmpty()) Text(t("Няма записи за този ден.", "No recordings on this day."))
        }
        ErrorText(err)
        // ------------------------------------------------------------------ export
        Text(t("Експорт", "Export"), style = MaterialTheme.typography.titleMedium)
        ButtonRow {
            OutlinedButton(onClick = { markFrom = playhead }) { Text(t("Начало = ", "Start = ") + (markFrom?.let { fmtTime(it, zone) } ?: "—")) }
            OutlinedButton(onClick = { markTo = playhead }) { Text(t("Край = ", "End = ") + (markTo?.let { fmtTime(it, zone) } ?: "—")) }
        }
        val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        Button(enabled = markFrom != null && markTo != null && camId != null, onClick = {
            val a = minOf(markFrom!!, markTo!!)
            val b = maxOf(markFrom!!, markTo!!)
            if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            scope.launch {
                try {
                    val plan = withContext(Dispatchers.IO) { Decode.exportPlan(c.api.getObject("/cameras/$camId/export/plan" + KeeperApi.query("from" to a, "to" to b))) }
                    exportPlan = plan to (a to b)
                } catch (e: ApiException) {
                    err = describe(e.failure)
                }
            }
        }) { Text(t("Подготви експорт", "Prepare export")) }
    }
    exportPlan?.let { (plan, range) ->
        val cam = camId!!
        AlertDialog(
            onDismissRequest = { exportPlan = null },
            title = { Text(t("Експорт", "Export")) },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text("${fmtTime(range.first, zone)} – ${fmtTime(range.second, zone)}")
                    Text(t("Записано: ${plan.coveredSecs} от ${plan.requestedSecs} s, ${plan.segments} сегмента", "Recorded: ${plan.coveredSecs} of ${plan.requestedSecs} s, ${plan.segments} segments"))
                    Text(t("Размер: ~${plan.bytes / 1_048_576} MiB", "Size: ~${plan.bytes / 1_048_576} MiB"))
                    if (plan.gaps.isNotEmpty()) Text(t("Пропуски (ще бъдат прескочени): ", "Gaps (skipped): ") + plan.gaps.joinToString { "${fmtTime(it.from, zone)}–${fmtTime(it.to, zone)}" })
                    if (c.transport == Transport.TOR || Connector.isMetered(ctx)) Badge(t("Внимание: голям обем през Tor/мобилни данни", "Warning: large download over Tor/metered network"), KeeperColors.warn)
                    Text(t("Файлът е fMP4 и не може да се продължи при прекъсване.", "The file is fragmented MP4 and cannot be resumed if interrupted."), style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Button(enabled = plan.segments > 0, onClick = {
                    ExportService.start(ctx, cam, range.first, range.second, plan.bytes)
                    exportPlan = null
                }) { Text(t("Изтегли", "Download")) }
            },
            dismissButton = { TextButton(onClick = { exportPlan = null }) { Text(t("Отказ", "Cancel")) } },
        )
    }
}

/** 24/12/6/1 h timeline: recorded coverage, smoothed motion activity over the raw values, playhead, export marks. */
@Composable
private fun Timeline(d: DayData, start: Long, span: Long, playhead: Long, markFrom: Long?, markTo: Long?, onTap: (Long) -> Unit, onPan: (Float) -> Unit) {
    val cover = Coverage.intervals(d.segments, start, start + span)
    val pts = d.activity.filter { it.first in start until start + span }
    val smooth = ActivitySeries.smooth(pts.map { it.second }, radius = 4)
    Canvas(
        Modifier.fillMaxWidth().height(90.dp).background(Color(0xFF15181B))
            .pointerInput(start, span) { detectTapGestures { o -> onTap(start + (o.x / size.width * span).toLong()) } }
            .pointerInput(start, span) { detectHorizontalDragGestures { _, dx -> onPan(dx / size.width) } },
    ) {
        val w = size.width
        val h = size.height
        fun x(t: Long) = ((t - start).toFloat() / span) * w
        cover.forEach { r -> drawRect(KeeperColors.accentDark, Offset(x(r.first), 0f), Size((x(r.last + 1) - x(r.first)).coerceAtLeast(1f), h * 0.25f)) }
        pts.forEach { (t, v) -> if (v > 0) drawRect(KeeperColors.warn.copy(alpha = 0.35f), Offset(x(t), h - h * 0.7f * v / 254f), Size(maxOf(1f, w * 30f / span), h * 0.7f * v / 254f)) }
        if (smooth.size > 1) {
            val p = Path()
            var started = false
            pts.forEachIndexed { i, (t, _) ->
                val v = smooth[i] ?: return@forEachIndexed
                val px = x(t)
                val py = h - h * 0.7f * (v / 254f).toFloat()
                if (!started) {
                    p.moveTo(px, py); started = true
                } else p.lineTo(px, py)
            }
            drawPath(p, KeeperColors.warn, style = Stroke(width = 2f))
        }
        val hourStep = if (span <= 3600) 600L else 3600L
        var tick = start - start % hourStep + hourStep
        while (tick < start + span) {
            drawLine(Color.DarkGray, Offset(x(tick), h * 0.25f), Offset(x(tick), h), strokeWidth = 1f)
            tick += hourStep
        }
        markFrom?.let { drawLine(Color.Cyan, Offset(x(it), 0f), Offset(x(it), h), strokeWidth = 3f) }
        markTo?.let { drawLine(Color.Magenta, Offset(x(it), 0f), Offset(x(it), h), strokeWidth = 3f) }
        if (playhead in start until start + span) drawLine(Color.White, Offset(x(playhead), 0f), Offset(x(playhead), h), strokeWidth = 2f)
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
