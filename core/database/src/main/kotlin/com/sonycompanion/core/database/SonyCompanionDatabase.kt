package com.sonycompanion.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sonycompanion.core.model.CreativeLookBackupBundle
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import kotlinx.serialization.json.Json

@Database(
    entities = [
        CreativeLookPresetEntity::class,
        PictureProfilePresetEntity::class,
        PairedCameraEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class SonyCompanionDatabase : RoomDatabase() {
    abstract fun creativeLookDao(): CreativeLookDao
    abstract fun pictureProfileDao(): PictureProfileDao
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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `creative_look_presets_new` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `baseLook` TEXT NOT NULL,
                        `targetSlot` TEXT NOT NULL,
                        `contrast` INTEGER NOT NULL,
                        `highlights` INTEGER NOT NULL,
                        `shadows` INTEGER NOT NULL,
                        `fade` INTEGER NOT NULL,
                        `saturation` INTEGER NOT NULL,
                        `sharpness` INTEGER NOT NULL,
                        `sharpnessRange` INTEGER NOT NULL,
                        `clarity` INTEGER NOT NULL,
                        `wbMode` TEXT NOT NULL,
                        `includeWhiteBalance` INTEGER NOT NULL,
                        `whiteBalanceKelvin` INTEGER NOT NULL,
                        `wbShiftAmberBlue` REAL NOT NULL,
                        `wbShiftGreenMagenta` REAL NOT NULL,
                        `notes` TEXT NOT NULL,
                        `tagsCsv` TEXT NOT NULL,
                        `isFavorite` INTEGER NOT NULL,
                        `isStarter` INTEGER NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `creative_look_presets_new` (
                        `id`, `name`, `baseLook`, `targetSlot`, `contrast`, `highlights`,
                        `shadows`, `fade`, `saturation`, `sharpness`, `sharpnessRange`,
                        `clarity`, `wbMode`, `includeWhiteBalance`, `whiteBalanceKelvin`,
                        `wbShiftAmberBlue`, `wbShiftGreenMagenta`, `notes`, `tagsCsv`,
                        `isFavorite`, `isStarter`, `updatedAtEpochMs`
                    )
                    SELECT
                        `id`, `name`, `baseLook`, `targetSlot`, `contrast`, `highlights`,
                        `shadows`, `fade`, `saturation`, `sharpness`, `sharpnessRange`,
                        `clarity`, `wbMode`, `includeWhiteBalance`, `whiteBalanceKelvin`,
                        CAST(`wbShiftAmberBlue` AS REAL), CAST(`wbShiftGreenMagenta` AS REAL),
                        `notes`, `tagsCsv`, `isFavorite`, `isStarter`, `updatedAtEpochMs`
                    FROM `creative_look_presets`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `creative_look_presets`")
                db.execSQL("ALTER TABLE `creative_look_presets_new` RENAME TO `creative_look_presets`")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `picture_profile_presets` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `slot` TEXT NOT NULL,
                        `wbMode` TEXT NOT NULL,
                        `whiteBalanceKelvin` INTEGER NOT NULL,
                        `wbShiftAmberBlue` REAL NOT NULL,
                        `wbShiftGreenMagenta` REAL NOT NULL,
                        `notes` TEXT NOT NULL,
                        `tagsCsv` TEXT NOT NULL,
                        `isFavorite` INTEGER NOT NULL,
                        `isStarter` INTEGER NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        fun build(context: Context): SonyCompanionDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SonyCompanionDatabase::class.java,
                "sony_companion.db",
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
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

    fun encode(
        presets: List<CreativeLookPreset>,
        pictureProfiles: List<PictureProfilePreset> = emptyList(),
        cameraModel: String = "Sony Camera",
    ): String {
        val bundle = CreativeLookBackupBundle(
            cameraModel = cameraModel,
            presets = presets.map { it.clamped() },
            pictureProfiles = pictureProfiles.map { it.clamped() },
        )
        return json.encodeToString(bundle)
    }

    fun decode(rawJson: String): Result<CreativeLookBackupBundle> = runCatching {
        val decoded = json.decodeFromString<CreativeLookBackupBundle>(rawJson)
        decoded.copy(
            presets = decoded.presets.map { it.clamped() },
            pictureProfiles = decoded.pictureProfiles.map { it.clamped() },
        )
    }
}

/**
 * Default starter Creative Look presets shipped in public builds.
 * Public and repository builds intentionally ship an empty list (`emptyList()`).
 */
object StarterPresets {
    const val CURRENT_VERSION = 3

    fun defaults(): List<CreativeLookPreset> = emptyList()
}
