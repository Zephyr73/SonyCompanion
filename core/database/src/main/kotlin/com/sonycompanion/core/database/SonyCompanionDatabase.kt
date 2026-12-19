package com.sonycompanion.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sonycompanion.core.model.CreativeLookBackupBundle
import com.sonycompanion.core.model.CreativeLookPreset
import kotlinx.serialization.json.Json

@Database(
    entities = [CreativeLookPresetEntity::class, PairedCameraEntity::class],
    version = 2,
    exportSchema = true,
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
 * Default starter Creative Look presets shipped in public builds.
 * Public and repository builds intentionally ship an empty list (`emptyList()`).
 */
object StarterPresets {
    const val CURRENT_VERSION = 3

    val legacyStarterIds = listOf(
        "starter-fl-street",
        "starter-in-pastel",
        "starter-bw-crisp",
        "starter-fuji-classic-chrome",
        "starter-fuji-classic-neg",
        "starter-fuji-velvia",
        "starter-fuji-acros",
        "starter-fuji-eterna",
        "starter-portra-warm",
        "starter-kodachrome-64",
        "starter-cinestill-800t",
    )

    fun defaults(): List<CreativeLookPreset> = emptyList()
}
