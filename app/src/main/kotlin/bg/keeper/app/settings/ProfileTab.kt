package bg.keeper.app.settings

import androidx.biometric.BiometricManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import bg.keeper.app.Keeper
import bg.keeper.app.LocalNav
import bg.keeper.app.admin.NvrSettingsScreen
import bg.keeper.app.admin.ProfileScreen
import bg.keeper.app.devices.transportLabel
import bg.keeper.app.net.Connector
import bg.keeper.app.t
import bg.keeper.app.ui.KI
import bg.keeper.app.ui.KIcon
import bg.keeper.app.ui.ListGroup
import bg.keeper.app.ui.ListRow
import bg.keeper.app.ui.Page
import bg.keeper.app.ui.Segmented
import bg.keeper.app.ui.theme.LocalKeeper

/** Profile tab: who is signed in, the app's look (light / dark), language, lock, Tor/Yggdrasil, about. */
@Composable
fun ProfileTab(onTheme: (String) -> Unit, onLang: (String) -> Unit) {
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val x = LocalKeeper.current
    val c = Connector.active.collectAsState().value
    var theme by remember { mutableStateOf(Keeper.prefs.theme) }
    var lang by remember { mutableStateOf(Keeper.prefs.language) }
    var lock by remember { mutableStateOf(Keeper.prefs.appLock) }
    var keepBg by remember { mutableStateOf(Keeper.prefs.keepTransportInBackground) }
    var shots by remember { mutableStateOf(Keeper.prefs.allowScreenshots) }
    val secureFlag = bg.keeper.app.LocalSecure.current
    val canLock = remember {
        BiometricManager.from(ctx).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    }
    Page(t("Профил", "Profile"), onBack = null) {
        // ---- who
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(x.card).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            KIcon(KI.PERSON, x.iconTint, size = 44.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                if (c != null) {
                    Text(c.me?.user?.username ?: "?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${c.device.name} · ${transportLabel(c.transport)} · ${c.me?.user?.role?.name?.lowercase() ?: ""}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(t("Не сте свързани", "Not connected"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(t("Изберете NVR от „Устройства“", "Pick an NVR in Devices"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (c != null) {
            ListGroup {
                ListRow(t("Моят профил в NVR (парола, 2FA)", "My NVR profile (password, 2FA)")) { nav.push { ProfileScreen(onBack = { nav.pop() }) } }
                ListRow(t("Настройки на NVR", "NVR settings")) { nav.push { NvrSettingsScreen(onBack = { nav.pop() }) } }
                ListRow(t("Изход от NVR", "Sign out of the NVR"), danger = true) { Connector.disconnect() }
            }
        }

        // ---- look
        Text(t("ВЪНШЕН ВИД", "APPEARANCE"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(x.card).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(t("Тема", "Theme"), fontWeight = FontWeight.SemiBold)
            Segmented(listOf("light" to t("Светла", "Light"), "dark" to t("Тъмна", "Dark"), "auto" to t("Системна", "System")), theme) {
                theme = it; Keeper.prefs.theme = it; onTheme(it)
            }
            Text(t("Език", "Language"), fontWeight = FontWeight.SemiBold)
            Segmented(listOf("bg" to "Български", "en" to "English", "auto" to t("Системен", "System")), lang) {
                lang = it; Keeper.prefs.language = it; onLang(it)
            }
        }

        // ---- security
        Text(t("СИГУРНОСТ И МРЕЖА", "SECURITY AND NETWORK"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(x.card).padding(horizontal = 14.dp, vertical = 6.dp)) {
            ToggleRow(t("Заключване с биометрия/PIN", "Lock with biometrics/PIN"), lock, enabled = canLock) { lock = it; Keeper.prefs.appLock = it }
            if (!canLock) Text(t("Телефонът няма зададено заключване на екрана.", "The phone has no screen lock set."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ToggleRow(t("Tor/Yggdrasil активни във фон", "Keep Tor/Yggdrasil in the background"), keepBg) { keepBg = it; Keeper.prefs.keepTransportInBackground = it }
            ToggleRow(t("Разреши екранни снимки навсякъде", "Allow screenshots everywhere"), shots) {
                shots = it; Keeper.prefs.allowScreenshots = it; secureFlag?.refresh()
            }
            Text(
                if (shots) t("Внимание: екраните с пароли, 2FA ключове и резервни кодове вече могат да се снимат и се виждат в „Скорошни“.", "Warning: screens with passwords, 2FA keys and recovery codes can now be captured and show in Recents.")
                else t("Екраните с пароли и 2FA са защитени от снимки. Останалите могат да се снимат.", "Screens with passwords and 2FA block screenshots. All others can be captured."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ListGroup {
            ListRow(t("Tor и Yggdrasil на телефона", "Tor and Yggdrasil on this phone")) { nav.push { TransportScreen(onBack = { nav.pop() }) } }
        }

        // ---- about
        ListGroup {
            ListRow(t("За приложението", "About the app"), value = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName) {
                nav.push { AboutAppScreen(onBack = { nav.pop() }) }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
fun AboutAppScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Page(t("За приложението", "About the app"), onBack = onBack) {
        bg.keeper.app.ui.Section("KEEPER Android") {
            bg.keeper.app.ui.KV(t("Версия", "Version"), ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName)
            Text(t("Клиент за KEEPER NVR. Без телеметрия и без анализи. Паролите се пазят само ако изрично изберете „Запомни“, криптирани с Android Keystore. Сесийните бисквитки са само в паметта. Последният кадър на всяко NVR се пази в кеша на приложението за списъка с устройства.", "Client for KEEPER NVR. No telemetry, no analytics. Passwords are kept only if you choose \"Remember\", encrypted with the Android Keystore. Session cookies live in memory only. The last frame of each NVR is kept in the app cache for the device list."))
        }
        bg.keeper.app.ui.Section(t("Лицензи", "Licences")) {
            Text("Tor (BSD-3, Guardian Project tor-android), Yggdrasil/yggstack (LGPLv3 + linking exception), gVisor (Apache-2.0), ZXing (Apache-2.0), AndroidX / CameraX / Media3 / OkHttp (Apache-2.0).", style = MaterialTheme.typography.bodySmall)
        }
    }
}
