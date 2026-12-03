package bg.keeper.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Palette taken from the NVR web UI (frontend/style.css) so the phone looks like the same KEEPER console. */
object KeeperColors {
    val accentDark = Color(0xFF2FB872)
    val accentLight = Color(0xFF25A862)
    val topbar = Color(0xFF121416)
    val bgDark = Color(0xFF1B1E21)
    val panelDark = Color(0xFF2A2F34)
    val panel2Dark = Color(0xFF343A41)
    val textDark = Color(0xFFE8EAEC)
    val text2Dark = Color(0xFF98A2AB)
    val bad = Color(0xFFFF7B72)
    val warn = Color(0xFFE3B341)
    val ok = Color(0xFF4FD37F)
    val tile = Color(0xFF0C0E10)
}

private val Dark = darkColorScheme(
    primary = KeeperColors.accentDark,
    onPrimary = Color.White,
    background = KeeperColors.bgDark,
    onBackground = KeeperColors.textDark,
    surface = KeeperColors.panelDark,
    onSurface = KeeperColors.textDark,
    surfaceVariant = KeeperColors.panel2Dark,
    onSurfaceVariant = KeeperColors.text2Dark,
    error = KeeperColors.bad,
)

private val Light = lightColorScheme(
    primary = KeeperColors.accentLight,
    onPrimary = Color.White,
    background = Color(0xFFECEFF2),
    onBackground = Color(0xFF1D2125),
    surface = Color.White,
    onSurface = Color(0xFF1D2125),
    surfaceVariant = Color(0xFFE9EDF1),
    onSurfaceVariant = Color(0xFF626D78),
    error = Color(0xFFC62832),
)

/** theme: "auto" | "dark" | "light" – same values as the NVR's `/me/preferences`. */
@Composable
fun KeeperTheme(theme: String = "auto", content: @Composable () -> Unit) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
