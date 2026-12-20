package com.sonycompanion.app

import android.content.Intent
import android.content.res.Configuration
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import com.sonycompanion.app.settings.CameraSetupGuideDialog
import com.sonycompanion.app.transfer.WifiTransferPromptDialog
import com.sonycompanion.app.ui.SonyIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            vm.refreshUsbDeviceState()
        }
        configureAdaptiveRefreshRate()
        setContent {
            SonyCompanionTheme {
                SonyCompanionRoot(vm)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        configureAdaptiveRefreshRate()
    }

    private fun configureAdaptiveRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Keep Android 15+ Adaptive Refresh Rate (ARR) enabled so LTPO displays
            // dynamically ramp between idle low Hz and peak 120Hz+ during motion.
            window.setFrameRatePowerSavingsBalanced(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && currentDisplay.hasArrSupport()) {
                return
            }
        }

        // Soft window-level hint (never preferredDisplayModeId) so devices without
        // HAL-reported ARR still unlock peak refresh rate at the active resolution
        // without forcing a fixed hardware display mode or breaking LTPO idle scaling.
        val activeMode = currentDisplay.mode
        val peakHz = currentDisplay.supportedModes
            .asSequence()
            .filter {
                it.physicalWidth == activeMode.physicalWidth &&
                    it.physicalHeight == activeMode.physicalHeight
            }
            .maxOfOrNull { it.refreshRate }
            ?: return

        if (peakHz > 60f) {
            val params = window.attributes
            if (params.preferredRefreshRate != peakHz) {
                params.preferredRefreshRate = peakHz
                window.attributes = params
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            vm.refreshUsbDeviceState()
        }
    }
}

private enum class AppTab(val label: String) {
    CAMERA("Connect"),
    LIVE("Live"),
    TRANSFER("Transfer"),
    LOOKS("Looks"),
    SETTINGS("Settings"),
}

private fun tabIcon(tab: AppTab) = when (tab) {
    AppTab.CAMERA -> SonyIcons.CameraLink
    AppTab.LIVE -> SonyIcons.EvfViewfinder
    AppTab.TRANSFER -> SonyIcons.SdTransfer
    AppTab.LOOKS -> SonyIcons.CreativePrism
    AppTab.SETTINGS -> SonyIcons.HardwareDial
}

private enum class EditorApplyWarning {
    WIFI_NOT_CONNECTED,
    USB_NOT_CONNECTED,
}

private val NullablePresetSaver: Saver<CreativeLookPreset?, String> = Saver(
    save = { preset -> preset?.let { Json.encodeToString(it) }.orEmpty() },
    restore = { raw -> raw.takeIf { it.isNotBlank() }?.let { runCatching { Json.decodeFromString<CreativeLookPreset>(it) }.getOrNull() } },
)

@Composable
fun SonyCompanionRoot(vm: MainViewModel = viewModel()) {
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.CAMERA) }
    var editingPreset by rememberSaveable(stateSaver = NullablePresetSaver) { mutableStateOf<CreativeLookPreset?>(null) }
    var editingProfile by remember { mutableStateOf<PictureProfilePreset?>(null) }
    var editorApplyWarning by remember { mutableStateOf<EditorApplyWarning?>(null) }
    var showWifiSettings by rememberSaveable { mutableStateOf(false) }
    var showSetupGuide by rememberSaveable { mutableStateOf(false) }

    val looksSectionFlow = remember(vm) {
        vm.looks.map { it.activeSection }.distinctUntilChanged()
    }
    val activeLooksSection by looksSectionFlow.collectAsStateWithLifecycle(initialValue = LooksSection.CREATIVE_LOOKS)
    val isProfileSection = activeLooksSection == LooksSection.PICTURE_PROFILES

    fun runEditorApply(applyAction: () -> Unit) {
        when (vm.looks.value.applyTarget) {
            LookApplyTarget.WIFI -> {
                if (vm.connection.value.activeWifiSsid == null) {
                    editorApplyWarning = EditorApplyWarning.WIFI_NOT_CONNECTED
                } else {
                    applyAction()
                }
            }
            LookApplyTarget.USB -> {
                vm.refreshUsbDeviceState()
                if (!vm.connection.value.isUsbCameraConnected) {
                    editorApplyWarning = EditorApplyWarning.USB_NOT_CONNECTED
                } else {
                    applyAction()
                }
            }
        }
    }

    val statusBannerFlow = remember(vm) {
        vm.diagnostics.map { it.statusBanner }.distinctUntilChanged()
    }
    val statusBanner by statusBannerFlow.collectAsStateWithLifecycle(initialValue = null)
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    LaunchedEffect(selectedTab) {
        vm.setLiveTabActive(selectedTab == AppTab.LIVE)
    }

    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (activity?.isChangingConfigurations != true) {
                        vm.onAppBackgrounded()
                    }
                }
                Lifecycle.Event.ON_START -> vm.onAppForegrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearBanner()
    }

    val topHeaderBar: @Composable (Boolean) -> Unit = { showEmblem ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(SonyAlphaPalette.ObsidianBg)
                .let { if (showEmblem) it.statusBarsPadding() else it },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = if (showEmblem) 10.dp else 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (showEmblem) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_sony_alpha),
                            contentDescription = "Sony Alpha",
                            modifier = Modifier.size(width = 21.dp, height = 15.dp),
                        )
                    }
                    Text(
                        text = when (selectedTab) {
                            AppTab.CAMERA -> "SONY COMPANION"
                            AppTab.LIVE -> "LIVE VIEW"
                            AppTab.TRANSFER -> "TRANSFER"
                            AppTab.LOOKS -> if (isProfileSection) "PICTURE PROFILES" else "CREATIVE LOOKS"
                            AppTab.SETTINGS -> "SETTINGS"
                        },
                        fontFamily = InterFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.0.sp,
                        color = SonyAlphaPalette.TextPrimary,
                        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    )
                }
                if (selectedTab == AppTab.CAMERA) {
                    AlphaIconButton(
                        icon = Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = "App Guide",
                        onClick = { showSetupGuide = true },
                        tint = SonyAlphaPalette.TextMuted,
                    )
                } else {
                    Spacer(modifier = Modifier.size(38.dp))
                }
            }
            AlphaDivider()
        }
    }

    val mainBody: @Composable (Modifier) -> Unit = { bodyModifier ->
        Box(modifier = bodyModifier) {
            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(160),
                modifier = Modifier.fillMaxSize(),
                label = "tabCrossfade",
            ) { tab ->
                when (tab) {
                    AppTab.CAMERA -> CameraTabRoute(
                        vm = vm,
                        onOpenWifiSettings = { showWifiSettings = true },
                    )

                    AppTab.LIVE -> LiveTabRoute(vm = vm)

                    AppTab.TRANSFER -> TransferTabRoute(
                        vm = vm,
                        onNavigateToCamera = { selectedTab = AppTab.CAMERA },
                    )

                    AppTab.LOOKS -> LooksTabRoute(
                        vm = vm,
                        onNavigateToCamera = { selectedTab = AppTab.CAMERA },
                        onEditPreset = { editingPreset = it },
                        onEditProfile = { editingProfile = it },
                    )

                    AppTab.SETTINGS -> SettingsTabRoute(vm = vm)
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = selectedTab == AppTab.LOOKS,
                enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.85f, animationSpec = tween(140)),
                exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.85f, animationSpec = tween(120)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .background(SonyAlphaPalette.AlphaOrange)
                        .border(1.dp, Color(0xFFFF8659))
                        .clickable {
                            if (isProfileSection) {
                                editingProfile = PictureProfilePreset(name = "New Profile")
                            } else {
                                editingPreset = CreativeLookPreset(name = "New Look")
                            }
                        }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = if (isProfileSection) "New Picture Profile" else "New Creative Look",
                        modifier = Modifier.size(18.dp),
                        tint = Color.White,
                    )
                    Text(
                        text = if (isProfileSection) "New Profile" else "New Look",
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (isLandscape) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg)
                .safeDrawingPadding(),
        ) {
            // Persistent left navigation rail across all landscape tabs
            Column(
                modifier = Modifier
                    .width(68.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.PanelDark),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_sony_alpha),
                        contentDescription = "Sony Alpha",
                        modifier = Modifier.size(width = 21.dp, height = 15.dp),
                    )
                }
                AlphaDivider()
                AppTab.entries.forEach { tab ->
                    val selected = selectedTab == tab
                    val tabBg by animateColorAsState(
                        targetValue = if (selected) SonyAlphaPalette.PanelElevated else SonyAlphaPalette.PanelDark,
                        animationSpec = tween(150),
                        label = "railTabBg",
                    )
                    val indicatorColor by animateColorAsState(
                        targetValue = if (selected) SonyAlphaPalette.AlphaOrange else Color.Transparent,
                        animationSpec = tween(150),
                        label = "railTabIndicator",
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(tabBg)
                            .clickable { selectedTab = tab },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .background(indicatorColor),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = tabIcon(tab),
                                contentDescription = tab.label,
                                modifier = Modifier.size(18.dp),
                                tint = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                            )
                            Text(
                                text = tab.label.uppercase(),
                                fontSize = 9.sp,
                                fontFamily = InterFontFamily,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                letterSpacing = 0.3.sp,
                                color = if (selected) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
                                maxLines = 1,
                                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(SonyAlphaPalette.HairlineBorder),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                if (selectedTab != AppTab.LIVE) {
                    topHeaderBar(false)
                }
                mainBody(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg),
        ) {
            topHeaderBar(true)
            mainBody(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelDark)
                    .navigationBarsPadding(),
            ) {
                AlphaDivider()
                Row(modifier = Modifier.fillMaxWidth()) {
                    AppTab.entries.forEach { tab ->
                        val selected = selectedTab == tab
                        val tabBg by animateColorAsState(
                            targetValue = if (selected) SonyAlphaPalette.PanelElevated else SonyAlphaPalette.PanelDark,
                            animationSpec = tween(150),
                            label = "tabBg",
                        )
                        val indicatorColor by animateColorAsState(
                            targetValue = if (selected) SonyAlphaPalette.AlphaOrange else Color.Transparent,
                            animationSpec = tween(150),
                            label = "tabIndicator",
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedTab = tab }
                                .background(tabBg),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(indicatorColor),
                            )
                            Column(
                                modifier = Modifier.padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = tabIcon(tab),
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(19.dp),
                                    tint = if (selected) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextMuted,
                                )
                                Text(
                                    text = tab.label.uppercase(),
                                    fontSize = 10.sp,
                                    fontFamily = InterFontFamily,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    letterSpacing = 0.4.sp,
                                    color = if (selected) SonyAlphaPalette.TextPrimary else SonyAlphaPalette.TextMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingPreset?.let { preset ->
        CreativeLookEditorDialog(
            initial = preset,
            onDismiss = { editingPreset = null },
            onSave = { updated ->
                vm.savePreset(updated)
                editingPreset = null
            },
            onSaveAndApply = { updated ->
                vm.savePreset(updated)
                editingPreset = null
                runEditorApply { vm.applyCreativeLookPreset(updated) }
            },
        )
    }

    editingProfile?.let { profile ->
        PictureProfileEditorDialog(
            initial = profile,
            onDismiss = { editingProfile = null },
            onSave = { updated ->
                vm.savePictureProfile(updated)
                editingProfile = null
            },
            onSaveAndApply = { updated ->
                vm.savePictureProfile(updated)
                editingProfile = null
                runEditorApply { vm.applyPictureProfilePreset(updated) }
            },
        )
    }

    editorApplyWarning?.let { warning ->
        AlphaModal(
            title = when (warning) {
                EditorApplyWarning.WIFI_NOT_CONNECTED -> "Saved — Wi-Fi Not Connected"
                EditorApplyWarning.USB_NOT_CONNECTED -> "Saved — USB Not Connected"
            },
            onDismiss = { editorApplyWarning = null },
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (warning) {
                        EditorApplyWarning.WIFI_NOT_CONNECTED -> {
                            AlphaTextLink(text = "OK", onClick = { editorApplyWarning = null })
                            Spacer(modifier = Modifier.width(8.dp))
                            AlphaButton(
                                text = "Go to Camera",
                                primary = true,
                                onClick = {
                                    editorApplyWarning = null
                                    selectedTab = AppTab.CAMERA
                                },
                            )
                        }
                        EditorApplyWarning.USB_NOT_CONNECTED -> {
                            AlphaButton(
                                text = "Got It",
                                primary = true,
                                onClick = { editorApplyWarning = null },
                            )
                        }
                    }
                }
            },
        ) {
            Text(
                text = when (warning) {
                    EditorApplyWarning.WIFI_NOT_CONNECTED ->
                        "Your preset was saved. Connect to your camera over Wi-Fi on the Camera tab first before applying it."
                    EditorApplyWarning.USB_NOT_CONNECTED ->
                        "Your preset was saved. Connect your camera via USB-C in PC Remote mode before applying it."
                },
                fontSize = 13.sp,
                color = SonyAlphaPalette.TextPrimary,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    if (showWifiSettings) {
        val transferState by vm.transfer.collectAsStateWithLifecycle()
        WifiTransferPromptDialog(
            initial = transferState.settings,
            confirmLabel = "Save",
            onDismiss = { showWifiSettings = false },
            onConnect = { updated ->
                showWifiSettings = false
                vm.updateTransferSettings(updated)
            },
        )
    }

    if (showSetupGuide) {
        CameraSetupGuideDialog(onDismiss = { showSetupGuide = false })
    }
}

@Composable
private fun CameraTabRoute(
    vm: MainViewModel,
    onOpenWifiSettings: () -> Unit,
) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val bleConnection by vm.bleConnection.collectAsStateWithLifecycle()
    val transferSettingsFlow = remember(vm) {
        vm.transfer.map { it.settings }.distinctUntilChanged()
    }
    val transferSettings by transferSettingsFlow.collectAsStateWithLifecycle(initialValue = TransferSettings())
    val bleScanFlow = remember(vm) {
        vm.diagnostics.map { it.isScanningBle to it.bleDevices }.distinctUntilChanged()
    }
    val bleScanState by bleScanFlow.collectAsStateWithLifecycle(
        initialValue = false to persistentListOf(),
    )
    val (isScanningBle, discoveredDevices) = bleScanState

    CameraHomeScreen(
        modifier = Modifier.fillMaxSize(),
        connection = connection,
        bleConnection = bleConnection,
        transferSettings = transferSettings,
        isScanningBle = isScanningBle,
        discoveredDevices = discoveredDevices,
        onStartBleScan = vm::startBleScan,
        onStopBleScan = vm::stopBleScan,
        onReconnectSaved = vm::reconnectSavedCamera,
        onPairOrConnectDevice = vm::pairDiscoveredDevice,
        onDisconnectBle = vm::disconnectBle,
        onToggleGpsSync = vm::setGpsSyncEnabled,
        onWakeWifiViaBle = vm::wakeAndJoinWifiViaBluetooth,
        onConnectConfiguredWifi = vm::connectConfiguredWifi,
        onDisconnectWifi = vm::disconnectWifiDirect,
        onConnectWifiQr = vm::connectWifiFromQr,
        onOpenWifiSettings = onOpenWifiSettings,
    )
}

@Composable
private fun LiveTabRoute(vm: MainViewModel) {
    val liveView by vm.liveView.collectAsStateWithLifecycle()
    val isUsbAttachedFlow = remember(vm) {
        vm.connection.map { it.isUsbCameraConnected }.distinctUntilChanged()
    }
    val isUsbAttached by isUsbAttachedFlow.collectAsStateWithLifecycle(initialValue = false)

    LiveViewScreen(
        modifier = Modifier.fillMaxSize(),
        state = liveView,
        frameFlow = vm.liveViewFrame,
        isUsbAttached = isUsbAttached,
        onConnectWifi = vm::connectLiveViewOverWifi,
        onConnectUsb = vm::connectLiveViewOverUsb,
        onDisconnect = vm::disconnectLiveView,
        onToggleGrid = vm::toggleLiveViewGrid,
        onSelectPropPicker = vm::selectRemotePropPicker,
        onSetPropValue = vm::setRemotePropValue,
        onSetPhotoVideoMode = vm::setPhotoVideoMode,
        onTriggerShutter = vm::triggerShutter,
        onToggleMovieRec = vm::toggleMovieRecording,
        onTapToFocus = vm::tapToFocus,
        onHalfPressFocus = vm::triggerHalfPressFocus,
    )
}

@Composable
private fun TransferTabRoute(
    vm: MainViewModel,
    onNavigateToCamera: () -> Unit,
) {
    val transfer by vm.transfer.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()

    TransferScreen(
        modifier = Modifier.fillMaxSize(),
        state = transfer,
        connection = connection,
        bitmapStore = vm.bitmapStore,
        onNavigateToCamera = onNavigateToCamera,
        onRefreshUsb = vm::refreshUsbDeviceState,
        onScanViaUsb = vm::scanSdCardViaUsb,
        onScanViaWifi = vm::scanSdCardViaWifi,
        onGroupByChange = vm::setGroupBy,
        onToggleSortOrder = vm::toggleSortOrder,
        onUpdateSettings = vm::updateTransferSettings,
        onToggleSelect = vm::toggleMediaSelection,
        onToggleGroupSelect = vm::toggleGroupSelection,
        onClearSelection = vm::clearSelection,
        onDownloadSelected = vm::downloadSelectedMedia,
        onOpenViewer = vm::openMediaViewer,
        onCloseViewer = vm::closeMediaViewer,
        onLoadViewerDetails = vm::loadViewerDetails,
        onDownloadSingle = vm::downloadSingleItem,
        onVisibleHandlesChanged = vm::onVisibleMediaHandlesChanged,
    )
}

@Composable
private fun LooksTabRoute(
    vm: MainViewModel,
    onNavigateToCamera: () -> Unit,
    onEditPreset: (CreativeLookPreset) -> Unit,
    onEditProfile: (PictureProfilePreset) -> Unit,
) {
    val presets by vm.presets.collectAsStateWithLifecycle()
    val pictureProfiles by vm.pictureProfiles.collectAsStateWithLifecycle()
    val looks by vm.looks.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()

    CreativeLooksScreen(
        modifier = Modifier.fillMaxSize(),
        presets = presets,
        pictureProfiles = pictureProfiles,
        looksState = looks,
        connection = connection,
        onSelectSection = vm::setLooksSection,
        onSelectApplyTarget = vm::setLookApplyTarget,
        onNavigateToCamera = onNavigateToCamera,
        onRefreshUsb = vm::refreshUsbDeviceState,
        onImportFromCamera = {
            if (looks.activeSection == LooksSection.PICTURE_PROFILES) {
                vm.importPictureProfileFromCamera { imported -> onEditProfile(imported) }
            } else {
                vm.importCreativeLookFromCamera { imported -> onEditPreset(imported) }
            }
        },
        onApplyLook = vm::applyCreativeLookPreset,
        onRevertLook = vm::revertCameraLook,
        onResetLookDefaults = vm::resetCreativeLookToDefaults,
        onEditLook = onEditPreset,
        onDuplicateLook = vm::duplicatePreset,
        onToggleFavoriteLook = vm::toggleFavorite,
        onDeleteLook = { vm.deletePreset(it.id) },
        onApplyProfile = vm::applyPictureProfilePreset,
        onRevertProfile = vm::revertCameraProfile,
        onResetProfileOff = vm::resetPictureProfileToOff,
        onEditProfile = onEditProfile,
        onDuplicateProfile = vm::duplicatePictureProfile,
        onToggleFavoriteProfile = vm::togglePictureProfileFavorite,
        onDeleteProfile = { vm.deletePictureProfile(it.id) },
        onDismissStatus = vm::clearLookStatus,
        onDismissBlocker = vm::clearProfileBlocker,
    )
}

@Composable
private fun SettingsTabRoute(vm: MainViewModel) {
    val presetCountFlow = remember(vm) {
        vm.presets.map { it.size }.distinctUntilChanged()
    }
    val presetCount by presetCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val profileCountFlow = remember(vm) {
        vm.pictureProfiles.map { it.size }.distinctUntilChanged()
    }
    val profileCount by profileCountFlow.collectAsStateWithLifecycle(initialValue = 0)
    val connection by vm.connection.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val bleConnection by vm.bleConnection.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()

    SettingsAndDiagnosticsScreen(
        modifier = Modifier.fillMaxSize(),
        presetCount = presetCount,
        profileCount = profileCount,
        connection = connection,
        diagnostics = diagnostics,
        bleConnection = bleConnection,
        updateState = updateState,
        onCheckForUpdates = vm::checkForUpdates,
        onDownloadUpdate = vm::downloadAndInstallUpdate,
        onRecheckInstallPermission = vm::recheckInstallPermissionAndRetry,
        onSaveUpdateToDownloads = vm::savePendingUpdateToDownloads,
        onToggleAutoConnect = vm::setAutoConnectEnabled,
        onForgetCamera = vm::forgetSavedCamera,
        onExportPresetsJson = vm::exportBackupJson,
        onImportPresetsJson = vm::importBackupJson,
        onInspectUsb = vm::inspectUsb,
        onQueryUsbPtp = vm::queryUsbPtpDeviceInfo,
        onProbePcRemote = vm::probePcRemoteProperties,
        onProbeWifiProps = vm::probeCreativeLookOverWifiForDiagnostics,
        onProbeWifiSd = vm::probeWifiContentsProtocolForDiagnostics,
        onProbeUsbSd = vm::probeUsbContentsProtocolForDiagnostics,
        onWakeWifiViaBle = vm::wakeAndJoinWifiViaBluetooth,
        onBuildDiagnosticsReport = vm::buildDiagnosticsReport,
        onClearDiagnostics = vm::clearDiagnosticsLogs,
        onClearThumbnailCache = vm::clearThumbnailCache,
        onRefreshDiagCacheStats = vm::refreshDiagnosticsCacheStats,
        onShowBanner = vm::showStatusBanner,
    )
}
