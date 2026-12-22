package com.sonycompanion.core.database

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SonyCompanionDatabaseMigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        SonyCompanionDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migrate2To4ValidatesSchema() {
        val dbName = "migration-2-to-4.db"
        ApplicationProvider.getApplicationContext<Context>().getDatabasePath(dbName).parentFile?.mkdirs()
        helper.createDatabase(dbName, 2).apply {
            execSQL(
                """
                INSERT INTO creative_look_presets (
                    id, name, baseLook, targetSlot, contrast, highlights, shadows, fade,
                    saturation, sharpness, sharpnessRange, clarity, wbMode,
                    includeWhiteBalance, whiteBalanceKelvin, wbShiftAmberBlue, wbShiftGreenMagenta,
                    notes, tagsCsv, isFavorite, isStarter, updatedAtEpochMs
                ) VALUES (
                    'look-v2', 'Film Warm', 'FL', 'FL', 2, -1, 1, 0,
                    3, 4, 3, 1, 'KELVIN',
                    1, 5600, 2, -1,
                    'notes', 'warm', 1, 0, 1700000000000
                )
                """.trimIndent(),
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            dbName,
            4,
            true,
            SonyCompanionDatabase.MIGRATION_2_3,
            SonyCompanionDatabase.MIGRATION_3_4,
        )

        migrated.query(
            "SELECT name, wbShiftAmberBlue, wbShiftGreenMagenta FROM creative_look_presets WHERE id = 'look-v2'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Film Warm", cursor.getString(0))
            assertEquals(2.0, cursor.getDouble(1), 1e-6)
            assertEquals(-1.0, cursor.getDouble(2), 1e-6)
        }

        migrated.execSQL(
            """
            INSERT INTO picture_profile_presets (
                id, name, slot, wbMode, whiteBalanceKelvin, wbShiftAmberBlue, wbShiftGreenMagenta,
                notes, tagsCsv, isFavorite, isStarter, updatedAtEpochMs
            ) VALUES (
                'pp-v4', 'S-Cinetone', 'PP11', 'KELVIN', 5500, 0.5, -0.25,
                'cine', 'cinema', 1, 0, 1700000000001
            )
            """.trimIndent(),
        )
        migrated.close()

        val migratedV5 = helper.runMigrationsAndValidate(
            dbName,
            5,
            true,
            SonyCompanionDatabase.MIGRATION_4_5,
        )
        migratedV5.query(
            "SELECT slot, customizeParameters, parametersJson, userLutIndex FROM picture_profile_presets WHERE id = 'pp-v4'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("PP11", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals("", cursor.getString(2))
            assertTrue(cursor.isNull(3))
        }
        migratedV5.execSQL(
            """
            INSERT INTO picture_profile_presets (
                id, name, slot, customizeParameters, parametersJson, userLutIndex,
                wbMode, whiteBalanceKelvin, wbShiftAmberBlue, wbShiftGreenMagenta,
                notes, tagsCsv, isFavorite, isStarter, updatedAtEpochMs
            ) VALUES (
                'pp-v5', 'Custom PP1', 'PP1', 1, '{"blackLevel":-5}', NULL,
                'KEEP_CAMERA', 5500, 0.0, 0.0,
                'custom', 'cine', 0, 0, 1700000000002
            )
            """.trimIndent(),
        )
        migratedV5.query(
            "SELECT customizeParameters, parametersJson FROM picture_profile_presets WHERE id = 'pp-v5'",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
            assertEquals("{\"blackLevel\":-5}", cursor.getString(1))
        }
        migratedV5.close()
    }

    @Test
    fun `migrate 1 to 2 backfills wbMode KELVIN when includeWhiteBalance is 1`() {
        val dbName = "migration-1-to-2.db"
        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory = FrameworkSQLiteOpenHelperFactory()
        val openHelper = factory.create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(
                    object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL(
                                """
                                CREATE TABLE creative_look_presets (
                                    id TEXT NOT NULL PRIMARY KEY,
                                    name TEXT NOT NULL,
                                    baseLook TEXT NOT NULL,
                                    targetSlot TEXT NOT NULL,
                                    contrast INTEGER NOT NULL,
                                    highlights INTEGER NOT NULL,
                                    shadows INTEGER NOT NULL,
                                    fade INTEGER NOT NULL,
                                    saturation INTEGER NOT NULL,
                                    sharpness INTEGER NOT NULL,
                                    sharpnessRange INTEGER NOT NULL,
                                    clarity INTEGER NOT NULL,
                                    includeWhiteBalance INTEGER NOT NULL,
                                    whiteBalanceKelvin INTEGER NOT NULL,
                                    wbShiftAmberBlue INTEGER NOT NULL,
                                    wbShiftGreenMagenta INTEGER NOT NULL,
                                    notes TEXT NOT NULL,
                                    tagsCsv TEXT NOT NULL,
                                    isFavorite INTEGER NOT NULL,
                                    isStarter INTEGER NOT NULL,
                                    updatedAtEpochMs INTEGER NOT NULL
                                )
                                """.trimIndent(),
                            )
                        }

                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                )
                .build(),
        )
        val v1Db = openHelper.writableDatabase
        v1Db.execSQL(
            """
            INSERT INTO creative_look_presets VALUES (
                'p-kelvin', 'Kelvin Preset', 'FL', 'FL', 0, 0, 0, 0, 0, 0, 3, 0,
                1, 5200, 1, 0, '', '', 0, 0, 100
            )
            """.trimIndent(),
        )
        v1Db.execSQL(
            """
            INSERT INTO creative_look_presets VALUES (
                'p-keep', 'Keep Preset', 'NT', 'NT', 0, 0, 0, 0, 0, 0, 3, 0,
                0, 5500, 0, 0, '', '', 0, 0, 101
            )
            """.trimIndent(),
        )
        SonyCompanionDatabase.MIGRATION_1_2.migrate(v1Db)
        v1Db.query("SELECT id, wbMode FROM creative_look_presets ORDER BY id").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("p-keep", cursor.getString(0))
            assertEquals("KEEP_CAMERA", cursor.getString(1))
            assertTrue(cursor.moveToNext())
            assertEquals("p-kelvin", cursor.getString(0))
            assertEquals("KELVIN", cursor.getString(1))
        }
        v1Db.close()
        openHelper.close()
    }
}
