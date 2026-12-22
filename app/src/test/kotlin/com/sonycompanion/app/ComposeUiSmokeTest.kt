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
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.ui.rememberPermissionFlow
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.PictureProfileSlot
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileBlockerCode
import com.sonycompanion.core.ptp.PictureProfileCameraReadiness
import kotlinx.collections.immutable.persistentListOf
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
        composeRule.onNodeWithText("WI-FI NOT CONNECTED").assertIsDisplayed()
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
}
