package com.sonycompanion.core.ptp

import com.sonycompanion.core.model.PictureProfileBlackGammaRange
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileDetailBwBalance
import com.sonycompanion.core.model.PictureProfileDetailMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileKneeSensitivity
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.model.WhiteBalanceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SonyPictureProfileApplierTest {

    private class FakePpTransport(
        var includePpProp: Boolean = true,
        var ppGetSet: Int = 1,
        var ppEnabled: Int = PtpConstants.PROP_ENABLE_TRUE,
        var ppCurrent: Long = 0x00L,
        var ppEnumValues: List<Long> = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L),
        var exposureMode: Long? = 0x8053L, // Movie M
        var exposureProgram: Long? = null,
        var recordingState: Long? = 0L,
        var recordingEnumValues: List<Long> = listOf(0L, 1L),
        var wbCode: Long = 0x0002L,
        var colorTemp: Long = 5500L,
        var abValue: Long = 0L,
        var gmValue: Long = 0L,
        var userLutIndex: Long = 1L,
        var ppWriteResponse: Int = PtpConstants.RESP_OK,
        var silentlyIgnorePpWrite: Boolean = false,
        var includeExtraArrayProp: Boolean = false,
        var hlgStillValue: Long = PtpConstants.HLG_STILL_OFF,
        var hlgStillEnabled: Int = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
        var logShootingActive: Boolean = false,
        initialParams: PictureProfileParameters = PictureProfileParameters(),
    ) : SonyRemoteTransport {
        val writes = mutableListOf<Pair<Int, Long>>()
        val ppValues = mutableMapOf(
            PtpConstants.DPC_SONY_PP_BLACK_LEVEL to initialParams.blackLevel.toLong(),
            PtpConstants.DPC_SONY_PP_GAMMA to initialParams.gamma.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_BLACK_GAMMA_RANGE to initialParams.blackGammaRange.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_BLACK_GAMMA_LEVEL to initialParams.blackGammaLevel.toLong(),
            PtpConstants.DPC_SONY_PP_KNEE_MODE to initialParams.kneeMode.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_KNEE_AUTO_MAX_POINT to initialParams.kneeAutoMaxPoint.toLong(),
            PtpConstants.DPC_SONY_PP_KNEE_AUTO_SENSITIVITY to initialParams.kneeAutoSensitivity.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_KNEE_MANUAL_POINT to initialParams.kneeManualPoint.toLong(),
            PtpConstants.DPC_SONY_PP_KNEE_MANUAL_SLOPE to initialParams.kneeManualSlope.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_MODE to initialParams.colorMode.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_SATURATION to initialParams.saturation.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_PHASE to initialParams.colorPhase.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_DEPTH_RED to initialParams.colorDepthRed.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_DEPTH_GREEN to initialParams.colorDepthGreen.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_DEPTH_BLUE to initialParams.colorDepthBlue.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_DEPTH_CYAN to initialParams.colorDepthCyan.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_DEPTH_MAGENTA to initialParams.colorDepthMagenta.toLong(),
            PtpConstants.DPC_SONY_PP_COLOR_DEPTH_YELLOW to initialParams.colorDepthYellow.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_LEVEL to initialParams.detailLevel.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_ADJUST_MODE to initialParams.detailAdjustMode.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_VH_BALANCE to initialParams.detailVhBalance.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_BW_BALANCE to initialParams.detailBwBalance.sdkCode.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_LIMIT to initialParams.detailLimit.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_CRISPENING to initialParams.detailCrispening.toLong(),
            PtpConstants.DPC_SONY_PP_DETAIL_HI_LIGHT to initialParams.detailHiLight.toLong(),
        )

        private val isStandardPpActive: Boolean get() = ppCurrent in 1L..11L
        private val isLutActive: Boolean get() = ppCurrent in 0x41L..0x44L
        private val isHlgGamma: Boolean
            get() = PictureProfileGamma.fromCode(ppValues[PtpConstants.DPC_SONY_PP_GAMMA])?.isHlg == true

        override fun openSdioSession() = Unit

        override fun fetchAllExtProps(): List<SonyExtPropDesc> = buildList {
            if (includePpProp) {
                val effectivePpEn = if (hlgStillValue == PtpConstants.HLG_STILL_ON || logShootingActive) {
                    PtpConstants.PROP_ENABLE_FALSE
                } else {
                    ppEnabled
                }
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_PICTURE_PROFILE,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = ppGetSet,
                        isEnabled = effectivePpEn,
                        currentValue = ppCurrent,
                        enumCount = ppEnumValues.size,
                        enumValues = ppEnumValues,
                    ),
                )
            }
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_HLG_STILL_IMAGE,
                    dataType = SonyExtPropParser.DTC_UINT8,
                    getSet = 1,
                    isEnabled = hlgStillEnabled,
                    currentValue = hlgStillValue,
                    enumCount = 2,
                    enumValues = listOf(2L, 1L),
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_LOG_SELECT_LUT,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = if (logShootingActive) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                    currentValue = 2L,
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_LOG_SHOOTING_SUB,
                    dataType = SonyExtPropParser.DTC_UINT8,
                    getSet = 1,
                    isEnabled = if (logShootingActive) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                    currentValue = if (logShootingActive) 2L else 0L,
                ),
            )
            exposureMode?.let { mode ->
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_EXPOSURE_MODE,
                        dataType = SonyExtPropParser.DTC_UINT16,
                        getSet = 1,
                        isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                        currentValue = mode,
                    ),
                )
            }
            exposureProgram?.let { prog ->
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_EXPOSURE_PROGRAM,
                        dataType = SonyExtPropParser.DTC_UINT32,
                        getSet = 1,
                        isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
                        currentValue = prog,
                    ),
                )
            }
            recordingState?.let { rec ->
                add(
                    SonyExtPropDesc(
                        propCode = PtpConstants.DPC_SONY_RECORDING_STATE,
                        dataType = SonyExtPropParser.DTC_UINT8,
                        getSet = 0,
                        isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
                        currentValue = rec,
                        enumCount = recordingEnumValues.size,
                        enumValues = recordingEnumValues,
                    ),
                )
            }
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_PP_USER_LUT,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = if (isLutActive) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                    currentValue = userLutIndex,
                    enumCount = 16,
                    enumValues = (1L..16L).toList(),
                ),
            )
            addPpSubProps()
            addWbProps()
            if (includeExtraArrayProp) {
                add(
                    SonyExtPropDesc(
                        propCode = 0xD1AA,
                        dataType = 0x4002,
                        getSet = 0,
                        isEnabled = PtpConstants.PROP_ENABLE_DISPLAY_ONLY,
                        currentValue = 1L,
                        arrayValues = listOf(1L, 2L, 3L),
                    ),
                )
            }
        }

        private fun MutableList<SonyExtPropDesc>.addPpSubProps() {
            val baseEn = if (isStandardPpActive) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE
            val colorModeEnums = if (isHlgGamma) listOf(0x0AL, 0x0BL) else (1L..9L).toList()
            val gammaEnums = listOf(
                0x0001L, 0x0002L, 0x0003L, 0x0101L, 0x0102L, 0x0103L, 0x0104L,
                0x0201L, 0x0303L, 0x0401L, 0x0402L, 0x0403L, 0x0404L,
            )
            fun addEnum(code: Int, dataType: Int, enums: List<Long>) {
                add(
                    SonyExtPropDesc(
                        propCode = code,
                        dataType = dataType,
                        getSet = 1,
                        isEnabled = baseEn,
                        currentValue = ppValues[code] ?: 0L,
                        enumCount = if (isStandardPpActive) enums.size else 0,
                        enumValues = if (isStandardPpActive) enums else emptyList(),
                    ),
                )
            }
            fun addRange(code: Int, min: Long, max: Long, en: Int = baseEn) {
                add(
                    SonyExtPropDesc(
                        propCode = code,
                        dataType = SonyExtPropParser.DTC_INT8,
                        getSet = 1,
                        isEnabled = en,
                        currentValue = ppValues[code] ?: 0L,
                        minValue = min,
                        maxValue = max,
                        stepValue = 1L,
                    ),
                )
            }
            addRange(PtpConstants.DPC_SONY_PP_BLACK_LEVEL, -15L, 15L)
            addEnum(PtpConstants.DPC_SONY_PP_GAMMA, SonyExtPropParser.DTC_UINT16, gammaEnums)
            addEnum(PtpConstants.DPC_SONY_PP_BLACK_GAMMA_RANGE, SonyExtPropParser.DTC_UINT8, listOf(1L, 2L, 3L))
            val bgLevelEn = if (isStandardPpActive && isHlgGamma) PtpConstants.PROP_ENABLE_DISPLAY_ONLY else baseEn
            addRange(PtpConstants.DPC_SONY_PP_BLACK_GAMMA_LEVEL, -7L, 7L, en = bgLevelEn)
            addEnum(PtpConstants.DPC_SONY_PP_KNEE_MODE, SonyExtPropParser.DTC_UINT8, listOf(1L, 2L))
            addEnum(
                PtpConstants.DPC_SONY_PP_KNEE_AUTO_MAX_POINT,
                SonyExtPropParser.DTC_UINT16,
                listOf(9000L, 9250L, 9500L, 9750L, 10000L),
            )
            addEnum(PtpConstants.DPC_SONY_PP_KNEE_AUTO_SENSITIVITY, SonyExtPropParser.DTC_UINT8, listOf(3L, 2L, 1L))
            addEnum(
                PtpConstants.DPC_SONY_PP_KNEE_MANUAL_POINT,
                SonyExtPropParser.DTC_UINT16,
                (7500L..10500L step 250L).toList(),
            )
            addRange(PtpConstants.DPC_SONY_PP_KNEE_MANUAL_SLOPE, -5L, 5L)
            addEnum(PtpConstants.DPC_SONY_PP_COLOR_MODE, SonyExtPropParser.DTC_UINT16, colorModeEnums)
            addRange(PtpConstants.DPC_SONY_PP_SATURATION, -32L, 32L)
            addRange(PtpConstants.DPC_SONY_PP_COLOR_PHASE, -7L, 7L)
            (PtpConstants.DPC_SONY_PP_COLOR_DEPTH_RED..PtpConstants.DPC_SONY_PP_COLOR_DEPTH_YELLOW).forEach {
                addRange(it, -7L, 7L)
            }
            addRange(PtpConstants.DPC_SONY_PP_DETAIL_LEVEL, -7L, 7L)
            addEnum(PtpConstants.DPC_SONY_PP_DETAIL_ADJUST_MODE, SonyExtPropParser.DTC_UINT8, listOf(1L, 2L))
            addRange(PtpConstants.DPC_SONY_PP_DETAIL_VH_BALANCE, -2L, 2L)
            addEnum(PtpConstants.DPC_SONY_PP_DETAIL_BW_BALANCE, SonyExtPropParser.DTC_UINT8, (1L..5L).toList())
            addRange(PtpConstants.DPC_SONY_PP_DETAIL_LIMIT, 0L, 7L)
            addRange(PtpConstants.DPC_SONY_PP_DETAIL_CRISPENING, 0L, 7L)
            addRange(PtpConstants.DPC_SONY_PP_DETAIL_HI_LIGHT, 0L, 4L)
        }

        private fun MutableList<SonyExtPropDesc>.addWbProps() {
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_WHITE_BALANCE,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                    currentValue = wbCode,
                    enumCount = 3,
                    enumValues = listOf(0x0002L, 0x0004L, 0x8012L),
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_COLOR_TEMP,
                    dataType = SonyExtPropParser.DTC_UINT16,
                    getSet = 1,
                    isEnabled = if (wbCode == 0x8012L) PtpConstants.PROP_ENABLE_TRUE else PtpConstants.PROP_ENABLE_FALSE,
                    currentValue = colorTemp,
                    minValue = 2500L,
                    maxValue = 9900L,
                    stepValue = 100L,
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_WB_AB,
                    dataType = SonyExtPropParser.DTC_INT8,
                    getSet = 1,
                    isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                    currentValue = abValue,
                    minValue = -14L,
                    maxValue = 14L,
                    stepValue = 1L,
                ),
            )
            add(
                SonyExtPropDesc(
                    propCode = PtpConstants.DPC_SONY_WB_GM,
                    dataType = SonyExtPropParser.DTC_INT8,
                    getSet = 1,
                    isEnabled = PtpConstants.PROP_ENABLE_TRUE,
                    currentValue = gmValue,
                    minValue = -28L,
                    maxValue = 28L,
                    stepValue = 1L,
                ),
            )
        }

        override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int {
            writes.add(propCode to value)
            return when (propCode) {
                PtpConstants.DPC_SONY_PICTURE_PROFILE -> {
                    if (ppWriteResponse != PtpConstants.RESP_OK) return ppWriteResponse
                    if (!silentlyIgnorePpWrite) ppCurrent = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_HLG_STILL_IMAGE -> {
                    hlgStillValue = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_PP_USER_LUT -> {
                    if (!isLutActive) return PtpConstants.RESP_ACCESS_DENIED
                    userLutIndex = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_PP_COLOR_MODE -> {
                    val allowed = if (isHlgGamma) listOf(0x0AL, 0x0BL) else (1L..9L).toList()
                    if (value !in allowed) return PtpConstants.RESP_INVALID_DEVICE_PROP_VALUE
                    ppValues[propCode] = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_PP_BLACK_GAMMA_LEVEL -> {
                    if (isHlgGamma) return PtpConstants.RESP_ACCESS_DENIED
                    ppValues[propCode] = value
                    PtpConstants.RESP_OK
                }
                in PtpConstants.DPC_SONY_PP_BLACK_LEVEL..PtpConstants.DPC_SONY_PP_DETAIL_HI_LIGHT -> {
                    if (!isStandardPpActive) return PtpConstants.RESP_ACCESS_DENIED
                    ppValues[propCode] = value
                    if (propCode == PtpConstants.DPC_SONY_PP_GAMMA && isHlgGamma) {
                        ppValues[PtpConstants.DPC_SONY_PP_COLOR_MODE] = 0x0AL
                        ppValues[PtpConstants.DPC_SONY_PP_BLACK_GAMMA_LEVEL] = 0L
                    }
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_WHITE_BALANCE -> {
                    wbCode = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_COLOR_TEMP -> {
                    if (wbCode != 0x8012L) return PtpConstants.RESP_INVALID_DEVICE_PROP_VALUE
                    colorTemp = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_WB_AB -> {
                    abValue = value
                    PtpConstants.RESP_OK
                }
                PtpConstants.DPC_SONY_WB_GM -> {
                    gmValue = value
                    PtpConstants.RESP_OK
                }
                else -> PtpConstants.RESP_OK
            }
        }
    }

    @Test
    fun `applyPreset blocks when recording is active on legacy 0-1 and newer 1-2 cameras`() {
        val legacyRecording = FakePpTransport(recordingState = 1L, recordingEnumValues = listOf(0L, 1L))
        assertEquals(
            PictureProfileBlockerCode.RECORDING_ACTIVE,
            SonyPictureProfileApplier.applyPreset(
                legacyRecording,
                PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
            ).blocker?.code,
        )
        assertTrue(legacyRecording.writes.isEmpty())

        val a6700Recording = FakePpTransport(recordingState = 2L, recordingEnumValues = listOf(1L, 2L))
        assertEquals(
            PictureProfileBlockerCode.RECORDING_ACTIVE,
            SonyPictureProfileApplier.applyPreset(
                a6700Recording,
                PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
            ).blocker?.code,
        )
        assertTrue(a6700Recording.writes.isEmpty())
    }

    @Test
    fun `applyPreset allows idle recording state 1 on newer 1-2 cameras and empty-enum 1`() {
        val a6700Idle = FakePpTransport(
            exposureMode = 0x0003L, // Aperture Priority
            recordingState = 1L,
            recordingEnumValues = listOf(1L, 2L),
        )
        val res = SonyPictureProfileApplier.applyPreset(
            a6700Idle,
            PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
            settleDelay = {},
        )
        assertNull(res.blocker)
        assertEquals(0x0BL, a6700Idle.ppCurrent)

        val emptyEnumIdle = FakePpTransport(
            exposureMode = 0x0003L,
            recordingState = 1L,
            recordingEnumValues = emptyList(),
        )
        val res2 = SonyPictureProfileApplier.applyPreset(
            emptyEnumIdle,
            PictureProfilePreset(name = "S-Cinetone", slot = PictureProfileSlot.PP11),
            settleDelay = {},
        )
        assertNull(res2.blocker)
        assertEquals(0x0BL, emptyEnumIdle.ppCurrent)
    }

    @Test
    fun `applyPreset blocks Auto, Auto+, Movie Auto, and SnQ Auto modes`() {
        listOf(0x8000L, 0x8001L, 0x8054L, 0x8059L).forEach { autoMode ->
            val transport = FakePpTransport(exposureMode = autoMode)
            val result = SonyPictureProfileApplier.applyPreset(
                transport,
                PictureProfilePreset(name = "PP1", slot = PictureProfileSlot.PP1),
            )
            assertEquals("Expected AUTO block for mode 0x%04X".format(autoMode), PictureProfileBlockerCode.AUTO_SHOOTING_MODE, result.blocker?.code)
            assertTrue(transport.writes.isEmpty())
        }
    }

    @Test
    fun `applyPreset blocks PPLUT in Still mode`() {
        val transport = FakePpTransport(exposureMode = 0x0001L, exposureProgram = 0x00020003L)
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "LUT 1", slot = PictureProfileSlot.PPLUT1),
        )
        assertEquals(PictureProfileBlockerCode.PPLUT_REQUIRES_MOVIE_MODE, result.blocker?.code)
        assertTrue(transport.writes.isEmpty())
    }

    @Test
    fun `applyPreset recognizes a6700 Movie mode via 0x500E and writes PPLUT1 and User LUT`() {
        val transport = FakePpTransport(
            exposureMode = 0x0001L, // alpha6700 keeps 0xD201 = M in Movie mode
            exposureProgram = 0x00078051L, // Movie mode in 0x500E
            ppEnumValues = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L, 0x41L, 0x42L, 0x43L, 0x44L),
        )
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "LUT 1", slot = PictureProfileSlot.PPLUT1, userLutIndex = 5),
            settleDelay = {},
        )
        assertNull(result.blocker)
        assertTrue(result.failedDetails.isEmpty())
        assertEquals(0x41L, transport.ppCurrent)
        assertEquals(5L, transport.userLutIndex)
        assertTrue(result.infoNotes.any { it.contains("1080p") })

        val imported = SonyPictureProfileApplier.readCurrentProfile(transport)
        assertEquals(PictureProfileSlot.PPLUT1, imported.slot)
        assertEquals(5, imported.userLutIndex)
        assertFalse(imported.customizeParameters)
    }

    @Test
    fun `applyPreset blocks when 0xD23F is missing`() {
        val transport = FakePpTransport(includePpProp = false)
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.PROP_NOT_EXPOSED, result.blocker?.code)
        assertTrue(transport.writes.isEmpty())
    }

    @Test
    fun `applyPreset blocks and explains Log Shooting and HLG Still when 0xD23F is locked`() {
        listOf(
            Triple(0, PtpConstants.PROP_ENABLE_TRUE, "read-only"),
            Triple(1, PtpConstants.PROP_ENABLE_FALSE, "disabled"),
            Triple(1, PtpConstants.PROP_ENABLE_DISPLAY_ONLY, "display-only"),
        ).forEach { (gs, en, _) ->
            val transport = FakePpTransport(ppGetSet = gs, ppEnabled = en)
            val result = SonyPictureProfileApplier.applyPreset(
                transport,
                PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
            )
            assertEquals(PictureProfileBlockerCode.PROP_DISABLED_OR_LOCKED, result.blocker?.code)
            assertTrue(result.blocker!!.fixHint.contains("Log Shooting"))
            assertTrue(result.blocker!!.fixHint.contains("HLG Still Image"))
            assertTrue(transport.writes.isEmpty())
        }
    }

    @Test
    fun `applyPreset blocks omitted PP7-PP9 slots on a6700-like enum list`() {
        val transport = FakePpTransport(
            ppEnumValues = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L),
        )
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "Legacy S-Log3", slot = PictureProfileSlot.PP8),
        )
        assertEquals(PictureProfileBlockerCode.SLOT_NOT_AVAILABLE, result.blocker?.code)
        assertTrue(result.blocker!!.fixHint.contains("ILCE-6700"))
        assertTrue(transport.writes.isEmpty())
    }

    @Test
    fun `applyPreset blocks unadvertised PPLUT slots`() {
        val unadvertised = FakePpTransport(
            exposureMode = 0x8053L,
            ppEnumValues = listOf(0L, 1L, 10L, 11L),
        )
        val blocked = SonyPictureProfileApplier.applyPreset(
            unadvertised,
            PictureProfilePreset(name = "LUT 1", slot = PictureProfileSlot.PPLUT1),
        )
        assertEquals(PictureProfileBlockerCode.SLOT_NOT_AVAILABLE, blocked.blocker?.code)
        assertTrue(unadvertised.writes.isEmpty())
    }

    @Test
    fun `applyPreset reports WRITE_REJECTED with accurate PTP description`() {
        val busy = FakePpTransport(ppWriteResponse = PtpConstants.RESP_DEVICE_BUSY)
        val busyRes = SonyPictureProfileApplier.applyPreset(
            busy,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.WRITE_REJECTED, busyRes.blocker?.code)
        assertTrue(busyRes.blocker!!.title.contains("Device Busy"))

        val denied = FakePpTransport(ppWriteResponse = PtpConstants.RESP_ACCESS_DENIED)
        val deniedRes = SonyPictureProfileApplier.applyPreset(
            denied,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.WRITE_REJECTED, deniedRes.blocker?.code)
        assertTrue(deniedRes.blocker!!.title.contains("Access Denied"))
    }

    @Test
    fun `applyPreset detects silent ignore when camera stays on previous slot`() {
        val transport = FakePpTransport(ppCurrent = 0x00L, silentlyIgnorePpWrite = true)
        val result = SonyPictureProfileApplier.applyPreset(
            transport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.VALUE_DID_NOT_APPLY, result.blocker?.code)
    }

    @Test
    fun `applyPreset without customizeParameters only writes 0xD23F and WB`() {
        val transport = FakePpTransport(ppCurrent = 0x00L, wbCode = 0x0002L, colorTemp = 5500L)
        val profile = PictureProfilePreset(
            name = "Warm S-Cinetone",
            slot = PictureProfileSlot.PP11,
            customizeParameters = false,
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 6200,
            wbShiftAmberBlue = 1.5,
            wbShiftGreenMagenta = -0.5,
        )

        val result = SonyPictureProfileApplier.applyPreset(transport, profile, settleDelay = {})

        assertNull(result.blocker)
        assertTrue(result.failedDetails.isEmpty())
        assertEquals(0x0BL, transport.ppCurrent)
        assertEquals(0x8012L, transport.wbCode)
        assertEquals(6200L, transport.colorTemp)
        assertEquals(3L, transport.abValue)
        assertEquals(2L, transport.gmValue)
        assertNotNull(result.previousCameraProfile)
        assertEquals(PictureProfileSlot.OFF, result.previousCameraProfile?.slot)
        assertTrue(transport.writes.none { it.first in PtpConstants.DPC_SONY_PP_BLACK_LEVEL..PtpConstants.DPC_SONY_PP_DETAIL_HI_LIGHT })
        assertTrue(result.infoNotes.any { it.contains("Creative Look is fixed to [-]") })
    }

    @Test
    fun `applyPreset with customizeParameters writes all 25 sub-parameters in dependency order`() {
        val transport = FakePpTransport(ppCurrent = 0x01L)
        val customParams = PictureProfileParameters(
            blackLevel = -5,
            gamma = PictureProfileGamma.CINE1,
            blackGammaRange = PictureProfileBlackGammaRange.WIDE,
            blackGammaLevel = 4,
            kneeMode = PictureProfileKneeMode.MANUAL,
            kneeAutoMaxPoint = 9500,
            kneeAutoSensitivity = PictureProfileKneeSensitivity.HIGH,
            kneeManualPoint = 8000,
            kneeManualSlope = 3,
            colorMode = PictureProfileColorMode.SGAMUT3,
            saturation = 14,
            colorPhase = -3,
            colorDepthRed = -4,
            colorDepthGreen = 7,
            colorDepthBlue = -3,
            colorDepthCyan = 2,
            colorDepthMagenta = -5,
            colorDepthYellow = 4,
            detailLevel = -2,
            detailAdjustMode = PictureProfileDetailMode.MANUAL,
            detailVhBalance = 2,
            detailBwBalance = PictureProfileDetailBwBalance.TYPE5,
            detailLimit = 5,
            detailCrispening = 6,
            detailHiLight = 4,
        )
        val profile = PictureProfilePreset(
            name = "Full Custom PP2",
            slot = PictureProfileSlot.PP2,
            customizeParameters = true,
            parameters = customParams,
            wbMode = WhiteBalanceMode.KELVIN,
            whiteBalanceKelvin = 5600,
        )

        val result = SonyPictureProfileApplier.applyPreset(transport, profile, settleDelay = {})

        assertNull(result.blocker)
        assertTrue("Unexpected failures: ${result.failedDetails}", result.failedDetails.isEmpty())
        assertEquals(0x02L, transport.ppCurrent)
        val slotIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_PICTURE_PROFILE }
        val gammaIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_PP_GAMMA }
        val colorModeIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_PP_COLOR_MODE }
        val satIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_SONY_PP_SATURATION }
        val wbIdx = transport.writes.indexOfFirst { it.first == PtpConstants.DPC_WHITE_BALANCE }
        assertTrue(slotIdx in 0 until gammaIdx)
        assertTrue(gammaIdx < colorModeIdx)
        assertTrue(colorModeIdx < satIdx)
        assertTrue(satIdx < wbIdx)

        assertNotNull(result.previousCameraProfile)
        assertTrue(result.previousCameraProfile!!.customizeParameters)
        assertEquals(PictureProfileGamma.MOVIE, result.previousCameraProfile?.parameters?.gamma)

        val imported = SonyPictureProfileApplier.readCurrentProfile(transport)
        assertTrue(imported.customizeParameters)
        assertEquals(PictureProfileSlot.PP2, imported.slot)
        assertEquals(customParams, imported.parameters)
    }

    @Test
    fun `applyPreset HLG writes gamma before BT2020 color mode and skips locked black gamma level`() {
        val transport = FakePpTransport(ppCurrent = 0x01L)
        val hlgParams = PictureProfileParameters(
            gamma = PictureProfileGamma.HLG2,
            colorMode = PictureProfileColorMode.REC709,
            blackGammaLevel = 5, // Camera locks 0xD0E3 to en=2 in HLG
            kneeMode = PictureProfileKneeMode.MANUAL,
            kneeManualPoint = 10000,
            kneeManualSlope = 5,
        )
        val profile = PictureProfilePreset(
            name = "HLG2 709",
            slot = PictureProfileSlot.PP10,
            customizeParameters = true,
            parameters = hlgParams,
        )

        val result = SonyPictureProfileApplier.applyPreset(transport, profile, settleDelay = {})

        assertNull(result.blocker)
        assertTrue("Unexpected failures: ${result.failedDetails}", result.failedDetails.isEmpty())
        assertEquals(0x0AL, transport.ppCurrent)
        assertEquals(PictureProfileGamma.HLG2.sdkCode.toLong(), transport.ppValues[PtpConstants.DPC_SONY_PP_GAMMA])
        assertEquals(PictureProfileColorMode.REC709.sdkCode.toLong(), transport.ppValues[PtpConstants.DPC_SONY_PP_COLOR_MODE])
        assertTrue(result.infoNotes.any { it.contains("Black Gamma Level locked") })
    }

    @Test
    fun `readCurrentProfile and resetToOff round-trip cleanly`() {
        val transport = FakePpTransport(ppCurrent = 0x0AL, wbCode = 0x0004L, abValue = 2L, gmValue = -1L)
        val imported = SonyPictureProfileApplier.readCurrentProfile(transport)
        assertEquals(PictureProfileSlot.PP10, imported.slot)
        assertTrue(imported.customizeParameters)
        assertEquals(WhiteBalanceMode.DAYLIGHT, imported.wbMode)
        assertEquals(1.0, imported.wbShiftAmberBlue, 1e-6)
        assertEquals(0.25, imported.wbShiftGreenMagenta, 1e-6)

        val reset = SonyPictureProfileApplier.resetToOff(transport, settleDelay = {})
        assertNull(reset.blocker)
        assertEquals(0x00L, transport.ppCurrent)
        assertEquals(0x0002L, transport.wbCode)
        assertEquals(0L, transport.abValue)
        assertEquals(0L, transport.gmValue)
    }

    @Test
    fun `applyPreset detects Scene Selection, HLG Still, and Log Shooting exactly`() {
        val sceneTransport = FakePpTransport(exposureProgram = 0x00058011L, exposureMode = 0x0001L)
        assertEquals(
            PictureProfileBlockerCode.SCENE_SELECTION_MODE,
            SonyPictureProfileApplier.applyPreset(
                sceneTransport,
                PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
            ).blocker?.code,
        )

        val hlgTransport = FakePpTransport(
            exposureProgram = 0x00020003L,
            exposureMode = 0x0001L,
            hlgStillValue = PtpConstants.HLG_STILL_ON,
            hlgStillEnabled = PtpConstants.PROP_ENABLE_TRUE,
        )
        val hlgBlocked = SonyPictureProfileApplier.applyPreset(
            hlgTransport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.HLG_STILL_ACTIVE, hlgBlocked.blocker?.code)
        assertTrue(hlgBlocked.blocker!!.canDisableHlgStill)

        val hlgFixed = SonyPictureProfileApplier.disableHlgStillAndApply(
            hlgTransport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
            settleDelay = {},
        )
        assertNull(hlgFixed.blocker)
        assertEquals(PtpConstants.HLG_STILL_OFF, hlgTransport.hlgStillValue)
        assertEquals(0x0BL, hlgTransport.ppCurrent)

        val logTransport = FakePpTransport(
            exposureProgram = 0x00078051L,
            exposureMode = 0x0001L,
            logShootingActive = true,
        )
        val logBlocked = SonyPictureProfileApplier.applyPreset(
            logTransport,
            PictureProfilePreset(name = "PP11", slot = PictureProfileSlot.PP11),
        )
        assertEquals(PictureProfileBlockerCode.LOG_SHOOTING_ACTIVE, logBlocked.blocker?.code)
        assertTrue(logBlocked.blocker!!.fixHint.contains("Log Shooting Setting"))
    }

    @Test
    fun `inspectReadiness prefers 0x500E over 0xD201 and flags unsupported slots`() {
        val transport = FakePpTransport(
            exposureProgram = 0x00020003L, // Still A
            exposureMode = 0x0001L, // DRO value on a6700
            ppEnumValues = listOf(0L, 1L, 2L, 3L, 4L, 5L, 6L, 10L, 11L),
        )
        val readiness = SonyPictureProfileApplier.inspectReadiness(transport)
        assertEquals("A", readiness.modeLabel)
        assertFalse(readiness.isMovieOrSnq)
        assertNull(readiness.globalBlocker)
        assertTrue(PictureProfileSlot.PP11 in readiness.supportedSlots)
        assertFalse(PictureProfileSlot.PP9 in readiness.supportedSlots)

        val pp9Blocker = readiness.blockerFor(PictureProfileSlot.PP9)
        assertNotNull(pp9Blocker)
        assertEquals(PictureProfileBlockerCode.SLOT_NOT_AVAILABLE, pp9Blocker?.code)
        assertTrue(PictureProfileSlot.PP1 in pp9Blocker!!.supportedSlots)
    }

    @Test
    fun `applyPreset waits across settle polls when camera reports stale PP slot briefly`() {
        val baseTransport = FakePpTransport(ppCurrent = 0x00L)
        var pollsAfterWrite = 0
        val delayedTransport = object : SonyRemoteTransport {
            override fun openSdioSession() = baseTransport.openSdioSession()
            override fun fetchAllExtProps(): List<SonyExtPropDesc> {
                val props = baseTransport.fetchAllExtProps()
                if (baseTransport.writes.any { it.first == PtpConstants.DPC_SONY_PICTURE_PROFILE }) {
                    pollsAfterWrite++
                    if (pollsAfterWrite < 2) {
                        // Simulate ILCE-6700 returning stale Off on the first poll after 0x2001.
                        return props.map { d ->
                            when (d.propCode) {
                                PtpConstants.DPC_SONY_PICTURE_PROFILE -> d.copy(currentValue = 0x00L)
                                PtpConstants.DPC_SONY_PP_GAMMA -> d.copy(isEnabled = PtpConstants.PROP_ENABLE_FALSE)
                                else -> d
                            }
                        }
                    }
                }
                return props
            }
            override fun setExtPropValue(propCode: Int, dataType: Int, value: Long): Int =
                baseTransport.setExtPropValue(propCode, dataType, value)
        }
        val preset = PictureProfilePreset(
            id = "pp4-delayed",
            name = "PP4 Custom",
            slot = PictureProfileSlot.PP4,
            customizeParameters = true,
            parameters = PictureProfileParameters(blackLevel = -9),
        )
        val result = SonyPictureProfileApplier.applyPreset(delayedTransport, preset, settleDelay = {})
        assertNull(result.blocker)
        assertTrue(pollsAfterWrite >= 2)
        assertTrue(baseTransport.writes.any { it.first == PtpConstants.DPC_SONY_PP_BLACK_LEVEL && it.second == -9L })
    }

    @Test
    fun `formatFullPropDump includes 0xD23F readiness, 0x500E program, and array elements`() {
        val transport = FakePpTransport(exposureProgram = 0x00078051L, includeExtraArrayProp = true)
        val dump = SonyPictureProfileApplier.probe(transport)
        assertTrue(dump.contains("0xD23F"))
        assertTrue(dump.contains("Program (0x500E)"))
        assertTrue(dump.contains("PP11 Ready: YES"))
        assertTrue(dump.contains("arr=[1,2,3]"))
    }
}
