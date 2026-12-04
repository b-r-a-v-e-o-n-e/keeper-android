package bg.keeper.app.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import bg.keeper.app.Keeper
import bg.keeper.app.LocalNav
import bg.keeper.app.admin.CameraEditScreen
import bg.keeper.app.admin.CamerasScreen
import bg.keeper.app.admin.NvrSettingsScreen
import bg.keeper.app.home.HomeScreen
import bg.keeper.app.net.Connector
import bg.keeper.app.net.Thumbs
import bg.keeper.app.net.describe
import bg.keeper.app.playback.PlaybackScreen
import bg.keeper.app.t
import bg.keeper.app.ui.Badge
import bg.keeper.app.ui.ErrorText
import bg.keeper.app.ui.GridCell
import bg.keeper.app.ui.InfoText
import bg.keeper.app.ui.KI
import bg.keeper.app.ui.KIcon
import bg.keeper.app.ui.KTopBar
import bg.keeper.app.ui.Load
import bg.keeper.app.ui.RoundAction
import bg.keeper.app.ui.rememberLoad
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.app.ui.theme.LocalKeeper
import bg.keeper.core.address.Transport
import bg.keeper.core.api.ApiException
import bg.keeper.core.model.CameraItem
import bg.keeper.core.model.Decode
import bg.keeper.core.model.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.sqrt

private val GRID = listOf(1, 4, 9, 16)

/**
 * One NVR, like the reference app's device screen: data-rate bar, camera grid (selected tile framed red),
 * round actions for the selected camera, and a function grid (layout, playback, cameras, status, NVR settings).
 */
@Composable
fun DeviceLiveScreen(onBack: () -> Unit) {
    val c = Connector.active.collectAsState().value ?: return
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val x = LocalKeeper.current
    val l = rememberLoad { conn -> Decode.cameras(conn.api.getObject("/cameras")) }
    var layout by remember { mutableIntStateOf(c.device.liveLayout.takeIf { it in GRID } ?: 4) }
    var selected by remember { mutableStateOf<String?>(null) }
    var audio by remember { mutableStateOf(false) }
    var rate by remember { mutableLongStateOf(0L) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    val admin = c.me?.user?.role == Role.ADMIN

    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000); l.reload()
        }
    }
    // data rate of everything this connection's media client receives
    LaunchedEffect(c) {
        var last = c.mediaRx.get()
        while (true) {
            delay(1_000)
            val now = c.mediaRx.get()
            rate = now - last
            last = now
        }
    }
    val cams = (l.value as? Load.Ok)?.value.orEmpty()
    val usable = cams.filter { it.access }
    if (selected == null || usable.none { it.id == selected }) selected = usable.firstOrNull { it.enabled }?.id ?: usable.firstOrNull()?.id
    val selCam = cams.firstOrNull { it.id == selected }

    // last frame for the device list (once per session, first working camera)
    LaunchedEffect(usable.isNotEmpty()) {
        val first = usable.firstOrNull { it.enabled } ?: return@LaunchedEffect
        if (c.thumbSaved) return@LaunchedEffect
        try {
            val jpeg = withContext(Dispatchers.IO) { c.api.getBytes("/cameras/${first.id}/snapshot").body }
            withContext(Dispatchers.IO) { Thumbs.save(ctx, c.device.id, jpeg) }
            c.thumbSaved = true
        } catch (_: Exception) {
        }
    }

    fun setLayout(n: Int) {
        layout = n
        Keeper.devices.upsert(c.device.copy(liveLayout = n))
    }

    fun snapshot(cam: CameraItem) {
        msg = null; err = null
        scope.launch {
            err = withContext(Dispatchers.IO) {
                try {
                    val bytes = c.api.getBytes("/cameras/${cam.id}/snapshot").body
                    saveJpeg(ctx, bytes, "keeper_${cam.name}_${System.currentTimeMillis() / 1000}.jpg")
                    null
                } catch (e: ApiException) {
                    describe(e.failure)
                } catch (e: Exception) {
                    e.message ?: e.javaClass.simpleName
                }
            }
            if (err == null) msg = t("Кадърът е записан (Файлове / Pictures/KEEPER)", "Frame saved (Files / Pictures/KEEPER)")
        }
    }

    fun openCameraSettings(cam: CameraItem) {
        scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { Decode.rawCamera(c.api.getObject("/cameras"), cam.id) }
                if (raw != null) nav.push { CameraEditScreen(raw, onBack = { nav.pop(); l.reload() }) }
            } catch (e: ApiException) {
                err = describe(e.failure)
            }
        }
    }

    Scaffold(
        topBar = {
            KTopBar(
                title = selCam?.let { "${c.device.name} · ${it.name}" } ?: c.device.name,
                onBack = onBack,
                actions = {
                    IconButton(enabled = selCam?.access == true, onClick = {
                        selCam?.let { cam -> nav.push { FullscreenLive(usable, cam.id, onBack = { nav.pop() }) } }
                    }) { KIcon(KI.FULLSCREEN, MaterialTheme.colorScheme.onSurface) }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState())) {
            // ---- data rate bar
            Box(Modifier.fillMaxWidth().background(Color(0xFF3A3B3F)).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text("%.2fKB/S".format(rate / 1024.0), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            // ---- camera grid, swipe for the next page
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                when (val v = l.value) {
                    Load.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    is Load.Err -> Text(v.message, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                    is Load.Ok -> {
                        val all = v.value
                        val pages = maxOf(1, ceil(all.size / layout.toDouble()).toInt())
                        val startPage = (all.indexOfFirst { it.id == selected }.coerceAtLeast(0)) / layout
                        val pager = rememberPagerState(initialPage = startPage.coerceIn(0, pages - 1)) { pages }
                        LaunchedEffect(layout) { pager.scrollToPage(((all.indexOfFirst { it.id == selected }.coerceAtLeast(0)) / layout).coerceIn(0, pages - 1)) }
                        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { p ->
                            val visible = all.drop(p * layout).take(layout)
                            val playing = if (resumed && p == pager.currentPage) {
                                c.budget.select(visible.filter { it.access && it.enabled }.map { it.id }, selected)
                            } else emptySet()
                            val cols = ceil(sqrt(layout.toDouble())).toInt()
                            Column(Modifier.fillMaxSize()) {
                                (0 until cols).forEach { r ->
                                    Row(Modifier.fillMaxWidth().weight(1f)) {
                                        (0 until cols).forEach { k ->
                                            val cam = visible.getOrNull(r * cols + k)
                                            val frame = if (cam != null && cam.id == selected && layout > 1) Modifier.border(1.5.dp, KeeperColors.rec) else Modifier.border(0.5.dp, Color(0xFF2A2A2A))
                                            Box(Modifier.weight(1f).fillMaxSize().then(frame)) {
                                                if (cam == null) {
                                                    EmptySlot()
                                                } else {
                                                    LiveTile(
                                                        c, cam,
                                                        play = cam.id in playing,
                                                        onClick = { selected = cam.id },
                                                        muted = !(audio && cam.id == selected),
                                                        onDoubleClick = { selected = cam.id; setLayout(if (layout == 1) 4 else 1) },
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (pages > 1) {
                            Text(
                                "${pager.currentPage + 1}/$pages",
                                color = Color.White, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            // ---- actions for the selected camera
            Row(Modifier.fillMaxWidth().background(x.card).padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundAction(if (audio) KI.AUDIO_ON else KI.AUDIO_OFF, t("Звук", "Audio"), onClick = { audio = !audio }, active = audio)
                RoundAction(KI.SNAPSHOT, t("Кадър", "Snapshot"), enabled = selCam?.access == true, onClick = { selCam?.let { snapshot(it) } })
                RoundAction(KI.PLAYBACK, t("Записи", "Playback"), enabled = selCam?.access == true, onClick = {
                    nav.push { PlaybackScreen(onBack = { nav.pop() }, startCamera = selected) }
                })
                RoundAction(KI.FULLSCREEN, t("Цял екран", "Full"), enabled = selCam?.access == true, onClick = {
                    selCam?.let { cam -> nav.push { FullscreenLive(usable, cam.id, onBack = { nav.pop() }) } }
                })
                RoundAction(KI.GEAR, t("Камера", "Setting"), enabled = admin && selCam?.access == true, onClick = { selCam?.let { openCameraSettings(it) } })
            }
            InfoText(msg)
            ErrorText(err)
            // ---- function grid
            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Row(Modifier.fillMaxWidth()) {
                    GridCell(KI.GRID1, "1 CH", { setLayout(1) }, Modifier.weight(1f), selected = layout == 1)
                    GridCell(KI.GRID4, "4 CH", { setLayout(4) }, Modifier.weight(1f), selected = layout == 4)
                    GridCell(KI.GRID9, "9 CH", { setLayout(9) }, Modifier.weight(1f), selected = layout == 9)
                    GridCell(KI.GRID16, "16 CH", { setLayout(16) }, Modifier.weight(1f), selected = layout == 16)
                }
                Row(Modifier.fillMaxWidth()) {
                    GridCell(KI.PLAYBACK, t("Записи", "PlayBack"), { nav.push { PlaybackScreen(onBack = { nav.pop() }, startCamera = selected) } }, Modifier.weight(1f))
                    GridCell(KI.CAMERA, t("Камери", "Cameras"), { nav.push { CamerasScreen(onBack = { nav.pop(); l.reload() }) } }, Modifier.weight(1f))
                    GridCell(KI.INFO, t("Състояние", "Status"), { nav.push { HomeScreen(onBack = { nav.pop() }) } }, Modifier.weight(1f))
                    GridCell(KI.GEAR, "NVR", { nav.push { NvrSettingsScreen(onBack = { nav.pop() }) } }, Modifier.weight(1f))
                }
            }
            // ---- notes
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (Connector.isMetered(ctx)) Badge(t("Мобилни данни: live видеото харчи трафик", "Metered network: live video uses data"), KeeperColors.warn)
                if (c.transport == Transport.TOR) {
                    Text(t("Tor: по подразбиране 1 поток наведнъж. Изберете камера с докосване; двойно докосване = 1 CH.", "Tor: 1 stream at a time by default. Tap to pick a camera; double-tap = 1 CH."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(t("Докоснете камера, за да я изберете; двойно докосване = 1 CH. Плъзнете за следващите камери.", "Tap a camera to select it; double-tap = 1 CH. Swipe for more cameras."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (audio) Text(t("Звукът е от избраната камера, ако тя предава звук.", "Audio comes from the selected camera, if it sends audio."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selCam != null && !selCam.access) Text("NO ACCESS", fontWeight = FontWeight.Bold)
        }
    }
}
