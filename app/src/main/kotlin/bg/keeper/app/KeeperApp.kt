package bg.keeper.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import bg.keeper.app.net.StackManager
import bg.keeper.core.device.DeviceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class KeeperApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        Keeper.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(Keeper.CH_NET, "Tor / Yggdrasil", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(Keeper.CH_EXPORT, "Export", NotificationManager.IMPORTANCE_LOW))
    }
}

/** Hand-written service locator (no DI framework: fewer moving parts, see docs/architecture.md). */
object Keeper {
    const val CH_NET = "keeper_net"
    const val CH_EXPORT = "keeper_export"

    lateinit var app: Application
        private set
    lateinit var devices: DeviceRepository
        private set
    lateinit var secrets: SecretBox
        private set
    lateinit var prefs: AppPrefs
        private set
    lateinit var stacks: StackManager
        private set

    fun init(a: Application) {
        app = a
        secrets = SecretBox(a)
        prefs = AppPrefs(a)
        devices = DeviceRepository(a)
        stacks = StackManager(a)
    }
}

// ------------------------------------------------------------------------------------------------- i18n (BG + EN)

/** Two-language strings kept next to the code that uses them. Follows the system language unless overridden. */
object L {
    @Volatile var bg: Boolean = Locale.getDefault().language == "bg"

    fun apply(pref: String) {
        bg = when (pref) {
            "bg" -> true
            "en" -> false
            else -> Locale.getDefault().language == "bg"
        }
    }
}

fun t(bg: String, en: String): String = if (L.bg) bg else en

// ------------------------------------------------------------------------------------------------- secrets

/**
 * AES-256-GCM with a non-exportable Android Keystore key. Used for remembered NVR passwords and the phone's
 * Yggdrasil private key. Nothing secret is ever written in clear text or logged.
 */
class SecretBox(private val ctx: Context) {
    private val alias = "keeper_secret_v1"
    private val dir = File(ctx.noBackupFilesDir, "secrets").apply { mkdirs() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun file(name: String) = File(dir, name.replace(Regex("[^A-Za-z0-9_.-]"), "_"))

    fun put(name: String, value: CharArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val bytes = String(value).toByteArray(Charsets.UTF_8)
        val enc = c.doFinal(bytes)
        bytes.fill(0)
        val blob = Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)
        file(name).writeText(blob)
    }

    fun get(name: String): CharArray? {
        val f = file(name)
        if (!f.exists()) return null
        return try {
            val (iv, enc) = f.readText().split(':', limit = 2)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            val plain = c.doFinal(Base64.decode(enc, Base64.NO_WRAP))
            String(plain, Charsets.UTF_8).toCharArray().also { plain.fill(0) }
        } catch (_: Exception) {
            null // key invalidated (e.g. screen lock removed): the user types the password again
        }
    }

    fun remove(name: String) {
        file(name).delete()
    }
}

// ------------------------------------------------------------------------------------------------- devices

class DeviceRepository(ctx: Context) {
    private val file = File(ctx.noBackupFilesDir, "devices.json")
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<DeviceProfile>> = _list.asStateFlow()

    private fun load(): List<DeviceProfile> = try {
        if (file.exists()) DeviceProfile.listFromJson(Json.parseToJsonElement(file.readText()) as JsonObject) else emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun upsert(d: DeviceProfile) {
        val l = _list.value.filter { it.id != d.id } + d
        save(l)
    }

    @Synchronized
    fun remove(id: String) {
        save(_list.value.filter { it.id != id })
        Keeper.secrets.remove("pw_$id")
    }

    fun get(id: String) = _list.value.firstOrNull { it.id == id }

    fun newId(): String = UUID.randomUUID().toString()

    private fun save(l: List<DeviceProfile>) {
        val tmp = File(file.parentFile, "devices.json.tmp")
        tmp.writeText(DeviceProfile.listToJson(l).toString())
        tmp.renameTo(file)
        _list.value = l
    }
}

// ------------------------------------------------------------------------------------------------- preferences

class AppPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("keeper", Context.MODE_PRIVATE)

    var language: String
        get() = sp.getString("language", "auto") ?: "auto"
        set(v) { sp.edit().putString("language", v).apply(); L.apply(v) }

    /** Off by default: screens with passwords / 2FA secrets block screenshots. On: screenshots everywhere. */
    var allowScreenshots: Boolean
        get() = sp.getBoolean("allow_screenshots", false)
        set(v) { sp.edit().putBoolean("allow_screenshots", v).apply() }

    var theme: String
        get() = sp.getString("theme", "auto") ?: "auto"
        set(v) { sp.edit().putString("theme", v).apply() }

    var appLock: Boolean
        get() = sp.getBoolean("app_lock", false)
        set(v) { sp.edit().putBoolean("app_lock", v).apply() }

    var keepTransportInBackground: Boolean
        get() = sp.getBoolean("keep_bg", false)
        set(v) { sp.edit().putBoolean("keep_bg", v).apply() }

    var lastDeviceId: String?
        get() = sp.getString("last_device", null)
        set(v) { sp.edit().putString("last_device", v).apply() }

    /** Yggdrasil peers of the PHONE's node (not the NVR's), one URI per entry. */
    /** Until the user edits the list, the built-in [bg.keeper.core.net.Peers.DEFAULTS]; an emptied list stays empty. */
    var yggPeers: List<String>
        get() = if (!sp.contains("ygg_peers")) bg.keeper.core.net.Peers.DEFAULTS
        else sp.getString("ygg_peers", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) { sp.edit().putString("ygg_peers", v.joinToString("\n")).apply() }

    init {
        L.apply(language)
    }
}


/**
 * Local crash report: the stack trace of the last crash is written to a private file and shown on the next start,
 * where the user can copy or share it. Nothing is sent anywhere by the app. Exception texts in this app never
 * contain passwords, cookies, tokens or keys.
 */
object CrashLog {
    private const val NAME = "last_crash.txt"
    private lateinit var file: java.io.File

    fun install(app: Application) {
        file = java.io.File(app.noBackupFilesDir, NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val version = try {
                    app.packageManager.getPackageInfo(app.packageName, 0).versionName
                } catch (_: Exception) {
                    "?"
                }
                file.writeText(
                    "KEEPER $version · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}) · " +
                        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · ${java.time.ZonedDateTime.now()}\n" +
                        "thread: ${thread.name}\n\n" + e.stackTraceToString(),
                )
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun pending(): String? = if (::file.isInitialized && file.exists()) file.readText().take(20_000) else null

    fun clear() {
        if (::file.isInitialized) file.delete()
    }
}
