package com.sonycompanion.app

import android.Manifest
import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.looks.PictureProfileBlockerModal
import com.sonycompanion.app.looks.PictureProfileEditorDialog
import com.sonycompanion.app.settings.AdvancedDiagnosticsView
import com.sonycompanion.app.settings.DiagnosticsActions
import com.sonycompanion.app.ui.rememberPermissionFlow
import com.sonycompanion.core.ble.BleConnectionState
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.DiagChannel
import com.sonycompanion.core.model.DiagEntry
import com.sonycompanion.core.model.DiagSeverity
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileBlockerCode
import com.sonycompanion.core.ptp.PictureProfileCameraReadiness
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ComposeUiSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `CreativeLooksScreen toggles between Creative Looks and Picture Profiles sections`() {
        var sectionState by mutableStateOf(LooksSection.CREATIVE_LOOKS)
        val lookPreset = CreativeLookPreset(id = "look-1", name = "Daily FL")
        val profilePreset = PictureProfilePreset(
            id = "pp-1",
            name = "Interview Cinetone",
            slot = PictureProfileSlot.PP11,
        )

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    CreativeLooksScreen(
                        presets = persistentListOf(lookPreset),
                        pictureProfiles = persistentListOf(profilePreset),
                        looksState = CreativeLooksUiState(activeSection = sectionState),
                        connection = ConnectionUiState(),
                        onSelectSection = { sectionState = it },
                        onSelectApplyTarget = {},
                        onNavigateToCamera = {},
                        onRefreshUsb = {},
                        onImportFromCamera = {},
                        onApplyLook = {},
                        onRevertLook = {},
                        onResetLookDefaults = {},
                        onEditLook = {},
                        onDuplicateLook = {},
                        onToggleFavoriteLook = {},
                        onDeleteLook = {},
                        onApplyProfile = {},
                        onRevertProfile = {},
                        onResetProfileOff = {},
                        onEditProfile = {},
                        onDuplicateProfile = {},
                        onToggleFavoriteProfile = {},
                        onDeleteProfile = {},
                        onDismissStatus = {},
                        onDismissBlocker = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Daily FL").assertIsDisplayed()
        composeRule.onNodeWithText("LOOKS").assertIsDisplayed()
        composeRule.onNodeWithText("PROFILES").performClick()

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Interview Cinetone").assertIsDisplayed()
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Wi-Fi Not Connected", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithText("Go to Connect").assertIsDisplayed()
    }

    @Test
    fun `CreativeLooksScreen shows inline Turn Off PP strip and hides technical details by default`() {
        val blocker = PictureProfileBlocker(
            code = PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE,
            title = "Picture Profile (PP4) Is On",
            message = "Creative Looks are turned off while a Picture Profile is active.",
            fixHint = "Tap 'Turn Off PP & Apply' below to switch back to Creative Looks.",
            rawDetail = "0xD23F(gs=1,en=1,cur=0x04)",
            canDisablePictureProfile = true,
            activeSlotCode = "PP4",
        )
        val readiness = PictureProfileCameraReadiness(
            modeLabel = "Movie A",
            isMovieOrSnq = true,
            activeSlot = PictureProfileSlot.PP4,
            supportedSlots = listOf(PictureProfileSlot.OFF, PictureProfileSlot.PP4),
            ppWritable = true,
            globalBlocker = null,
            lookWritable = false,
            lookBlocker = blocker,
        )
        val lookPreset = CreativeLookPreset(id = "look-1", name = "Daily FL")

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    CreativeLooksScreen(
                        presets = persistentListOf(lookPreset),
                        pictureProfiles = persistentListOf(),
                        looksState = CreativeLooksUiState(
                            activeSection = LooksSection.CREATIVE_LOOKS,
                            cameraReadiness = readiness,
                            activeBlocker = blocker,
                            pendingBlockedLook = lookPreset,
                        ),
                        connection = ConnectionUiState(isUsbCameraConnected = true),
                        onSelectSection = {},
                        onSelectApplyTarget = {},
                        onNavigateToCamera = {},
                        onRefreshUsb = {},
                        onImportFromCamera = {},
                        onApplyLook = {},
                        onRevertLook = {},
                        onResetLookDefaults = {},
                        onEditLook = {},
                        onDuplicateLook = {},
                        onToggleFavoriteLook = {},
                        onDeleteLook = {},
                        onApplyProfile = {},
                        onRevertProfile = {},
                        onResetProfileOff = {},
                        onEditProfile = {},
                        onDuplicateProfile = {},
                        onToggleFavoriteProfile = {},
                        onDeleteProfile = {},
                        onDismissStatus = {},
                        onDismissBlocker = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Turn Off PP").assertIsDisplayed()
        composeRule.onNodeWithText("Turn Off PP & Apply").assertIsDisplayed()
        composeRule.onNodeWithText("Technical details").assertIsDisplayed()
    }

    @Test
    fun `rememberPermissionFlow invokes onGranted immediately when permission is already granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        var granted = false

        composeRule.setContent {
            SonyCompanionTheme {
                val flow = rememberPermissionFlow(
                    permissions = listOf(Manifest.permission.CAMERA),
                    title = "Camera Permission",
                    rationaleMessage = "Camera access is needed to scan QR codes.",
                    onGranted = { granted = true },
                )
                AlphaButton(text = "Scan QR", onClick = { flow.launch() })
            }
        }

        composeRule.onNodeWithText("Scan QR").performClick()
        assertTrue(granted)
    }

    @Test
    fun `PictureProfileEditorDialog switching to HLG2 reconciles BT2020 and locks Black Gamma`() {
        var saved: PictureProfilePreset? = null
        val initial = PictureProfilePreset(
            id = "pp-hlg-test",
            name = "Custom PP2",
            slot = PictureProfileSlot.PP2,
            customizeParameters = true,
            parameters = PictureProfileParameters(
                gamma = PictureProfileGamma.STILL,
                colorMode = PictureProfileColorMode.STILL,
            ),
        )

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    PictureProfileEditorDialog(
                        initial = initial,
                        onDismiss = {},
                        onSave = { saved = it },
                        onSaveAndApply = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("HLG2").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("BT.2020").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText("BLACK GAMMA").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Black Gamma Level is locked to 0 by the camera while using HLG gamma.")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithText("Save").performClick()
        assertEquals(PictureProfileGamma.HLG2, saved?.parameters?.gamma)
        assertEquals(PictureProfileColorMode.BT2020, saved?.parameters?.colorMode)
    }

    @Test
    fun `PictureProfileBlockerModal triggers PP off, HLG off, and fallback slot callbacks`() {
        var ppDisabled = false
        var hlgDisabled = false
        var pickedSlot: PictureProfileSlot? = null
        var activeBlocker by mutableStateOf(
            PictureProfileBlocker(
                code = PictureProfileBlockerCode.PICTURE_PROFILE_ACTIVE,
                title = "PP4 Active",
                message = "PP4 blocks Creative Look.",
                fixHint = "Turn PP off.",
                canDisablePictureProfile = true,
            ),
        )

        composeRule.setContent {
            SonyCompanionTheme {
                PictureProfileBlockerModal(
                    blocker = activeBlocker,
                    onDismiss = {},
                    onDisablePpAndRetry = { ppDisabled = true },
                    onDisableHlgAndRetry = { hlgDisabled = true },
                    onPickFallbackSlot = { pickedSlot = it },
                )
            }
        }

        composeRule.onNodeWithText("Turn Off PP & Apply").performClick()
        assertTrue(ppDisabled)

        activeBlocker = PictureProfileBlocker(
            code = PictureProfileBlockerCode.HLG_STILL_ACTIVE,
            title = "HLG Still On",
            message = "HLG blocks PP.",
            fixHint = "Turn HLG off.",
            canDisableHlgStill = true,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Turn Off HLG & Apply").performClick()
        assertTrue(hlgDisabled)

        activeBlocker = PictureProfileBlocker(
            code = PictureProfileBlockerCode.SLOT_NOT_AVAILABLE,
            title = "PP8 Isn't Available",
            message = "Omitted on body.",
            fixHint = "Pick another slot.",
            supportedSlots = listOf(PictureProfileSlot.OFF, PictureProfileSlot.PP11),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("PP11").performClick()
        assertEquals(PictureProfileSlot.PP11, pickedSlot)
    }

    @Test
    fun `CreativeLooksScreen filter dropdown filters by base look and clears back to All`() {
        val flPreset = CreativeLookPreset(id = "look-fl", name = "Daily FL", baseLook = CreativeLookBase.FL)
        val inPreset = CreativeLookPreset(id = "look-in", name = "Soft IN", baseLook = CreativeLookBase.IN)

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    CreativeLooksScreen(
                        presets = persistentListOf(flPreset, inPreset),
                        pictureProfiles = persistentListOf(),
                        looksState = CreativeLooksUiState(activeSection = LooksSection.CREATIVE_LOOKS),
                        connection = ConnectionUiState(),
                        onSelectSection = {},
                        onSelectApplyTarget = {},
                        onNavigateToCamera = {},
                        onRefreshUsb = {},
                        onImportFromCamera = {},
                        onApplyLook = {},
                        onRevertLook = {},
                        onResetLookDefaults = {},
                        onEditLook = {},
                        onDuplicateLook = {},
                        onToggleFavoriteLook = {},
                        onDeleteLook = {},
                        onApplyProfile = {},
                        onRevertProfile = {},
                        onResetProfileOff = {},
                        onEditProfile = {},
                        onDuplicateProfile = {},
                        onToggleFavoriteProfile = {},
                        onDeleteProfile = {},
                        onDismissStatus = {},
                        onDismissBlocker = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Filter: All (2)").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("FL — Film (1)").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("FL (1)").assertIsDisplayed()
        composeRule.onNodeWithText("Daily FL").assertIsDisplayed()
        composeRule.onNodeWithText("Soft IN").assertDoesNotExist()

        composeRule.onNodeWithText("FL (1)").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("All (2)").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Filter: All (2)").assertIsDisplayed()
        composeRule.onNodeWithText("Soft IN").assertIsDisplayed()
    }

    @Test
    fun `AdvancedDiagnosticsView shows build telemetry, filters by severity, and lists Wi-Fi probes`() {
        val sampleEntries = persistentListOf(
            DiagEntry(1_000L, DiagChannel.PTP_IP, DiagSeverity.INFO, "WiFi", "Host connected"),
            DiagEntry(2_000L, DiagChannel.MEDIA, DiagSeverity.ERROR, "Media", "Thumb read failed"),
        )

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    AdvancedDiagnosticsView(
                        bleConnection = BleConnectionState(),
                        connection = ConnectionUiState(),
                        diagnostics = DiagnosticsUiState(
                            sshKnownHosts = persistentListOf("192.168.122.1 (ssh-ed25519)"),
                        ),
                        entries = sampleEntries,
                        actions = DiagnosticsActions(),
                        onBack = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Build, Device & Runtime", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithText("1 pinned").assertIsDisplayed()
        composeRule.onNodeWithText("Errors").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Unified Event Stream (1/2 · buf 2/500)").assertIsDisplayed()

        composeRule.onNodeWithText("Wi-Fi / PTP").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Test Wi-Fi Host").assertIsDisplayed()
        composeRule.onNodeWithText("Wi-Fi Readiness").assertIsDisplayed()
        composeRule.onNodeWithText("Clear SSH Keys").assertIsDisplayed()
        composeRule.onNodeWithText("Reset Sessions").assertIsDisplayed()
    }
}
