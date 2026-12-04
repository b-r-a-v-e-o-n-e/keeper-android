package bg.keeper.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * The app's icon set: only the symbols that appear in the reference NVR apps the project owner chose
 * (device list, live, playback, settings screens), redrawn here on a 24×24 grid – no artwork is copied.
 * Settings lists use no icons (as in the reference), only chevrons.
 */
enum class KI {
    // navigation / bars
    HOME, PHONE, PERSON, BACK, CHEVRON, ADD, QR,
    // device list
    NVR, EDIT, GEAR, PLAY,
    // live
    SNAPSHOT, VIDEO, AUDIO_ON, AUDIO_OFF, FULLSCREEN, PLAYBACK, GRID1, GRID4, GRID9, GRID16, INFO,
    // playback
    PAUSE, DOWNLOAD, ZOOM_IN, ZOOM_OUT,
}

@Composable
fun KIcon(icon: KI, tint: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) { drawKIcon(icon, tint) }
}

private fun DrawScope.drawKIcon(icon: KI, c: Color) {
    val s = size.minDimension / 24f
    val st = Stroke(width = 1.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * s, y * s)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, o(x1, y1), o(x2, y2), st.width, StrokeCap.Round)
    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float = 1.5f, fill: Boolean = false) =
        drawRoundRect(c, o(x, y), Size(w * s, h * s), CornerRadius(r * s), style = if (fill) Fill else st)
    fun circle(x: Float, y: Float, r: Float, fill: Boolean = false) = drawCircle(c, r * s, o(x, y), style = if (fill) Fill else st)
    fun path(vararg pts: Float, close: Boolean = false): Path {
        val p = Path()
        p.moveTo(pts[0] * s, pts[1] * s)
        var i = 2
        while (i < pts.size) {
            p.lineTo(pts[i] * s, pts[i + 1] * s); i += 2
        }
        if (close) p.close()
        return p
    }
    fun poly(vararg pts: Float, close: Boolean = false, fill: Boolean = false) =
        drawPath(path(*pts, close = close), c, style = if (fill) Fill else st)
    fun grid(n: Int) {
        val g = 1.4f
        val cell = (18f - g * (n - 1)) / n
        for (r in 0 until n) for (k in 0 until n) rect(3f + k * (cell + g), 3f + r * (cell + g), cell, cell, 0.6f)
    }
    when (icon) {
        // house with a rounded body (Home tab)
        KI.HOME -> {
            poly(12f, 2.5f, 21.5f, 10f, 21.5f, 21f, 2.5f, 21f, 2.5f, 10f, close = true, fill = true)
            drawLine(Color.White.copy(alpha = 0.9f), o(12f, 14f), o(12f, 17.5f), 1.8f * s, StrokeCap.Round)
        }
        // phone outline (Mobile storage tab)
        KI.PHONE -> { rect(6f, 2.5f, 12f, 19f, 2f); line(10.5f, 18.5f, 13.5f, 18.5f) }
        // head and shoulders (Profile / Me)
        KI.PERSON -> {
            circle(12f, 8f, 4f)
            drawArc(c, 180f, 180f, false, o(4.5f, 14f), Size(15f * s, 13f * s), style = st)
        }
        KI.BACK -> poly(15f, 4f, 7f, 12f, 15f, 20f)
        KI.CHEVRON -> poly(9f, 5f, 16f, 12f, 9f, 19f)
        // plus in a circle (add)
        KI.ADD -> { circle(12f, 12f, 9.5f); line(12f, 7.5f, 12f, 16.5f); line(7.5f, 12f, 16.5f, 12f) }
        // scanner frame (scan QR code)
        KI.QR -> {
            poly(3f, 8f, 3f, 3f, 8f, 3f); poly(16f, 3f, 21f, 3f, 21f, 8f)
            poly(3f, 16f, 3f, 21f, 8f, 21f); poly(16f, 21f, 21f, 21f, 21f, 16f)
            line(7f, 12f, 17f, 12f)
        }
        // flat recorder box: dark body, lighter top edge
        KI.NVR -> {
            rect(1.5f, 10f, 21f, 4f, 0.8f, fill = true)
            drawLine(c.copy(alpha = 0.55f), o(2.5f, 9.6f), o(21.5f, 9.6f), 1.2f * s, StrokeCap.Round)
        }
        KI.EDIT -> {
            poly(5f, 19f, 5.5f, 15f, 16f, 4.5f, 19.5f, 8f, 9f, 18.5f, close = true)
            line(14f, 6.5f, 17.5f, 10f); line(3f, 21.5f, 21f, 21.5f)
        }
        KI.GEAR -> {
            circle(12f, 12f, 3f)
            circle(12f, 12f, 6.5f)
            for (k in 0 until 8) {
                val a = (k * 45.0) * Math.PI / 180
                line(12f + 6.5f * cos(a).toFloat(), 12f + 6.5f * sin(a).toFloat(), 12f + 9f * cos(a).toFloat(), 12f + 9f * sin(a).toFloat())
            }
        }
        KI.PLAY -> poly(8f, 5f, 19f, 12f, 8f, 19f, close = true, fill = true)
        // solid photo camera (snapshot)
        KI.SNAPSHOT -> {
            drawPath(path(2.5f, 8f, 7.5f, 8f, 9f, 5f, 15f, 5f, 16.5f, 8f, 21.5f, 8f, 21.5f, 19.5f, 2.5f, 19.5f, close = true), c, style = Fill)
            drawCircle(Color.Black.copy(alpha = 0.55f), 3.6f * s, o(12f, 13.5f))
            drawCircle(c, 2.2f * s, o(12f, 13.5f))
        }
        // solid video camera
        KI.VIDEO -> {
            rect(2f, 6.5f, 13.5f, 11f, 2f, fill = true)
            poly(16.5f, 10.5f, 22f, 7.5f, 22f, 16.5f, 16.5f, 13.5f, close = true, fill = true)
        }
        KI.AUDIO_OFF, KI.AUDIO_ON -> {
            poly(3f, 9.5f, 7f, 9.5f, 12f, 5f, 12f, 19f, 7f, 14.5f, 3f, 14.5f, close = true)
            if (icon == KI.AUDIO_OFF) {
                line(15.5f, 9.5f, 20.5f, 14.5f); line(20.5f, 9.5f, 15.5f, 14.5f)
            } else {
                drawArc(c, -50f, 100f, false, o(11f, 7.5f), Size(7f * s, 9f * s), style = st)
                drawArc(c, -55f, 110f, false, o(10f, 4.5f), Size(11f * s, 15f * s), style = st)
            }
        }
        KI.FULLSCREEN -> {
            poly(4f, 9f, 4f, 4f, 9f, 4f); line(4f, 4f, 10f, 10f)
            poly(15f, 20f, 20f, 20f, 20f, 15f); line(20f, 20f, 14f, 14f)
        }
        KI.PLAYBACK -> { circle(12f, 12f, 9.5f); poly(10f, 8f, 16f, 12f, 10f, 16f, close = true) }
        KI.GRID1 -> rect(3.5f, 3.5f, 17f, 17f, 1f)
        KI.GRID4 -> grid(2)
        KI.GRID9 -> grid(3)
        KI.GRID16 -> grid(4)
        KI.INFO -> { circle(12f, 12f, 9.5f); line(12f, 11f, 12f, 16.5f); circle(12f, 7.8f, 0.7f, fill = true) }
        KI.PAUSE -> { rect(6.5f, 5f, 3.5f, 14f, 1f, fill = true); rect(14f, 5f, 3.5f, 14f, 1f, fill = true) }
        // tray with a down arrow (save / download)
        KI.DOWNLOAD -> {
            drawPath(path(2.5f, 13f, 7.5f, 13f, 9f, 16f, 15f, 16f, 16.5f, 13f, 21.5f, 13f, 21.5f, 21f, 2.5f, 21f, close = true), c, style = Fill)
            line(12f, 3f, 12f, 11.5f); poly(8.5f, 8.5f, 12f, 12f, 15.5f, 8.5f)
        }
        KI.ZOOM_IN -> { circle(12f, 12f, 10f, fill = true); drawLine(Color.White, o(12f, 7.5f), o(12f, 16.5f), 2f * s, StrokeCap.Round); drawLine(Color.White, o(7.5f, 12f), o(16.5f, 12f), 2f * s, StrokeCap.Round) }
        KI.ZOOM_OUT -> { circle(12f, 12f, 10f, fill = true); drawLine(Color.White, o(7.5f, 12f), o(16.5f, 12f), 2f * s, StrokeCap.Round) }
    }
}
