package com.ssh1001.app.core

import kotlinx.serialization.json.Json

object CoreJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
        explicitNulls = false
    }
}
