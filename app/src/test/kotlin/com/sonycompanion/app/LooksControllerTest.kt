package com.sonycompanion.app

import com.sonycompanion.app.di.CameraPreferencesStore
import com.sonycompanion.app.viewmodel.syncStarterPresets
import com.sonycompanion.core.database.CreativeLookDao
import com.sonycompanion.core.database.CreativeLookPresetEntity
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LooksControllerTest {

    private class FakeCreativeLookDao(
        initial: List<CreativeLookPresetEntity> = emptyList(),
    ) : CreativeLookDao {
        private val items = LinkedHashMap<String, CreativeLookPresetEntity>().apply {
            initial.forEach { put(it.id, it) }
        }
        private val flow = MutableStateFlow(items.values.toList())

        override fun observeAll(): Flow<List<CreativeLookPresetEntity>> = flow.map { it }

        override suspend fun getAll(): List<CreativeLookPresetEntity> = items.values.toList()

        override suspend fun count(): Int = items.size

        override suspend fun upsert(entity: CreativeLookPresetEntity) {
            items[entity.id] = entity
            flow.value = items.values.toList()
        }

        override suspend fun upsertAll(entities: List<CreativeLookPresetEntity>) {
            entities.forEach { items[it.id] = it }
            flow.value = items.values.toList()
        }

        override suspend fun insertMissing(entities: List<CreativeLookPresetEntity>) {
            entities.forEach { items.putIfAbsent(it.id, it) }
            flow.value = items.values.toList()
        }

        override suspend fun deleteById(id: String) {
            items.remove(id)
            flow.value = items.values.toList()
        }
    }

    private class FakePreferencesStore(
        var starterVersion: Int = 1,
    ) : CameraPreferencesStore {
        override fun loadConnectionState() = ConnectionUiState()
        override fun saveKnownCamera(address: String, name: String) = Unit
        override fun clearSavedCamera() = Unit
        override fun setAutoConnectEnabled(enabled: Boolean) = Unit
        override fun setGpsSyncEnabled(enabled: Boolean) = Unit
        override fun getStarterPresetsVersion(): Int = starterVersion
        override fun setStarterPresetsVersion(version: Int) {
            starterVersion = version
        }

        override suspend fun loadTransferSettings() = TransferSettings()
        override suspend fun saveTransferSettings(settings: TransferSettings) = Unit
    }

    @Test
    fun `syncStarterPresets with empty defaults never deletes existing starter or user presets`() = runTest {
        val existingStarter = CreativeLookPresetEntity.fromModel(
            CreativeLookPreset(
                id = "starter-fuji-classic-chrome",
                name = "Classic Chrome (Tweaked)",
                baseLook = CreativeLookBase.IN,
                contrast = 7,
                isStarter = true,
            ),
        )
        val userPreset = CreativeLookPresetEntity.fromModel(
            CreativeLookPreset(
                id = "user-custom-1",
                name = "My Street Look",
                baseLook = CreativeLookBase.FL,
                isStarter = false,
            ),
        )
        val dao = FakeCreativeLookDao(listOf(existingStarter, userPreset))
        val prefs = FakePreferencesStore(starterVersion = 2)

        syncStarterPresets(
            lookDao = dao,
            preferencesStore = prefs,
            defaults = emptyList(),
            currentVersion = 3,
        )

        val remaining = dao.getAll().associateBy { it.id }
        assertEquals(2, remaining.size)
        assertTrue("starter-fuji-classic-chrome" in remaining)
        assertEquals("Classic Chrome (Tweaked)", remaining["starter-fuji-classic-chrome"]?.name)
        assertTrue("user-custom-1" in remaining)
    }

    @Test
    fun `syncStarterPresets inserts only missing defaults and does not overwrite user edits`() = runTest {
        val editedExisting = CreativeLookPresetEntity.fromModel(
            CreativeLookPreset(
                id = "starter-a",
                name = "Edited By User",
                contrast = 9,
                isStarter = true,
            ),
        )
        val dao = FakeCreativeLookDao(listOf(editedExisting))
        val prefs = FakePreferencesStore(starterVersion = 2)
        val defaults = listOf(
            CreativeLookPreset(id = "starter-a", name = "Default A", contrast = 0, isStarter = true),
            CreativeLookPreset(id = "starter-b", name = "Default B", contrast = 3, isStarter = true),
        )

        syncStarterPresets(
            lookDao = dao,
            preferencesStore = prefs,
            defaults = defaults,
            currentVersion = 4,
        )

        val all = dao.getAll().associateBy { it.id }
        assertEquals(2, all.size)
        assertEquals("Edited By User", all["starter-a"]?.name)
        assertEquals(9, all["starter-a"]?.contrast)
        assertEquals("Default B", all["starter-b"]?.name)
        assertEquals(4, prefs.starterVersion)

        // User deletes all presets; subsequent app launch at same version must not re-seed them.
        dao.deleteById("starter-a")
        dao.deleteById("starter-b")
        syncStarterPresets(
            lookDao = dao,
            preferencesStore = prefs,
            defaults = defaults,
            currentVersion = 4,
        )
        assertTrue(dao.getAll().isEmpty())
    }
}
