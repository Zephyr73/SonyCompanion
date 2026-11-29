package com.sonycompanion.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.sonycompanion.core.model.CreativeLookBackupBundle
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import kotlinx.serialization.json.Json

@Database(
    entities = [CreativeLookPresetEntity::class, PairedCameraEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class SonyCompanionDatabase : RoomDatabase() {
    abstract fun creativeLookDao(): CreativeLookDao
    abstract fun pairedCameraDao(): PairedCameraDao

    companion object {
        fun build(context: Context): SonyCompanionDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SonyCompanionDatabase::class.java,
                "sony_companion.db",
            ).build()
    }
}

/**
 * Portable JSON backup encoder/decoder for Creative Look presets.
 */
object PresetBackupCodec {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(presets: List<CreativeLookPreset>): String {
        val bundle = CreativeLookBackupBundle(presets = presets.map { it.clamped() })
        return json.encodeToString(bundle)
    }

    fun decode(rawJson: String): Result<CreativeLookBackupBundle> = runCatching {
        val decoded = json.decodeFromString<CreativeLookBackupBundle>(rawJson)
        decoded.copy(presets = decoded.presets.map { it.clamped() })
    }
}

/**
 * Default starter presets seeded on first launch.
 */
object StarterPresets {
    fun defaults(): List<CreativeLookPreset> = listOf(
        CreativeLookPreset(
            id = "starter-fl-street",
            name = "Warm Street Film",
            baseLook = CreativeLookBase.FL,
            contrast = 4,
            highlights = -3,
            shadows = 2,
            fade = 2,
            saturation = 1,
            sharpness = 3,
            sharpnessRange = 2,
            clarity = 1,
            notes = "Balanced contrast with lifted blacks for everyday street photography.",
            tags = listOf("Street", "Film"),
            isFavorite = true,
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-in-pastel",
            name = "Soft Instant Pastel",
            baseLook = CreativeLookBase.IN,
            contrast = -2,
            highlights = -4,
            shadows = 4,
            fade = 3,
            saturation = -2,
            sharpness = 2,
            sharpnessRange = 3,
            clarity = 0,
            notes = "Gentle highlights and nostalgic fade for sunny afternoons.",
            tags = listOf("Daylight", "Pastel"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-bw-crisp",
            name = "High-Contrast Mono",
            baseLook = CreativeLookBase.BW,
            contrast = 6,
            highlights = 2,
            shadows = -3,
            fade = 0,
            saturation = 0,
            sharpness = 5,
            sharpnessRange = 2,
            clarity = 3,
            notes = "Punchy monochrome for architecture and harsh light.",
            tags = listOf("B&W", "Architecture"),
            isStarter = true,
        ),
    )
}
