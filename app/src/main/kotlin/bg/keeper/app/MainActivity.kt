package bg.keeper.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import bg.keeper.app.devices.DevicesScreen
import bg.keeper.app.files.FilesScreen
import bg.keeper.app.settings.ProfileTab
import bg.keeper.app.ui.KI
import bg.keeper.app.ui.KIcon
import bg.keeper.app.ui.theme.LocalKeeper
import androidx.compose.ui.unit.dp
import bg.keeper.app.net.Connector
import bg.keeper.app.ui.theme.KeeperTheme

/** Tiny back stack (no navigation library): screens are plain composables. */
class Nav {
    val stack = mutableStateListOf<@Composable () -> Unit>()
    fun push(screen: @Composable () -> Unit) {
        stack.add(screen)
    }

    fun pop(): Boolean = if (stack.isNotEmpty()) {
        stack.removeAt(stack.lastIndex); true
    } else false

    fun clear() = stack.clear()
}

val LocalNav = staticCompositionLocalOf { Nav() }

/**
 * FLAG_SECURE for screens that show passwords, 2FA secrets or recovery codes (no screenshots / recents preview).
 * Counted, so overlapping secure screens cannot leave it on; "allow screenshots" in Profile switches it off.
 */
class SecureFlag(private val window: android.view.Window) {
    private var count = 0

    fun push() { count++; refresh() }

    fun pop() { count = maxOf(0, count - 1); refresh() }

    fun refresh() {
        if (count > 0 && !Keeper.prefs.allowScreenshots) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

val LocalSecure = staticCompositionLocalOf<SecureFlag?> { null }

class MainActivity : FragmentActivity() {
    private var locked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        locked = Keeper.prefs.appLock
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (Keeper.prefs.appLock) locked = true
                if (!Keeper.prefs.keepTransportInBackground && Connector.active.value == null) Keeper.stacks.stopRemote()
            }
        })
        val secure = SecureFlag(window)
        setContent {
            var theme by remember { mutableStateOf(Keeper.prefs.theme) }
            var lang by remember { mutableStateOf(Keeper.prefs.language) }
            KeeperTheme(theme) {
                CompositionLocalProvider(LocalSecure provides secure) {
                    // key(lang): t() is not state-backed, so a language change rebuilds the UI.
                    androidx.compose.runtime.key(lang) {
                        if (locked) LockScreen { unlock() } else Root(onTheme = { theme = it }, onLang = { lang = it })
                    }
                    var crash by remember { mutableStateOf(CrashLog.pending()) }
                    crash?.let { report -> CrashDialog(report) { CrashLog.clear(); crash = null } }
                }
            }
        }
        if (locked) unlock()
    }

    private fun unlock() {
        val bm = BiometricManager.from(this)
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (bm.canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            locked = false // no lock method on the phone: the setting cannot be honoured, the settings screen says so
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                locked = false
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("KEEPER")
                .setSubtitle(t("Отключване", "Unlock"))
                .setAllowedAuthenticators(auth)
                .build(),
        )
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("KEEPER")
            Button(onClick = onUnlock) { Text(t("Отключи", "Unlock")) }
        }
    }
}

private enum class Tab(val icon: KI) { DEVICES(KI.HOME), FILES(KI.PHONE), PROFILE(KI.PERSON) }

private fun Tab.label() = when (this) {
    Tab.DEVICES -> t("Устройства", "Devices")
    Tab.FILES -> t("Файлове", "Files")
    Tab.PROFILE -> t("Профил", "Profile")
}

/**
 * Three tabs like the reference NVR app: Devices (list + open an NVR), Files on the phone, Profile/app settings.
 * Everything inside an NVR (live, playback, cameras, NVR settings) is pushed on the [Nav] stack without the tab bar.
 */
@Composable
private fun Root(onTheme: (String) -> Unit, onLang: (String) -> Unit) {
    val nav = remember { Nav() }
    var tab by remember { mutableStateOf(Tab.DEVICES) }
    val x = LocalKeeper.current
    val conn by Connector.active.collectAsState()
    // Signed out / session lost: leave the NVR screens (they need a connection).
    androidx.compose.runtime.LaunchedEffect(conn) { if (conn == null) nav.clear() }
    BackHandler(enabled = nav.stack.isNotEmpty()) { nav.pop() }
    CompositionLocalProvider(LocalNav provides nav) {
        val top = nav.stack.lastOrNull()
        if (top != null) {
            top()
        } else {
            Scaffold(
                containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background,
                bottomBar = {
                    NavigationBar(containerColor = x.card) {
                        Tab.entries.forEach { tb ->
                            val sel = tb == tab
                            val col = if (sel) androidx.compose.material3.MaterialTheme.colorScheme.primary else androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                            NavigationBarItem(
                                selected = sel,
                                onClick = { tab = tb },
                                icon = { KIcon(tb.icon, col, size = 26.dp) },
                                label = { Text(tb.label(), maxLines = 1, color = col) },
                                colors = androidx.compose.material3.NavigationBarItemDefaults.colors(indicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                            )
                        }
                    }
                },
            ) { inner ->
                Box(Modifier.padding(inner)) {
                    when (tab) {
                        Tab.DEVICES -> DevicesScreen()
                        Tab.FILES -> FilesScreen()
                        Tab.PROFILE -> ProfileTab(onTheme = onTheme, onLang = onLang)
                    }
                }
            }
        }
    }
}


/** Shown once after a crash: the report stays on the phone unless the user copies or shares it. */
@Composable
private fun CrashDialog(report: String, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(t("Приложението се затвори неочаквано", "The app closed unexpectedly")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(t("Отчетът е само на телефона. Копирайте го или го споделете, за да се намери причината.", "The report stays on this phone. Copy or share it so the cause can be found."))
                Text(report, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, report)
                ctx.startActivity(android.content.Intent.createChooser(send, "KEEPER crash"))
            }) { Text(t("Сподели", "Share")) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                androidx.compose.material3.TextButton(onClick = {
                    ctx.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("KEEPER crash", report))
                }) { Text(t("Копирай", "Copy")) }
                androidx.compose.material3.TextButton(onClick = onClose) { Text(t("Изтрий", "Delete")) }
            }
        },
    )
}
