package com.stmac.radarui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun JsonObject.prim(key: String): JsonPrimitive? {
    val element = this[key] ?: return null
    if (element is JsonNull || element !is JsonPrimitive) return null
    return element
}

fun JsonObject.str(key: String): String? {
    val text = prim(key)?.contentOrNull?.trim().orEmpty()
    return text.ifEmpty { null }
}

fun JsonObject.dbl(key: String): Double? {
    val raw = prim(key)?.contentOrNull?.trim().orEmpty()
    if (raw.equals("ground", ignoreCase = true) || raw.equals("null", ignoreCase = true)) return null
    return raw.toDoubleOrNull()
}

fun JsonObject.intOrNull(key: String): Int? = dbl(key)?.toInt()

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

fun JsonObject.bool(key: String): Boolean? {
    val text = prim(key)?.contentOrNull ?: return null
    return when (text) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

fun JsonElement.asObject(): JsonObject = this as JsonObject
