package com.wing.mobileagent.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

fun JsonElement.stringOrNull(): String? = (this as? JsonPrimitive)?.content

fun JsonObject.string(key: String): String? = this[key]?.stringOrNull()

fun JsonObject.long(key: String): Long? = string(key)?.toLongOrNull()

fun JsonObject.int(key: String): Int? = string(key)?.toIntOrNull()

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
