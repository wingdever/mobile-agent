package com.wing.mobileagent.config

import kotlinx.serialization.json.Json

object JsonCodec {
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        prettyPrint = false
        encodeDefaults = true
    }
}
