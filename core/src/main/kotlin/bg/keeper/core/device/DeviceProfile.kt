package bg.keeper.core.device

import bg.keeper.core.address.AddressParseResult
import bg.keeper.core.address.NvrAddress
import bg.keeper.core.address.NvrAddressParser
import bg.keeper.core.address.Transport
import bg.keeper.core.model.bool
import bg.keeper.core.model.long
import bg.keeper.core.model.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One saved NVR (master prompt §4.1). The password is NOT here: it lives encrypted by the Android Keystore,
 * referenced by [id], and only when the user opted in to "remember password" (default off).
 */
data class DeviceProfile(
    val id: String,
    val name: String,
    val address: NvrAddress,
    val username: String,
    val rememberPassword: Boolean = false,
    /** live tiles allowed at once on this device; null = transport default */
    val liveLimit: Int? = null,
    /** last NVR version seen (`/system/about` host.version) */
    val lastVersion: String? = null,
    val lastSeen: Long? = null,
    /** grid layout last used on this device (tiles per page) */
    val liveLayout: Int = 4,
) {
    fun toJson(): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(id))
            put("name", JsonPrimitive(name))
            put("url", JsonPrimitive(address.origin))
            put("username", JsonPrimitive(username))
            put("remember_password", JsonPrimitive(rememberPassword))
            liveLimit?.let { put("live_limit", JsonPrimitive(it)) }
            lastVersion?.let { put("last_version", JsonPrimitive(it)) }
            lastSeen?.let { put("last_seen", JsonPrimitive(it)) }
            put("live_layout", JsonPrimitive(liveLayout))
        },
    )

    companion object {
        /** Tolerant decoding; a profile whose address no longer parses is dropped (null), never guessed. */
        fun fromJson(o: JsonObject): DeviceProfile? {
            val parsed = NvrAddressParser.parse(o.str("url") ?: return null, fromQr = true)
            val address = (parsed as? AddressParseResult.Ok)?.address ?: return null
            return DeviceProfile(
                id = o.str("id") ?: return null,
                name = o.str("name") ?: address.host,
                address = address,
                username = o.str("username") ?: "",
                rememberPassword = o.bool("remember_password") ?: false,
                liveLimit = o.long("live_limit")?.toInt(),
                lastVersion = o.str("last_version"),
                lastSeen = o.long("last_seen"),
                liveLayout = o.long("live_layout")?.toInt() ?: 4,
            )
        }

        fun listToJson(list: List<DeviceProfile>) = JsonObject(mapOf("version" to JsonPrimitive(1), "devices" to JsonArray(list.map { it.toJson() })))

        fun listFromJson(o: JsonObject): List<DeviceProfile> =
            (o["devices"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::fromJson) }

        fun defaultName(a: NvrAddress): String = when (a.transport) {
            Transport.TOR -> "KEEPER (Tor)"
            Transport.YGGDRASIL -> "KEEPER (Yggdrasil)"
            Transport.DIRECT -> "KEEPER ${a.host}"
        }
    }
}
