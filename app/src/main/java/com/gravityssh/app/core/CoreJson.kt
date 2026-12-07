package com.gravityssh.app.core

import kotlinx.serialization.json.Json

object CoreJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
        explicitNulls = false
    }
}
