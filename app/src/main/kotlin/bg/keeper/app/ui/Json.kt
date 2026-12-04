package bg.keeper.app.ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Builds request bodies without generated serializers. Supports String, Number, Boolean, null, lists, maps and JsonElement. */
fun jo(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { it.first to je(it.second) })

fun je(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to je(it.value) })
    is Iterable<*> -> JsonArray(v.map { je(it) })
    else -> JsonPrimitive(v.toString())
}

/** Copy of [o] with some keys replaced. */
fun JsonObject.with(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(this + pairs.associate { it.first to je(it.second) })

fun JsonElement?.prim(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
