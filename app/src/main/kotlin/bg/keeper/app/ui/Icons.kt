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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** Line icons drawn on a 24×24 grid (material-icons-core lacks most of these; the extended set is ~30 MB). */
enum class KI {
    QR, ADD, EDIT, GEAR, PLAY, PAUSE, AUDIO_OFF, AUDIO_ON, SNAPSHOT, FULLSCREEN,
    GRID1, GRID4, GRID9, GRID16, PLAYBACK, CAMERA, NVR, INFO, DOWNLOAD, FOLDER, PERSON,
    CHEVRON, BACK, CALENDAR, LOCK, GLOBE, ZOOM_IN, ZOOM_OUT, LOGOUT, IMAGE, VIDEO, STORAGE, USERS, CLOCK, SHIELD, REFRESH,
}

@Composable
fun KIcon(icon: KI, tint: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) { drawKIcon(icon, tint) }
}

private fun DrawScope.drawKIcon(icon: KI, c: Color) {
    val s = size.minDimension / 24f
    val st = Stroke(width = 1.7f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun o(x: Float, y: Float) = Offset(x * s, y * s)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, o(x1, y1), o(x2, y2), st.width, StrokeCap.Round)
    fun rect(x: Float, y: Float, w: Float, h: Float, r: Float = 1.5f, fill: Boolean = false) =
        drawRoundRect(c, o(x, y), Size(w * s, h * s), CornerRadius(r * s), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    fun circle(x: Float, y: Float, r: Float, fill: Boolean = false) =
        drawCircle(c, r * s, o(x, y), style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    fun poly(vararg pts: Float, close: Boolean = false, fill: Boolean = false) {
        val p = Path()
        p.moveTo(pts[0] * s, pts[1] * s)
        var i = 2
        while (i < pts.size) {
            p.lineTo(pts[i] * s, pts[i + 1] * s); i += 2
        }
        if (close) p.close()
        drawPath(p, c, style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    }
    fun grid(n: Int) {
        val g = 1.6f
        val cell = (18f - g * (n - 1)) / n
        for (r in 0 until n) for (k in 0 until n) rect(3f + k * (cell + g), 3f + r * (cell + g), cell, cell, 0.8f)
    }
    when (icon) {
        KI.QR -> {
            // corner brackets of a scanner frame + a bar
            poly(3f, 8f, 3f, 3f, 8f, 3f); poly(16f, 3f, 21f, 3f, 21f, 8f)
            poly(3f, 16f, 3f, 21f, 8f, 21f); poly(16f, 21f, 21f, 21f, 21f, 16f)
            line(6f, 12f, 18f, 12f)
        }
        KI.ADD -> { line(12f, 4f, 12f, 20f); line(4f, 12f, 20f, 12f) }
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
        KI.PAUSE -> { rect(6.5f, 5f, 3.5f, 14f, 1f, fill = true); rect(14f, 5f, 3.5f, 14f, 1f, fill = true) }
        KI.AUDIO_OFF, KI.AUDIO_ON -> {
            poly(3f, 9.5f, 7f, 9.5f, 12f, 5f, 12f, 19f, 7f, 14.5f, 3f, 14.5f, close = true)
            if (icon == KI.AUDIO_OFF) { line(15.5f, 9.5f, 20.5f, 14.5f); line(20.5f, 9.5f, 15.5f, 14.5f) } else {
                drawArc(c, -50f, 100f, false, o(11f, 7.5f), Size(7f * s, 9f * s), style = st)
                drawArc(c, -55f, 110f, false, o(10f, 4.5f), Size(11f * s, 15f * s), style = st)
            }
        }
        KI.SNAPSHOT -> {
            poly(3f, 8f, 7.5f, 8f, 9f, 5.5f, 15f, 5.5f, 16.5f, 8f, 21f, 8f, 21f, 19f, 3f, 19f, close = true)
            circle(12f, 13f, 3.5f)
        }
        KI.FULLSCREEN -> {
            poly(4f, 9f, 4f, 4f, 9f, 4f); line(4f, 4f, 10f, 10f)
            poly(15f, 20f, 20f, 20f, 20f, 15f); line(20f, 20f, 14f, 14f)
        }
        KI.GRID1 -> rect(4f, 4f, 16f, 16f, 1.2f)
        KI.GRID4 -> grid(2)
        KI.GRID9 -> grid(3)
        KI.GRID16 -> grid(4)
        KI.PLAYBACK -> {
            circle(12f, 12f, 9f)
            poly(10f, 8f, 16f, 12f, 10f, 16f, close = true)
        }
        KI.CAMERA, KI.VIDEO -> {
            rect(2.5f, 6.5f, 13f, 11f, 2f)
            poly(15.5f, 10.5f, 21.5f, 7f, 21.5f, 17f, 15.5f, 13.5f, close = true)
        }
        KI.NVR -> {
            rect(2.5f, 7f, 19f, 10f, 1.5f)
            for (k in 0 until 4) circle(6f + k * 2.6f, 12f, 0.9f, fill = true)
            line(16f, 12f, 19f, 12f)
        }
        KI.INFO -> { circle(12f, 12f, 9f); line(12f, 11f, 12f, 16.5f); circle(12f, 7.8f, 0.6f, fill = true) }
        KI.DOWNLOAD -> { line(12f, 4f, 12f, 15f); poly(7.5f, 10.5f, 12f, 15f, 16.5f, 10.5f); line(4f, 20f, 20f, 20f) }
        KI.FOLDER -> poly(3f, 6f, 9f, 6f, 11f, 8f, 21f, 8f, 21f, 19f, 3f, 19f, close = true)
        KI.PERSON -> {
            circle(12f, 8f, 4f)
            drawArc(c, 180f, 180f, false, o(4.5f, 14f), Size(15f * s, 13f * s), style = st)
        }
        KI.CHEVRON -> poly(9f, 5f, 16f, 12f, 9f, 19f)
        KI.BACK -> poly(15f, 4.5f, 7.5f, 12f, 15f, 19.5f)
        KI.CALENDAR -> {
            rect(3.5f, 5f, 17f, 15f, 2f); line(3.5f, 9.5f, 20.5f, 9.5f)
            line(8f, 3f, 8f, 6.5f); line(16f, 3f, 16f, 6.5f)
        }
        KI.LOCK -> { rect(5f, 10.5f, 14f, 10f, 2f); drawArc(c, 180f, 180f, false, o(8f, 5f), Size(8f * s, 11f * s), style = st) }
        KI.GLOBE -> {
            circle(12f, 12f, 9f); line(3f, 12f, 21f, 12f)
            drawOval(c, o(8f, 3f), Size(8f * s, 18f * s), style = st)
        }
        KI.ZOOM_IN -> { circle(12f, 12f, 9f); line(12f, 8f, 12f, 16f); line(8f, 12f, 16f, 12f) }
        KI.ZOOM_OUT -> { circle(12f, 12f, 9f); line(8f, 12f, 16f, 12f) }
        KI.LOGOUT -> {
            poly(13f, 4f, 5f, 4f, 5f, 20f, 13f, 20f)
            line(10f, 12f, 21f, 12f); poly(17.5f, 8.5f, 21f, 12f, 17.5f, 15.5f)
        }
        KI.IMAGE -> {
            rect(3f, 4.5f, 18f, 15f, 2f); circle(8.5f, 9.5f, 1.6f)
            poly(3.5f, 17.5f, 9.5f, 12f, 13f, 15f, 16f, 12.5f, 20.5f, 16.5f)
        }
        KI.STORAGE -> {
            rect(4f, 4f, 16f, 6.5f, 1.5f); rect(4f, 13.5f, 16f, 6.5f, 1.5f)
            circle(7.5f, 7.25f, 0.8f, fill = true); circle(7.5f, 16.75f, 0.8f, fill = true)
        }
        KI.USERS -> {
            circle(9f, 8.5f, 3.3f)
            drawArc(c, 180f, 180f, false, o(3f, 14f), Size(12f * s, 11f * s), style = st)
            circle(16.5f, 9.5f, 2.6f)
            drawArc(c, 200f, 140f, false, o(14f, 15f), Size(8f * s, 9f * s), style = st)
        }
        KI.CLOCK -> { circle(12f, 12f, 9f); poly(12f, 7f, 12f, 12f, 15.5f, 14f) }
        KI.SHIELD -> poly(12f, 3f, 19.5f, 6f, 19f, 13f, 12f, 21f, 5f, 13f, 4.5f, 6f, close = true)
        KI.REFRESH -> {
            drawArc(c, 30f, 300f, false, o(4f, 4f), Size(16f * s, 16f * s), style = st)
            poly(19.5f, 3.5f, 19.8f, 8.3f, 15f, 8f)
        }
    }
}
