package com.sonycompanion.core.model

import kotlinx.serialization.json.Json

/**
 * Shared `kotlinx.serialization.Json` configurations for persistence, backups,
 * and Compose state saving so unknown fields from newer versions never crash restores.
 */
object SonyJson {
    val Default: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val Pretty: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
}
