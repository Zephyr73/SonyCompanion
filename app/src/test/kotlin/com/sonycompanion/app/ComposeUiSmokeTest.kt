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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.sonycompanion.app.camera.WifiDirectSection
import com.sonycompanion.app.looks.PictureProfileBlockerModal
import com.sonycompanion.app.looks.PictureProfileEditorDialog
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.app.settings.AdvancedDiagnosticsView
import com.sonycompanion.app.settings.DiagnosticsActions
import com.sonycompanion.app.transfer.WifiTransferPromptDialog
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
import com.sonycompanion.core.ptp.CameraMediaItem
import com.sonycompanion.core.ptp.CameraMediaKind
import com.sonycompanion.core.ptp.MediaThumbnailCache
import com.sonycompanion.core.ptp.PictureProfileBlocker
import com.sonycompanion.core.ptp.PictureProfileBlockerCode
import com.sonycompanion.core.ptp.PictureProfileCameraReadiness
import com.sonycompanion.core.ptp.PtpConstants
import com.sonycompanion.core.ptp.SonyRemoteStatus
import com.sonycompanion.core.ptp.SonyPropOption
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

    @Test
    fun `SettingsAndDiagnosticsScreen hides inline raw notes and opens changelog dialog`() {
        val release = ReleaseInfo(
            tagName = "v0.1.58",
            versionName = "0.1.58",
            apkName = "SonyCompanion-v0.1.58.apk",
            apkUrl = "https://github.com/Zephyr73/SonyCompanion/releases/download/v0.1.58/SonyCompanion-v0.1.58.apk",
            releaseUrl = "https://github.com/Zephyr73/SonyCompanion/releases/tag/v0.1.58",
            releaseNotes = """
                ### Added
                - **Picture Profile Color Palette (`SonyColorMath`)**:
                  - Detailed internal math notes that should stay hidden inline.
                - **Real-SQLite Migration & Smoke Tests**: Internal test suite.
                ### Changed
                - **Streamlined Image Viewer (`MediaViewerOverlay`)**: Replaced bulky metadata box.
            """.trimIndent(),
        )

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    SettingsAndDiagnosticsScreen(
                        presetCount = 2,
                        profileCount = 1,
                        connection = ConnectionUiState(),
                        diagnostics = DiagnosticsUiState(),
                        diagnosticsActions = DiagnosticsActions(),
                        bleConnection = BleConnectionState(),
                        updateState = AppUpdateUiState(
                            currentVersion = "0.1.31",
                            availableRelease = release,
                            statusText = "Update available: v0.1.58",
                        ),
                        onCheckForUpdates = {},
                        onDownloadUpdate = {},
                        onRecheckInstallPermission = {},
                        onSaveUpdateToDownloads = {},
                        onToggleAutoConnect = {},
                        onForgetCamera = {},
                        onExportPresetsJson = { "" },
                        onImportPresetsJson = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Support on Ko-fi").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Detailed internal math notes", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Show Changelog").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("What's New in v0.1.58").assertIsDisplayed()
        composeRule.onNodeWithText("Picture Profile Color Palette").assertIsDisplayed()
        composeRule.onNodeWithText("Streamlined Image Viewer").assertIsDisplayed()
        composeRule.onNodeWithText("Real-SQLite Migration & Smoke Tests").assertDoesNotExist()
        composeRule.onNodeWithText("GitHub Release").assertIsDisplayed()
        composeRule.onNodeWithText("Full Changelog").assertIsDisplayed()
    }

    @Test
    fun `LiveViewScreen landscape rail keeps SHUTTER, AF, and mode pills unclipped`() {
        val aperture = RemotePropHudItem(
            propCode = 0x5007,
            label = "F",
            displayValue = "F3.2",
            isEditable = true,
            dataType = 0x0004,
            currentValue = 320L,
            options = persistentListOf(SonyPropOption(280L, "F2.8"), SonyPropOption(320L, "F3.2")),
        )
        val iso = RemotePropHudItem(
            propCode = 0xD21E,
            label = "ISO",
            displayValue = "AUTO",
            isEditable = true,
            dataType = 0x0006,
            currentValue = 0xFFFFFFL,
            options = persistentListOf(SonyPropOption(100L, "100"), SonyPropOption(0xFFFFFFL, "AUTO")),
        )
        val wb = RemotePropHudItem(
            propCode = 0x5005,
            label = "WB",
            displayValue = "Color Temp",
            isEditable = true,
            dataType = 0x0004,
            currentValue = 0x8012L,
            options = persistentListOf(SonyPropOption(0x0002L, "AWB"), SonyPropOption(0x8012L, "Color Temp")),
        )
        val frameFlow = kotlinx.coroutines.flow.MutableStateFlow(LiveViewFrameBitmap())

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 800.dp, height = 380.dp)) {
                    LiveViewScreen(
                        state = LiveViewUiState(
                            status = SonyRemoteStatus.STREAMING,
                            isStreaming = true,
                            cameraModel = "ILCE-6700",
                            canSwitchMode = true,
                            aperture = aperture,
                            iso = iso,
                            whiteBalance = wb,
                        ),
                        frameFlow = frameFlow,
                        isUsbAttached = false,
                        onConnectWifi = {},
                        onConnectUsb = {},
                        onDisconnect = {},
                        onToggleGrid = {},
                        onSelectPropPicker = {},
                        onSetPropValue = { _, _, _ -> },
                        onSetPhotoVideoMode = {},
                        onTriggerShutter = {},
                        onToggleMovieRec = {},
                        onTapToFocus = { _, _ -> },
                        onHalfPressFocus = {},
                    )
                }
            }
        }

        val shutterNode = composeRule.onNodeWithText("SHUTTER").assertIsDisplayed()
        composeRule.onNodeWithText("AF").assertIsDisplayed()
        composeRule.onNodeWithText("PHOTO").assertIsDisplayed()
        composeRule.onNodeWithText("VIDEO").assertIsDisplayed()
        composeRule.onNodeWithText("Color Temp").assertIsDisplayed()

        val bounds = shutterNode.getUnclippedBoundsInRoot()
        assertTrue("Expected SHUTTER button to stay unclipped within landscape rail, got $bounds", bounds.right <= 800.dp)
        assertTrue("Expected SHUTTER text width > 40.dp, got ${bounds.right - bounds.left}", (bounds.right - bounds.left) > 40.dp)
    }

    @Test
    fun `WifiTransferPromptDialog disables Save when SSH Auth is enabled with blank credentials`() {
        composeRule.setContent {
            SonyCompanionTheme {
                com.sonycompanion.app.transfer.WifiTransferPromptDialog(
                    initial = TransferSettings(
                        useAccessAuthenSsh = true,
                        sshUsername = "",
                        sshPassword = "",
                    ),
                    confirmLabel = "Save",
                    onDismiss = {},
                    onConnect = {},
                )
            }
        }

        composeRule.onNodeWithText("Enter both Access Authen. username and password, or turn SSH off.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `CameraHomeScreen shows USB-C Remote card and Cancel while BLE linking`() {
        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    CameraHomeScreen(
                        connection = ConnectionUiState(
                            savedCameraAddress = "AA:BB:CC:DD:EE:FF",
                            savedCameraName = "ILCE-6700",
                            isUsbCameraConnected = true,
                            usbCameraName = "ILCE-6700",
                            activeWifiSsid = "DIRECT-TEST",
                            activeWifiTransportLabel = "Direct PTP/IP (Port 15740)",
                        ),
                        bleConnection = BleConnectionState(
                            connectedAddress = "AA:BB:CC:DD:EE:FF",
                            connectedName = "ILCE-6700",
                            isConnected = false,
                        ),
                        transferSettings = TransferSettings(),
                        isScanningBle = false,
                        discoveredDevices = persistentListOf(),
                        onStartBleScan = {},
                        onStopBleScan = {},
                        onReconnectSaved = {},
                        onPairOrConnectDevice = {},
                        onDisconnectBle = {},
                        onToggleGpsSync = {},
                        onWakeWifiViaBle = {},
                        onConnectConfiguredWifi = {},
                        onDisconnectWifi = {},
                        onConnectWifiQr = {},
                        onOpenWifiSettings = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
        composeRule.onNodeWithText("USB-C REMOTE").assertIsDisplayed()
        composeRule.onNodeWithText("Direct PTP/IP (Port 15740)").assertIsDisplayed()
    }

    @Test
    fun `LiveViewScreen disconnected landscape hides Grid button and shows App Guide`() {
        val frameFlow = kotlinx.coroutines.flow.MutableStateFlow(LiveViewFrameBitmap())
        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 800.dp, height = 380.dp)) {
                    LiveViewScreen(
                        state = LiveViewUiState(
                            status = SonyRemoteStatus.DISCONNECTED,
                            errorText = "Connection timed out.",
                        ),
                        frameFlow = frameFlow,
                        isUsbAttached = false,
                        onConnectWifi = {},
                        onConnectUsb = {},
                        onDisconnect = {},
                        onToggleGrid = {},
                        onSelectPropPicker = {},
                        onSetPropValue = { _, _, _ -> },
                        onSetPhotoVideoMode = {},
                        onTriggerShutter = {},
                        onToggleMovieRec = {},
                        onTapToFocus = { _, _ -> },
                        onHalfPressFocus = {},
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("App Guide").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Toggle Rule of Thirds Grid").assertDoesNotExist()
        composeRule.onNodeWithText("Connection timed out.").assertIsDisplayed()
    }

    @Test
    fun `WifiTransferPromptDialog keeps Shared Wi-Fi mode when entering a manual LAN IP`() {
        composeRule.setContent {
            SonyCompanionTheme {
                WifiTransferPromptDialog(
                    initial = TransferSettings(
                        wifiSsid = "",
                        wifiHostIp = "auto",
                    ),
                    onDismiss = {},
                    onConnect = {},
                )
            }
        }

        composeRule.onNodeWithText("auto").performTextReplacement("192.168.1.50")
        composeRule.waitForIdle()

        composeRule.onNodeWithText(
            "Enable PC Remote and connect camera to your hotspot or router.",
        ).assertIsDisplayed()
    }

    @Test
    fun `WifiDirectSection shows Connect Wi-Fi button when BLE-paired with static LAN IP`() {
        var connectClicked = false
        composeRule.setContent {
            SonyCompanionTheme {
                WifiDirectSection(
                    connection = ConnectionUiState(
                        savedCameraAddress = "AA:BB:CC:DD:EE:FF",
                    ),
                    bleConnection = BleConnectionState(
                        isConnected = true,
                    ),
                    transferSettings = TransferSettings(
                        wifiSsid = "",
                        wifiHostIp = "192.168.1.50",
                    ),
                    qrFeedback = null,
                    onQrFeedbackChange = {},
                    onRunWithBleConnect = {},
                    onWakeWifiViaBle = {},
                    onConnectConfiguredWifi = { connectClicked = true },
                    onDisconnectWifi = {},
                    onConnectWifiQr = {},
                    onOpenWifiSettings = {},
                )
            }
        }

        composeRule.onNodeWithText("Connect Wi-Fi").assertIsDisplayed().performClick()
        assertTrue(connectClicked)
    }

    @Test
    fun `WifiDirectSection hides Connect Wi-Fi button when BLE-paired with default direct IP and no SSID`() {
        composeRule.setContent {
            SonyCompanionTheme {
                WifiDirectSection(
                    connection = ConnectionUiState(
                        savedCameraAddress = "AA:BB:CC:DD:EE:FF",
                    ),
                    bleConnection = BleConnectionState(
                        isConnected = true,
                    ),
                    transferSettings = TransferSettings(
                        wifiSsid = "",
                        wifiHostIp = PtpConstants.DEFAULT_CAMERA_DIRECT_IP,
                    ),
                    qrFeedback = null,
                    onQrFeedbackChange = {},
                    onRunWithBleConnect = {},
                    onWakeWifiViaBle = {},
                    onConnectConfiguredWifi = {},
                    onDisconnectWifi = {},
                    onConnectWifiQr = {},
                    onOpenWifiSettings = {},
                )
            }
        }

        composeRule.onNodeWithText("Connect Wi-Fi").assertDoesNotExist()
        composeRule.onNodeWithText("Shared Wi-Fi").assertDoesNotExist()
    }

    @Test
    fun `MediaThumbTile transitions from loading to non-loading failed state when thumbnail fails`() {
        val store = MediaBitmapStore(MediaThumbnailCache(ApplicationProvider.getApplicationContext()))
        val item = CameraMediaItem(
            objectHandle = 0x0001_0001,
            filename = "DSC00001.JPG",
            objectFormat = PtpConstants.FORMAT_EXIF_JPEG,
            sizeBytes = 1024L,
            width = 1616,
            height = 1080,
            captureDateRaw = "20261220T120000",
            kind = CameraMediaKind.JPEG,
        )
        val uiState = TransferUiState(
            items = listOf(item),
            filteredItems = listOf(item),
            sections = listOf(
                MediaSectionUi(
                    title = "Today",
                    items = listOf(item),
                    handles = listOf(item.objectHandle),
                ),
            ),
            totalGridItems = 2,
        )

        composeRule.setContent {
            SonyCompanionTheme {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    TransferScreen(
                        state = uiState,
                        connection = ConnectionUiState(),
                        bitmapStore = store,
                        onNavigateToCamera = {},
                        onRefreshUsb = {},
                        onScanViaUsb = {},
                        onScanViaWifi = {},
                        onGroupByChange = {},
                        onToggleSortOrder = {},
                        onUpdateSettings = {},
                        onToggleSelect = {},
                        onToggleGroupSelect = {},
                        onClearSelection = {},
                        onDownloadSelected = {},
                        onOpenViewer = {},
                        onCloseViewer = {},
                        onLoadViewerDetails = {},
                        onDownloadSingle = {},
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Loading thumbnail").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Thumbnail unavailable").assertDoesNotExist()

        store.markHandleFailed(item.objectHandle)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithContentDescription("Thumbnail unavailable")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Thumbnail unavailable").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Loading thumbnail").assertDoesNotExist()
    }
}
