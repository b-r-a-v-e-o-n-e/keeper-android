package bg.keeper.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/*
 * Typed views of NVR responses, decoded from the JSON tree by hand.
 * Why not generated @Serializable classes: unknown fields are ignored by construction, missing fields get the NVR's own
 * defaults explicitly, and these mappers compile and run in the plain JVM contract tests. Field names follow
 * docs/api-contract.md (verified against pinvr 0.6.0).
 */

enum class Role(val level: Int) {
    VIEWER(0), OPERATOR(1), ADMIN(2);

    fun atLeast(other: Role) = level >= other.level

    companion object {
        /** Unknown role names get the least privilege, so the UI never offers more than the server allows. */
        fun parse(s: String?): Role = when (s) {
            "admin" -> ADMIN
            "operator" -> OPERATOR
            else -> VIEWER
        }
    }
}

data class User(
    val id: Long,
    val username: String,
    val role: Role,
    val disabled: Boolean,
    val theme: String,
    val language: String,
)

data class Me(val user: User, val twoFactor: Boolean)

data class SetupStatus(val initialized: Boolean)

enum class CamState {
    DISABLED, STARTING, CONNECTING, ONLINE, DEGRADED, OFFLINE, AUTH_FAILED, UNSUPPORTED_CODEC, UNKNOWN;

    companion object {
        fun parse(s: String?) = entries.firstOrNull { it.name.equals(s, ignoreCase = true) } ?: UNKNOWN
    }
}

data class CamStatus(
    val state: CamState,
    val live: Boolean,
    val recording: Boolean,
    val videoCodec: String?,
    val browserPlayable: Boolean,
    val transcoding: Boolean,
    val error: String?,
)

data class Transcode(val enabled: Boolean, val profile: String)

/** One slot of `GET /cameras`. Hidden cameras (`access:false`) carry only id + name. */
data class CameraItem(
    val id: String,
    val name: String,
    val access: Boolean,
    val enabled: Boolean,
    val kind: String?,
    val recordMode: String?,
    val transcode: Transcode?,
    val status: CamStatus?,
    val modeNow: String?,
) {
    val isHevc: Boolean get() = status?.videoCodec.equals("hevc", ignoreCase = true) ||
        status?.videoCodec.equals("h265", ignoreCase = true)
}

data class Segment(val name: String, val path: String, val start: Long, val end: Long, val size: Long, val destination: String)

data class Gap(val from: Long, val to: Long)

data class ExportPlan(
    val segments: Int,
    val bytes: Long,
    val coveredSecs: Long,
    val requestedSecs: Long,
    val gaps: List<Gap>,
    val maxSpanSecs: Long,
)

data class Activity(val step: Int, val values: List<Int?>, val known: Int)

data class About(val version: String?, val arch: String?, val os: String?, val lanAddresses: List<String>, val port: Int?)

data class TorNvrStatus(val available: Boolean, val enabled: Boolean, val state: String, val bootstrap: Int, val url: String?)
data class YggNvrStatus(val available: Boolean, val enabled: Boolean, val state: String, val address: String?, val activePeers: Int, val url: String?)
data class NetworkStatus(val port: Int, val lanAddresses: List<String>, val tor: TorNvrStatus, val yggdrasil: YggNvrStatus)

object Decode {
    fun user(o: JsonObject) = User(
        id = o.long("id") ?: -1,
        username = o.str("username") ?: "",
        role = Role.parse(o.str("role")),
        disabled = o.bool("disabled") ?: false,
        theme = o.str("theme") ?: "auto",
        language = o.str("language") ?: "en",
    )

    fun me(o: JsonObject) = Me(user(o.obj("user") ?: JsonObject(emptyMap())), o.bool("two_factor") ?: false)

    fun setupStatus(o: JsonObject) = SetupStatus(o.bool("initialized") ?: true)

    fun camStatus(o: JsonObject?): CamStatus? = o?.let {
        CamStatus(
            state = CamState.parse(it.str("state")),
            live = it.bool("live") ?: false,
            recording = it.bool("recording") ?: false,
            videoCodec = it.str("video_codec"),
            browserPlayable = it.bool("browser_playable") ?: false,
            transcoding = it.bool("transcoding") ?: false,
            error = it.str("error"),
        )
    }

    fun cameraItem(o: JsonObject): CameraItem {
        val cam = o.obj("camera") ?: JsonObject(emptyMap())
        val access = o.bool("access") ?: false
        return CameraItem(
            id = cam.str("id") ?: "",
            name = cam.str("name") ?: "",
            access = access,
            enabled = cam.bool("enabled") ?: true,
            kind = if (access) cam.str("kind") else null,
            recordMode = if (access) cam.str("record_mode") else null,
            transcode = if (access) cam.obj("transcode")?.let { Transcode(it.bool("enabled") ?: false, it.str("profile") ?: "balanced") } else null,
            status = if (access) camStatus(o.obj("status")) else null,
            modeNow = if (access) o.str("mode_now") else null,
        )
    }

    /** The full editable camera object (CameraView) of one camera from `GET /cameras`, for a PUT round trip. */
    fun rawCamera(list: JsonObject, id: String): JsonObject? = list.arr("cameras")
        .mapNotNull { (it as? JsonObject)?.takeIf { item -> item.bool("access") == true }?.obj("camera") }
        .firstOrNull { it.str("id") == id }

    fun cameras(o: JsonObject): List<CameraItem> = o.arr("cameras").mapNotNull { (it as? JsonObject)?.let(::cameraItem) }

    fun segments(o: JsonObject): List<Segment> = o.arr("segments").mapNotNull { e ->
        (e as? JsonObject)?.let {
            Segment(
                name = it.str("name") ?: return@let null,
                path = it.str("path") ?: return@let null,
                start = it.long("start") ?: return@let null,
                end = it.long("end") ?: return@let null,
                size = it.long("size") ?: 0,
                destination = it.str("destination") ?: "",
            )
        }
    }

    fun exportPlan(o: JsonObject) = ExportPlan(
        segments = o.long("segments")?.toInt() ?: 0,
        bytes = o.long("bytes") ?: 0,
        coveredSecs = o.long("covered_secs") ?: 0,
        requestedSecs = o.long("requested_secs") ?: 0,
        gaps = o.arr("gaps").mapNotNull { g -> (g as? JsonObject)?.let { Gap(it.long("from") ?: 0, it.long("to") ?: 0) } },
        maxSpanSecs = o.long("max_span_secs") ?: 86_400,
    )

    fun activity(o: JsonObject) = Activity(
        step = o.long("step")?.toInt() ?: 30,
        values = o.arr("values").map { (it as? JsonPrimitive)?.longOrNull?.toInt() },
        known = o.long("known")?.toInt() ?: 0,
    )

    /** Version lives in `host.version` (not top level). There is no stable device identifier in v0.6. */
    fun about(o: JsonObject): About {
        val host = o.obj("host")
        return About(
            version = host?.str("version"),
            arch = host?.str("arch"),
            os = host?.str("os"),
            lanAddresses = o.arr("lan_addresses").mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe() },
            port = o.long("port")?.toInt(),
        )
    }

    fun networkStatus(o: JsonObject): NetworkStatus {
        val tor = o.obj("tor")
        val ygg = o.obj("yggdrasil")
        val ts = tor?.obj("status")
        val ys = ygg?.obj("status")
        return NetworkStatus(
            port = o.long("port")?.toInt() ?: 17080,
            lanAddresses = o.arr("lan_addresses").mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe() },
            tor = TorNvrStatus(
                available = tor?.bool("available") ?: false,
                enabled = tor?.obj("settings")?.bool("enabled") ?: false,
                state = ts?.str("state") ?: "stopped",
                bootstrap = ts?.long("bootstrap")?.toInt() ?: 0,
                url = tor?.str("url"),
            ),
            yggdrasil = YggNvrStatus(
                available = ygg?.bool("available") ?: false,
                enabled = ygg?.obj("settings")?.bool("enabled") ?: false,
                state = ys?.str("state") ?: "stopped",
                address = ys?.str("address"),
                activePeers = ys?.long("active_peers")?.toInt() ?: 0,
                url = ygg?.str("url"),
            ),
        )
    }
}

// ----------------------------------------------------------------------------------------------- tolerant accessors

fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
fun JsonObject.arr(k: String): JsonArray = (this[k] as? JsonArray) ?: JsonArray(emptyList())
private fun JsonPrimitive.contentOrNullSafe(): String? = if (this is JsonNull) null else content

fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
