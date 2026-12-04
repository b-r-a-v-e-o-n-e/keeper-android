package bg.keeper.app.live

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import bg.keeper.app.Keeper
import bg.keeper.app.LocalNav
import bg.keeper.app.net.Connection
import bg.keeper.app.net.Connector
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ButtonRow
import bg.keeper.app.ui.Choice
import bg.keeper.app.ui.ErrorText
import bg.keeper.app.ui.LoadView
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.act
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.rememberMsg
import bg.keeper.app.ui.MsgView
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.core.address.Transport
import bg.keeper.core.model.CamState
import bg.keeper.core.model.CameraItem
import bg.keeper.core.model.Decode
import bg.keeper.core.model.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.ceil
import kotlin.math.sqrt

val LAYOUTS = listOf(1, 4, 9, 16, 25, 36)

@Composable
fun LiveScreen() {
    val c = Connector.active.collectAsState().value ?: return
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val l = rememberLoad { conn -> Decode.cameras(conn.api.getObject("/cameras")) }
    var layout by remember { mutableIntStateOf(c.device.liveLayout.takeIf { it in LAYOUTS } ?: 4) }
    var page by remember { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf<String?>(null) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000); l.reload()
        }
    }
    Page(t("На живо", "Live"), onBack = null) {
        if (Connector.isMetered(ctx)) Badge(t("Мобилни данни: live видеото харчи трафик", "Metered network: live video uses data"), KeeperColors.warn)
        if (c.transport == Transport.TOR) Text(t("Tor: по подразбиране 1 поток наведнъж. Включете прекодиране „Лек/Минимален“ за по-гладка картина.", "Tor: 1 stream at a time by default. Enable \"Light/Minimal\" transcoding for smoother video."), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Choice(t("Оформление", "Layout"), LAYOUTS.map { it to "$it" }, layout) {
                    layout = it; page = 0
                    Keeper.devices.upsert(c.device.copy(liveLayout = it))
                }
            }
        }
        LoadView(l) { cams ->
            val pages = maxOf(1, ceil(cams.size / layout.toDouble()).toInt())
            if (page >= pages) page = 0
            val visible = cams.drop(page * layout).take(layout)
            val playing = if (resumed) c.budget.select(visible.filter { it.access && it.enabled }.map { it.id }, focused) else emptySet()
            if (pages > 1) {
                ButtonRow {
                    TextButton(enabled = page > 0, onClick = { page-- }) { Text("◀") }
                    Text("${page + 1} / $pages")
                    TextButton(enabled = page < pages - 1, onClick = { page++ }) { Text("▶") }
                }
            }
            val cols = ceil(sqrt(layout.toDouble())).toInt()
            visible.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { cam ->
                        Box(Modifier.weight(1f)) {
                            LiveTile(c, cam, play = cam.id in playing, onClick = {
                                focused = cam.id
                                if (cam.access) nav.push { FullscreenLive(cams.filter { it.access }, cam.id, onBack = { nav.pop() }) }
                            })
                        }
                    }
                    repeat(cols - row.size) { Box(Modifier.weight(1f)) { EmptySlot() } }
                }
            }
            val waiting = visible.count { it.access && it.enabled && it.id !in playing }
            if (waiting > 0 && resumed) Text(t("$waiting камери чакат (лимит ${c.budget.limit} потока за този транспорт) – докоснете камера", "$waiting cameras paused (limit ${c.budget.limit} streams on this transport) - tap a camera"), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EmptySlot() {
    TileFrame { Text("NO CONFIGURE", color = Color.Gray) }
}

@Composable
private fun TileFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).background(KeeperColors.tile), contentAlignment = Alignment.Center) { content() }
}

/** Tile states (master prompt §6.3): Live, VIDEO LOST, NO ACCESS, Connecting, Disabled, H.265 without live. */
@Composable
fun LiveTile(c: Connection, cam: CameraItem, play: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TileFrame(modifier.clickable(onClick = onClick)) {
        when {
            !cam.access -> Label("NO ACCESS", cam.name)
            !cam.enabled || cam.status?.state == CamState.DISABLED -> Label(t("ИЗКЛЮЧЕНА", "DISABLED"), cam.name)
            cam.status?.state == CamState.OFFLINE || cam.status?.state == CamState.AUTH_FAILED -> Label("VIDEO LOST", cam.name + (cam.status?.error?.let { "\n$it" } ?: ""))
            cam.status?.let { st -> !st.live && st.state in setOf(CamState.STARTING, CamState.CONNECTING) } == true -> Label(t("Свързване…", "Connecting…"), cam.name)
            !play -> Label("⏸", cam.name)
            else -> HlsPlayer(c, cam)
        }
    }
}

@Composable
private fun Label(big: String, small: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(big, color = Color.White, style = MaterialTheme.typography.titleSmall)
        Text(small, color = Color.LightGray, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
    }
}

@OptIn(UnstableApi::class)
@Composable
fun HlsPlayer(c: Connection, cam: CameraItem) {
    val ctx = LocalContext.current
    var error by remember(cam.id) { mutableStateOf<String?>(null) }
    var unsupported by remember(cam.id) { mutableStateOf(false) }
    var retries by remember(cam.id) { mutableIntStateOf(0) }
    val player = remember(cam.id) { ExoPlayer.Builder(ctx).build().apply { volume = 0f } }
    DisposableEffect(cam.id) {
        val src = HlsMediaSource.Factory(OkHttpDataSource.Factory(c.mediaClient))
            .createMediaSource(MediaItem.fromUri(c.url("/live/${cam.id}/index.m3u8")))
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val codec = e.errorCode in setOf(
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                )
                unsupported = codec
                error = e.errorCodeName
                if (!codec) retries++
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) error = null
            }
        }
        player.addListener(listener)
        player.setMediaSource(src)
        player.prepare()
        player.playWhenReady = true
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(retries) {
        if (retries > 0) {
            delay(4_000); player.prepare()
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(factory = {
            PlayerView(it).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                this.player = player
            }
        }, modifier = Modifier.fillMaxSize())
        if (unsupported) {
            Label(
                if (cam.isHevc) t("H.265: няма live на това устройство", "H.265: no live view on this device") else t("Кодекът не се поддържа", "Codec not supported"),
                t("Включете прекодиране (H.264) в настройките на камерата", "Enable H.264 transcoding in the camera settings"),
            )
        } else if (error != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text(error ?: "", color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(cam.name, color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomStart).padding(4.dp))
    }
}

/** One camera full screen; swipe for the next camera. Only the shown camera streams. */
@Composable
fun FullscreenLive(cams: List<CameraItem>, startId: String, onBack: () -> Unit) {
    val c = Connector.active.collectAsState().value ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = cams.indexOfFirst { it.id == startId }.coerceAtLeast(0)) { cams.size }
    val m = rememberMsg()
    val cam = cams.getOrNull(pager.currentPage)
    Page(cam?.name ?: "", onBack = onBack) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth()) { i ->
            LiveTile(c, cams[i], play = i == pager.currentPage, onClick = {})
        }
        if (cam != null) {
            ButtonRow {
                Button(onClick = {
                    m.start()
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            try {
                                val bytes = c.api.getBytes("/cameras/${cam.id}/snapshot").body
                                saveJpeg(ctx, bytes, "keeper_${cam.name}_${System.currentTimeMillis() / 1000}.jpg")
                                null
                            } catch (e: Exception) {
                                (e as? bg.keeper.core.api.ApiException)?.let { bg.keeper.app.net.describe(it.failure) } ?: e.message
                            }
                        }
                        m.done(t("Кадърът е записан в Галерия (Pictures/KEEPER)", "Frame saved to Gallery (Pictures/KEEPER)"))(err)
                    }
                }) { Text(t("Запази кадър", "Save frame")) }
            }
            if (c.me?.user?.role == Role.ADMIN && cam.isHevc && cam.transcode?.enabled != true) {
                OutlinedButton(onClick = {
                    m.start()
                    scope.act(m.done(t("Прекодирането е включено (Лек профил)", "Transcoding enabled (Light profile)"))) { conn ->
                        val full = Decode.rawCamera(conn.api.getObject("/cameras"), cam.id) ?: error("camera not found")
                        val updated = JsonObject(full + mapOf("transcode" to JsonObject(mapOf("enabled" to JsonPrimitive(true), "profile" to JsonPrimitive("light"))), "password" to JsonPrimitive("")))
                        conn.api.send("PUT", "/cameras/${cam.id}", updated)
                    }
                }) { Text(t("Включи H.264 прекодиране за live", "Enable H.264 live transcoding")) }
            }
            MsgView(m)
            cam.status?.let { s ->
                Text("${s.state.name.lowercase()} · ${s.videoCodec ?: "?"}${if (s.transcoding) " → H.264" else ""}", style = MaterialTheme.typography.bodySmall)
            }
        }
        ErrorText(null)
    }
}

fun saveJpeg(ctx: Context, bytes: ByteArray, name: String) {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name.replace(Regex("[^A-Za-z0-9_.-]"), "_"))
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/KEEPER")
    }
    val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore insert failed")
    ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("cannot write")
}
