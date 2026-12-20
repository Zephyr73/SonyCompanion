package com.sonycompanion.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CreativeLookDao {
    @Query("SELECT * FROM creative_look_presets ORDER BY isFavorite DESC, updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<CreativeLookPresetEntity>>

    @Query("SELECT * FROM creative_look_presets")
    suspend fun getAll(): List<CreativeLookPresetEntity>

    @Query("SELECT COUNT(*) FROM creative_look_presets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CreativeLookPresetEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<CreativeLookPresetEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissing(entities: List<CreativeLookPresetEntity>)

    @Query("DELETE FROM creative_look_presets WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface PairedCameraDao {
    @Query("SELECT * FROM paired_cameras")
    fun observeAll(): Flow<List<PairedCameraEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(camera: PairedCameraEntity)

    @Query("DELETE FROM paired_cameras WHERE id = :id")
    suspend fun deleteById(id: String)
}
