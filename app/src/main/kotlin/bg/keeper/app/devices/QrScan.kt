package bg.keeper.app.devices

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import bg.keeper.app.t
import bg.keeper.app.ui.Page
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app QR scanner (CameraX preview + ZXing core decoder), shown in place of the form that opened it.
 * Replaces zxing-android-embedded's CaptureActivity, which closed the app on the user's phone.
 * Frames are analysed in memory only; nothing is stored.
 */
@Composable
fun QrScanScreen(prompt: String, onResult: (String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var asked by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!granted) permission.launch(Manifest.permission.CAMERA)
    }
    Page(t("Сканиране на QR", "Scan QR"), onBack = onBack) {
        Text(prompt, style = MaterialTheme.typography.bodyMedium)
        when {
            error != null -> Text(t("Камерата не може да се отвори: ", "Cannot open the camera: ") + error, color = MaterialTheme.colorScheme.error)
            granted -> Box(Modifier.fillMaxWidth().height(420.dp)) {
                CameraQr(onResult = onResult, onError = { error = it })
            }
            asked -> {
                Text(t("Без достъп до камерата QR не може да се сканира. Въведете адреса ръчно или разрешете камерата.", "Without camera access the QR code cannot be scanned. Enter the address by hand or allow the camera."))
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text(t("Разреши камерата", "Allow camera")) }
            }
            else -> Text(t("Изчаква разрешение за камерата…", "Waiting for camera permission…"))
        }
    }
}

private tailrec fun Context.lifecycleOwner(): LifecycleOwner? = when (this) {
    is LifecycleOwner -> this
    is ContextWrapper -> baseContext.lifecycleOwner()
    else -> null
}

@Composable
private fun CameraQr(onResult: (String) -> Unit, onError: (String) -> Unit) {
    val ctx = LocalContext.current
    val owner = remember(ctx) { ctx.lifecycleOwner() }
    val done = remember { AtomicBoolean(false) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }

    DisposableEffect(owner) {
        var provider: ProcessCameraProvider? = null
        if (owner == null) {
            onError("no lifecycle owner")
        } else {
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                try {
                    val p = future.get()
                    provider = p
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    val reader = QRCodeReader()
                    val hints = mapOf(
                        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                        DecodeHintType.TRY_HARDER to true,
                    )
                    analysis.setAnalyzer(executor) { image ->
                        val text = try {
                            decode(image, reader, hints)
                        } finally {
                            image.close()
                        }
                        if (text != null && done.compareAndSet(false, true)) {
                            ContextCompat.getMainExecutor(ctx).execute { onResult(text) }
                        }
                    }
                    p.unbindAll()
                    p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (e: Exception) {
                    onError(e.message ?: e.javaClass.simpleName)
                }
            }, ContextCompat.getMainExecutor(ctx))
        }
        onDispose {
            try {
                provider?.unbindAll()
            } catch (_: Exception) {
            }
            executor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/** Luminance (Y plane) of the frame → QR text, or null when no QR code is found in this frame. */
private fun decode(image: ImageProxy, reader: QRCodeReader, hints: Map<DecodeHintType, Any>): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val width = image.width
    val height = image.height
    // The last row may be shorter than rowStride: size the array for the full grid.
    val data = ByteArray(rowStride * height)
    buf.rewind()
    buf.get(data, 0, minOf(buf.remaining(), data.size))
    val source = PlanarYUVLuminanceSource(data, rowStride, height, 0, 0, width, height, false)
    for (src in listOf(source, source.invert())) {
        try {
            return reader.decode(BinaryBitmap(HybridBinarizer(src)), hints).text
        } catch (_: ReaderException) {
        } finally {
            reader.reset()
        }
    }
    return null
}
