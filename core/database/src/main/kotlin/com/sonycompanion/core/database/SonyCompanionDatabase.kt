package com.sonycompanion.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sonycompanion.core.model.CreativeLookBackupBundle
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlinx.serialization.json.Json

@Database(
    entities = [CreativeLookPresetEntity::class, PairedCameraEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class SonyCompanionDatabase : RoomDatabase() {
    abstract fun creativeLookDao(): CreativeLookDao
    abstract fun pairedCameraDao(): PairedCameraDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE creative_look_presets ADD COLUMN wbMode TEXT NOT NULL DEFAULT 'KEEP_CAMERA'",
                )
                db.execSQL(
                    "UPDATE creative_look_presets SET wbMode = 'KELVIN' WHERE includeWhiteBalance = 1",
                )
            }
        }

        fun build(context: Context): SonyCompanionDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SonyCompanionDatabase::class.java,
                "sony_companion.db",
            )
                .addMigrations(MIGRATION_1_2)
                .build()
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

    fun encode(presets: List<CreativeLookPreset>, cameraModel: String = "Sony Camera"): String {
        val bundle = CreativeLookBackupBundle(
            cameraModel = cameraModel,
            presets = presets.map { it.clamped() },
        )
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
            wbMode = WhiteBalanceMode.AWB,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 2,
            wbShiftGreenMagenta = -1,
            notes = "Subdued documentary tones with rolled-off highlights, deep matte shadows, and A+2/G+1 shift (IN base).",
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
            wbMode = WhiteBalanceMode.DAYLIGHT,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 1,
            wbShiftGreenMagenta = -2,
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
            clarity = 0,
            wbMode = WhiteBalanceMode.AWB,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 1,
            wbShiftGreenMagenta = 0,
            notes = "Vivid slide-film saturation with dramatic crushed shadows and A+1 warmth for landscapes (VV base).",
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
            wbMode = WhiteBalanceMode.AWB,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 0,
            wbShiftGreenMagenta = 0,
            notes = "Crisp monochrome micro-contrast with inky blacks and fine tonal gradation (BW base).",
            tags = listOf("Fuji", "Acros", "B&W"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-fuji-eterna",
            name = "Fuji Eterna Cinema",
            baseLook = CreativeLookBase.ST,
            contrast = -4,
            highlights = 0,
            shadows = -7,
            fade = 1,
            saturation = -2,
            sharpness = 0,
            sharpnessRange = 1,
            clarity = 0,
            wbMode = WhiteBalanceMode.AWB,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 0,
            wbShiftGreenMagenta = 0,
            notes = "Flat cinematic motion-picture curve with gentle highlights and subdued color (ST base).",
            tags = listOf("Fuji", "Eterna", "Cinema"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-portra-warm",
            name = "Kodak Portra 400",
            baseLook = CreativeLookBase.NT,
            contrast = 6,
            highlights = -9,
            shadows = -9,
            fade = 1,
            saturation = 5,
            sharpness = 0,
            sharpnessRange = 1,
            clarity = 0,
            wbMode = WhiteBalanceMode.DAYLIGHT,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 3,
            wbShiftGreenMagenta = 1,
            notes = "Warm Portra skin tones with rolled-off highlights and A+3/M+1 shift (NT base, DRO Lv5 recommended).",
            tags = listOf("Film", "Portra", "Portrait"),
            isFavorite = true,
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-kodachrome-64",
            name = "Kodachrome 64",
            baseLook = CreativeLookBase.FL,
            contrast = 3,
            highlights = -2,
            shadows = -4,
            fade = 0,
            saturation = 2,
            sharpness = 1,
            sharpnessRange = 2,
            clarity = 1,
            wbMode = WhiteBalanceMode.DAYLIGHT,
            includeWhiteBalance = true,
            wbShiftAmberBlue = 2,
            wbShiftGreenMagenta = 1,
            notes = "Classic slide film with rich reds/yellows, crisp blacks, and warm daylight cast (FL base).",
            tags = listOf("Film", "Kodachrome", "Travel"),
            isStarter = true,
        ),
        CreativeLookPreset(
            id = "starter-cinestill-800t",
            name = "CineStill 800T",
            baseLook = CreativeLookBase.FL,
            contrast = 1,
            highlights = -3,
            shadows = 2,
            fade = 2,
            saturation = -2,
            sharpness = 0,
            sharpnessRange = 1,
            clarity = 0,
            wbMode = WhiteBalanceMode.KELVIN,
            includeWhiteBalance = true,
            whiteBalanceKelvin = 3800,
            wbShiftAmberBlue = -1,
            wbShiftGreenMagenta = -1,
            notes = "Tungsten-balanced night street look at 3800K with lifted shadows and cool teal/blue cast (FL base).",
            tags = listOf("Film", "CineStill", "Night"),
            isStarter = true,
        ),
    )
}
