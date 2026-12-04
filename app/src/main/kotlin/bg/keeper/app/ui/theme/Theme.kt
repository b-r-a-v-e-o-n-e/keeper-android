package bg.keeper.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * KEEPER palette: blue accent, white and dark grey (the "Canvas" style reference). Two themes, dark and light;
 * "auto" follows the phone. Status colours are shared by both.
 */
object KeeperColors {
    val blue = Color(0xFF0A84FF)
    val blueDark = Color(0xFF0A6FD6)
    val blueSoft = Color(0xFF3FA9F5)

    // kept names (used by older screens)
    val accentDark = blue
    val accentLight = blueDark
    val bgDark = Color(0xFF111214)
    val panelDark = Color(0xFF1E1F22)
    val panel2Dark = Color(0xFF2A2B2F)
    val textDark = Color(0xFFF2F3F5)
    val text2Dark = Color(0xFF9A9CA3)
    val topbar = Color(0xFF111214)

    val bad = Color(0xFFFF5A52)
    val warn = Color(0xFFF0B429)
    val ok = Color(0xFF34C759)
    val rec = Color(0xFFFF3B30)
    val today = Color(0xFFFF6B2C)
    val tile = Color(0xFF0B0C0E)
}

/** Extra colours that Material's scheme has no slot for. */
@Immutable
data class KeeperExtra(
    val card: Color,
    val divider: Color,
    val iconTint: Color,
    val selectedRow: Color,
    val timelineBg: Color,
    val timelineRec: Color,
    val dark: Boolean,
)

val LocalKeeper = staticCompositionLocalOf {
    KeeperExtra(Color.White, Color(0xFFE3E5E8), KeeperColors.blue, Color(0xFFE5F1FF), Color(0xFFF1F2F4), Color(0xFFA6EEF0), false)
}

private val Dark = darkColorScheme(
    primary = KeeperColors.blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0B2D4D),
    onPrimaryContainer = Color(0xFFD6EAFF),
    secondary = KeeperColors.blueSoft,
    onSecondary = Color.White,
    background = KeeperColors.bgDark,
    onBackground = KeeperColors.textDark,
    surface = KeeperColors.bgDark,
    onSurface = KeeperColors.textDark,
    surfaceVariant = KeeperColors.panel2Dark,
    onSurfaceVariant = KeeperColors.text2Dark,
    surfaceContainer = KeeperColors.panelDark,
    surfaceContainerLow = KeeperColors.panelDark,
    surfaceContainerHigh = KeeperColors.panel2Dark,
    surfaceContainerHighest = Color(0xFF34353A),
    outline = Color(0xFF3A3B40),
    outlineVariant = Color(0xFF2C2D31),
    error = KeeperColors.bad,
)

private val Light = lightColorScheme(
    primary = KeeperColors.blueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF0B2D4D),
    secondary = KeeperColors.blue,
    onSecondary = Color.White,
    background = Color(0xFFF0F1F4),
    onBackground = Color(0xFF15171A),
    surface = Color(0xFFF0F1F4),
    onSurface = Color(0xFF15171A),
    surfaceVariant = Color(0xFFE7E8EC),
    onSurfaceVariant = Color(0xFF61646B),
    surfaceContainer = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color(0xFFF6F7F9),
    surfaceContainerHighest = Color(0xFFECEDF0),
    outline = Color(0xFFCDD0D5),
    outlineVariant = Color(0xFFE3E5E8),
    error = Color(0xFFD7261E),
)

private val DarkExtra = KeeperExtra(
    card = KeeperColors.panelDark,
    divider = Color(0xFF2C2D31),
    iconTint = KeeperColors.blueSoft,
    selectedRow = KeeperColors.blue,
    timelineBg = Color(0xFF1E1F22),
    timelineRec = Color(0xFF0E6E86),
    dark = true,
)

private val LightExtra = KeeperExtra(
    card = Color.White,
    divider = Color(0xFFE3E5E8),
    iconTint = KeeperColors.blue,
    selectedRow = Color(0xFFE5F1FF),
    timelineBg = Color(0xFFF1F2F4),
    timelineRec = Color(0xFFA6EEF0),
    dark = false,
)

/** theme: "auto" | "dark" | "light" – same values as the NVR's `/me/preferences`. */
@Composable
fun KeeperTheme(theme: String = "auto", content: @Composable () -> Unit) {
    val dark = when (theme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    CompositionLocalProvider(LocalKeeper provides if (dark) DarkExtra else LightExtra) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Typography(), content = content)
    }
}
