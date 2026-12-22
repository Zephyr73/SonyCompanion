package com.sonycompanion.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.CreativeLookSlot
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlinx.serialization.json.Json

private val entityJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Entity(tableName = "creative_look_presets")
data class CreativeLookPresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val baseLook: String,
    val targetSlot: String,
    val contrast: Int,
    val highlights: Int,
    val shadows: Int,
    val fade: Int,
    val saturation: Int,
    val sharpness: Int,
    val sharpnessRange: Int,
    val clarity: Int,
    val wbMode: String = WhiteBalanceMode.KEEP_CAMERA.name,
    val includeWhiteBalance: Boolean,
    val whiteBalanceKelvin: Int,
    val wbShiftAmberBlue: Double,
    val wbShiftGreenMagenta: Double,
    val notes: String,
    val tagsCsv: String,
    val isFavorite: Boolean,
    val isStarter: Boolean,
    val updatedAtEpochMs: Long,
) {
    fun toModel(): CreativeLookPreset {
        val resolvedWb = WhiteBalanceMode.entries.firstOrNull { it.name == wbMode }
            ?: if (includeWhiteBalance) WhiteBalanceMode.KELVIN else WhiteBalanceMode.KEEP_CAMERA
        return CreativeLookPreset(
            id = id,
            name = name,
            baseLook = CreativeLookBase.entries.firstOrNull { it.name == baseLook } ?: CreativeLookBase.ST,
            targetSlot = CreativeLookSlot.entries.firstOrNull { it.name == targetSlot } ?: CreativeLookSlot.ACTIVE,
            contrast = contrast,
            highlights = highlights,
            shadows = shadows,
            fade = fade,
            saturation = saturation,
            sharpness = sharpness,
            sharpnessRange = sharpnessRange,
            clarity = clarity,
            wbMode = resolvedWb,
            includeWhiteBalance = resolvedWb != WhiteBalanceMode.KEEP_CAMERA,
            whiteBalanceKelvin = whiteBalanceKelvin,
            wbShiftAmberBlue = wbShiftAmberBlue,
            wbShiftGreenMagenta = wbShiftGreenMagenta,
            notes = notes,
            tags = tagsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            isFavorite = isFavorite,
            isStarter = isStarter,
            updatedAtEpochMs = updatedAtEpochMs,
        ).clamped()
    }

    companion object {
        fun fromModel(preset: CreativeLookPreset): CreativeLookPresetEntity {
            val clean = preset.clamped()
            return CreativeLookPresetEntity(
                id = clean.id,
                name = clean.name,
                baseLook = clean.baseLook.name,
                targetSlot = clean.targetSlot.name,
                contrast = clean.contrast,
                highlights = clean.highlights,
                shadows = clean.shadows,
                fade = clean.fade,
                saturation = clean.saturation,
                sharpness = clean.sharpness,
                sharpnessRange = clean.sharpnessRange,
                clarity = clean.clarity,
                wbMode = clean.effectiveWbMode.name,
                includeWhiteBalance = clean.effectiveWbMode != WhiteBalanceMode.KEEP_CAMERA,
                whiteBalanceKelvin = clean.whiteBalanceKelvin,
                wbShiftAmberBlue = clean.wbShiftAmberBlue,
                wbShiftGreenMagenta = clean.wbShiftGreenMagenta,
                notes = clean.notes,
                tagsCsv = clean.tags.joinToString(","),
                isFavorite = clean.isFavorite,
                isStarter = clean.isStarter,
                updatedAtEpochMs = clean.updatedAtEpochMs,
            )
        }
    }
}

@Entity(tableName = "picture_profile_presets")
data class PictureProfilePresetEntity(
    @PrimaryKey val id: String,
    val name: String,
    val slot: String,
    val customizeParameters: Boolean = false,
    val parametersJson: String = "",
    val userLutIndex: Int? = null,
    val wbMode: String = WhiteBalanceMode.KEEP_CAMERA.name,
    val whiteBalanceKelvin: Int,
    val wbShiftAmberBlue: Double,
    val wbShiftGreenMagenta: Double,
    val notes: String,
    val tagsCsv: String,
    val isFavorite: Boolean,
    val isStarter: Boolean,
    val updatedAtEpochMs: Long,
) {
    fun toModel(): PictureProfilePreset {
        val resolvedSlot = PictureProfileSlot.entries.firstOrNull { it.name == slot } ?: PictureProfileSlot.PP11
        val resolvedParams = if (parametersJson.isNotBlank()) {
            runCatching { entityJson.decodeFromString<PictureProfileParameters>(parametersJson) }
                .getOrElse { PictureProfileParameters.defaultsForSlot(resolvedSlot) }
        } else {
            PictureProfileParameters.defaultsForSlot(resolvedSlot)
        }
        return PictureProfilePreset(
            id = id,
            name = name,
            slot = resolvedSlot,
            customizeParameters = customizeParameters,
            parameters = resolvedParams,
            userLutIndex = userLutIndex,
            wbMode = WhiteBalanceMode.entries.firstOrNull { it.name == wbMode } ?: WhiteBalanceMode.KEEP_CAMERA,
            whiteBalanceKelvin = whiteBalanceKelvin,
            wbShiftAmberBlue = wbShiftAmberBlue,
            wbShiftGreenMagenta = wbShiftGreenMagenta,
            notes = notes,
            tags = tagsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            isFavorite = isFavorite,
            isStarter = isStarter,
            updatedAtEpochMs = updatedAtEpochMs,
        ).clamped()
    }

    companion object {
        fun fromModel(preset: PictureProfilePreset): PictureProfilePresetEntity {
            val clean = preset.clamped()
            return PictureProfilePresetEntity(
                id = clean.id,
                name = clean.name,
                slot = clean.slot.name,
                customizeParameters = clean.customizeParameters,
                parametersJson = entityJson.encodeToString(clean.parameters),
                userLutIndex = clean.userLutIndex,
                wbMode = clean.wbMode.name,
                whiteBalanceKelvin = clean.whiteBalanceKelvin,
                wbShiftAmberBlue = clean.wbShiftAmberBlue,
                wbShiftGreenMagenta = clean.wbShiftGreenMagenta,
                notes = clean.notes,
                tagsCsv = clean.tags.joinToString(","),
                isFavorite = clean.isFavorite,
                isStarter = clean.isStarter,
                updatedAtEpochMs = clean.updatedAtEpochMs,
            )
        }
    }
}

@Entity(tableName = "paired_cameras")
data class PairedCameraEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val modelName: String,
    val bleAddress: String?,
    val wifiSsid: String?,
    val lastIpAddress: String,
    val accessAuthenEnabled: Boolean,
    val accessAuthenUsername: String,
    val accessAuthenPassword: String,
    val gpsSyncEnabled: Boolean,
)
