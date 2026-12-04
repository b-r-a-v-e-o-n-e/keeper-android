package bg.keeper.app.files

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bg.keeper.app.t
import bg.keeper.app.ui.Confirm
import bg.keeper.app.ui.ErrorText
import bg.keeper.app.ui.KI
import bg.keeper.app.ui.KIcon
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.Segmented
import bg.keeper.app.ui.theme.KeeperColors
import bg.keeper.app.ui.theme.LocalKeeper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** A recording export (Movies/KEEPER) or a saved frame (Pictures/KEEPER) on this phone. */
data class LocalMedia(val uri: Uri, val name: String, val added: Long, val video: Boolean, val size: Long)

/**
 * "Mobile storage" of the reference app: what this app saved on the phone. Lists only files the app can see
 * through MediaStore without extra permissions (the ones it created itself).
 */
@Composable
fun FilesScreen() {
    val ctx = LocalContext.current
    var filter by remember { mutableStateOf("all") }
    var reload by remember { mutableIntStateOf(0) }
    var err by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<LocalMedia?>(null) }
    val items by produceState<List<LocalMedia>?>(null, reload) {
        value = withContext(Dispatchers.IO) {
            try {
                queryMedia(ctx)
            } catch (e: Exception) {
                err = e.message; emptyList<LocalMedia>()
            }
        }
    }
    Page(t("Файлове на телефона", "Files on this phone"), onBack = null) {
        Segmented(listOf("all" to t("Всички", "All"), "video" to t("Видео", "Videos"), "image" to t("Снимки", "Photos")), filter) { filter = it }
        ErrorText(err)
        val list = items
        when {
            list == null -> Text(t("Зареждане…", "Loading…"))
            else -> {
                val shown = list.filter { filter == "all" || (filter == "video") == it.video }
                if (shown.isEmpty()) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        KIcon(KI.FOLDER, MaterialTheme.colorScheme.onSurfaceVariant, size = 48.dp)
                        Text(t("Няма файлове. Експортите от „Записи“ и кадрите от „На живо“ се появяват тук.", "No files yet. Exports from Playback and frames from Live appear here."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                shown.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { m ->
                            MediaCard(m, Modifier.weight(1f), onOpen = { open(ctx, m) }, onShare = { share(ctx, m) }, onDelete = { toDelete = m })
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Text(t("Видеата са в Movies/KEEPER, снимките в Pictures/KEEPER.", "Videos are in Movies/KEEPER, photos in Pictures/KEEPER."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    toDelete?.let { m ->
        Confirm(t("Изтриване", "Delete"), t("Да изтрия ли ${m.name} от телефона?", "Delete ${m.name} from this phone?"), onConfirm = {
            err = try {
                ctx.contentResolver.delete(m.uri, null, null); null
            } catch (e: SecurityException) {
                t("Файлът не е създаден от това приложение – изтрийте го от Галерия.", "This file was not created by this app - delete it in the Gallery.")
            }
            reload++
        }, onDismiss = { toDelete = null })
    }
}

@Composable
private fun MediaCard(m: LocalMedia, modifier: Modifier, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val x = LocalKeeper.current
    val thumb by produceState<ImageBitmap?>(null, m.uri) {
        value = withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= 29) ctx.contentResolver.loadThumbnail(m.uri, android.util.Size(320, 180), null).asImageBitmap() else null
            } catch (_: Exception) {
                null
            }
        }
    }
    Column(modifier.clip(RoundedCornerShape(8.dp)).background(x.card)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(KeeperColors.tile).clickable(onClick = onOpen), contentAlignment = Alignment.Center) {
            thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            if (m.video) KIcon(KI.PLAY, Color.White, size = 28.dp)
        }
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(m.name, maxLines = 1, style = MaterialTheme.typography.bodySmall)
            Text(
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(m.added * 1000)) + " · " + fmtSize(m.size),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                TextButton(onClick = onShare) { Text(t("Сподели", "Share")) }
                TextButton(onClick = onDelete) { Text(t("Изтрий", "Delete"), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun fmtSize(b: Long) = when {
    b >= 1_073_741_824 -> "%.1f GB".format(b / 1_073_741_824.0)
    b >= 1_048_576 -> "%.1f MB".format(b / 1_048_576.0)
    else -> "${b / 1024} KB"
}

private fun mime(m: LocalMedia) = if (m.video) "video/mp4" else "image/jpeg"

private fun open(ctx: Context, m: LocalMedia) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(m.uri, mime(m)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        ctx.startActivity(i)
    } catch (_: android.content.ActivityNotFoundException) {
    }
}

private fun share(ctx: Context, m: LocalMedia) {
    val i = Intent(Intent.ACTION_SEND).setType(mime(m)).putExtra(Intent.EXTRA_STREAM, m.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(i, m.name))
}

@Suppress("DEPRECATION")
fun queryMedia(ctx: Context): List<LocalMedia> {
    val out = mutableListOf<LocalMedia>()
    fun q(collection: Uri, video: Boolean, dir: String) {
        val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.SIZE)
        val (sel, args) = if (Build.VERSION.SDK_INT >= 29) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("$dir%")
        } else {
            "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/$dir/%")
        }
        ctx.contentResolver.query(collection, proj, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext() && out.size < 500) {
                out += LocalMedia(
                    uri = ContentUris.withAppendedId(collection, c.getLong(0)),
                    name = c.getString(1) ?: "?",
                    added = c.getLong(2),
                    video = video,
                    size = c.getLong(3),
                )
            }
        }
    }
    q(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, "Movies/KEEPER")
    q(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, "Pictures/KEEPER")
    return out.sortedByDescending { it.added }
}
