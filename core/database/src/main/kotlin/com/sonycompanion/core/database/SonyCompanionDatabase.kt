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
 * Community-inspired Fujifilm simulation recipes adapted for Sony Creative Looks.
 */
object StarterPresets {
    val legacyStarterIds = listOf("starter-fl-street", "starter-in-pastel", "starter-bw-crisp")

    fun defaults(): List<CreativeLookPreset> = listOf(
        CreativeLookPreset(
            id = "starter-fuji-classic-chrome",
            name = "Fuji Classic Chrome",
            baseLook = CreativeLookBase.IN,
            contrast = 9,
            highlights = -9,
            shadows = -9,
            fade = 1,
            saturation = -2,
            sharpness = 0,
            sharpnessRange = 1,
            clarity = 0,
            includeWhiteBalance = true,
            whiteBalanceKelvin = 5500,
            wbShiftAmberBlue = -1,
            wbShiftGreenMagenta = 1,
            notes = "Subdued documentary tones with rolled-off highlights and deep matte shadows (IN base).",
            tags = listOf("Fuji", "Classic Chrome", "Street"),
            isFavorite = true,
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-fuji-classic-neg",
            name = "Fuji Classic Neg",
            baseLook = CreativeLookBase.FL,
            contrast = 3,
            highlights = -3,
            shadows = -4,
            fade = 1,
            saturation = -2,
            sharpness = 0,
            sharpnessRange = 1,
            clarity = 0,
            notes = "Punchy nostalgic contrast with muted saturation and rich greens/blues (FL base). Try -0.3 EV.",
            tags = listOf("Fuji", "Classic Neg", "Film"),
            isFavorite = true,
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-fuji-velvia",
            name = "Fuji Velvia",
            baseLook = CreativeLookBase.VV,
            contrast = 3,
            highlights = 2,
            shadows = -8,
            fade = 0,
            saturation = 3,
            sharpness = 0,
            sharpnessRange = 1,
            clarity = 1,
            notes = "Vivid slide-film saturation with dramatic crushed shadows for landscapes (VV base).",
            tags = listOf("Fuji", "Velvia", "Landscape"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-fuji-acros",
            name = "Fuji Acros",
            baseLook = CreativeLookBase.BW,
            contrast = 4,
            highlights = -1,
            shadows = -5,
            fade = 0,
            saturation = 0,
            sharpness = 3,
            sharpnessRange = 2,
            clarity = 2,
            notes = "Crisp monochrome micro-contrast with inky blacks and fine tonal gradation (BW base).",
            tags = listOf("Fuji", "Acros", "B&W"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-fuji-eterna",
            name = "Fuji Eterna Cinema",
            baseLook = CreativeLookBase.NT,
            contrast = -4,
            highlights = -3,
            shadows = 3,
            fade = 1,
            saturation = -3,
            sharpness = 1,
            sharpnessRange = 3,
            clarity = 0,
            notes = "Flat cinematic dynamic range with lifted shadows and subdued color (NT base).",
            tags = listOf("Fuji", "Eterna", "Cinema"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-portra-warm",
            name = "Kodak Portra 400",
            baseLook = CreativeLookBase.PT,
            contrast = -2,
            highlights = -2,
            shadows = 2,
            fade = 1,
            saturation = 1,
            sharpness = 2,
            sharpnessRange = 3,
            clarity = 0,
            includeWhiteBalance = true,
            whiteBalanceKelvin = 5600,
            wbShiftAmberBlue = 2,
            wbShiftGreenMagenta = 1,
            notes = "Soft skin tones, lifted shadows, and warm amber/magenta shift (PT base).",
            tags = listOf("Film", "Portra", "Portrait"),
            isStarter = true,
        ),
    )
}
