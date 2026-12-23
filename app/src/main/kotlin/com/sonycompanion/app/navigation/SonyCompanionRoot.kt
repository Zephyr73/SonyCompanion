package com.sonycompanion.app.navigation

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sonycompanion.app.LookApplyTarget
import com.sonycompanion.app.LooksSection
import com.sonycompanion.app.MainViewModel
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.SonyJson
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private inline fun <reified T> nullableJsonSaver(): Saver<T?, String> = Saver(
    save = { value -> value?.let { SonyJson.Default.encodeToString(it) }.orEmpty() },
    restore = { raw ->
        raw.takeIf { it.isNotBlank() }?.let {
            runCatching { SonyJson.Default.decodeFromString<T>(it) }.getOrNull()
        }
    },
)

/**
 * Root navigation shell hosting the five SonyCompanion destinations, adaptive
 * portrait/landscape chrome, and top-level editor/connection modals.
 */
@Composable
fun SonyCompanionRoot(
    modifier: Modifier = Modifier,
    vm: MainViewModel = viewModel(),
) {
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.CAMERA) }
    var editingPreset by rememberSaveable(stateSaver = nullableJsonSaver<CreativeLookPreset>()) {
        mutableStateOf(null)
    }
    var editingProfile by rememberSaveable(stateSaver = nullableJsonSaver<PictureProfilePreset>()) {
        mutableStateOf(null)
    }
    var editorApplyWarning by rememberSaveable { mutableStateOf<EditorApplyWarning?>(null) }
    var showWifiSettings by rememberSaveable { mutableStateOf(false) }
    var showSetupGuide by rememberSaveable { mutableStateOf(false) }

    val looksSectionFlow = remember(vm) {
        vm.looks.map { it.activeSection }.distinctUntilChanged()
    }
    val activeLooksSection by looksSectionFlow.collectAsStateWithLifecycle(
        initialValue = LooksSection.CREATIVE_LOOKS,
    )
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
                vm.connectionController.refreshUsbDeviceState()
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
    val containerSize = LocalWindowInfo.current.containerSize
    val isLandscape = containerSize.width > containerSize.height

    LaunchedEffect(selectedTab) {
        vm.liveViewController.setLiveTabActive(selectedTab == AppTab.LIVE)
        if (selectedTab != AppTab.TRANSFER) {
            vm.transferController.clearTransientError()
        }
    }

    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (activity?.isChangingConfigurations != true) {
                        vm.liveViewController.onAppBackgrounded()
                    }
                }
                Lifecycle.Event.ON_START -> vm.liveViewController.onAppForegrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.diagnosticsController.clearBanner()
    }

    val currentSelectedTab by rememberUpdatedState(selectedTab)
    val currentIsProfileSection by rememberUpdatedState(isProfileSection)
    val movableMainBody = remember(vm, snackbarHostState) {
        movableContentOf { bodyModifier: Modifier ->
            RootMainContent(
                modifier = bodyModifier,
                vm = vm,
                selectedTab = currentSelectedTab,
                isProfileSection = currentIsProfileSection,
                snackbarHostState = snackbarHostState,
                onSelectTab = { selectedTab = it },
                onOpenWifiSettings = { showWifiSettings = true },
                onEditPreset = { editingPreset = it },
                onEditProfile = { editingProfile = it },
                onOpenSetupGuide = { showSetupGuide = true },
            )
        }
    }

    if (isLandscape) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg)
                .safeDrawingPadding(),
        ) {
            LandscapeNavigationRail(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
            )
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
                    TopHeaderBar(
                        selectedTab = selectedTab,
                        isProfileSection = isProfileSection,
                        showEmblem = false,
                        onOpenSetupGuide = { showSetupGuide = true },
                    )
                }
                movableMainBody(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg),
        ) {
            if (selectedTab != AppTab.LIVE) {
                TopHeaderBar(
                    selectedTab = selectedTab,
                    isProfileSection = isProfileSection,
                    showEmblem = true,
                    onOpenSetupGuide = { showSetupGuide = true },
                )
            }
            movableMainBody(
                Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            PortraitNavigationBar(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
            )
        }
    }

    RootOverlayDialogs(
        vm = vm,
        editingPreset = editingPreset,
        editingProfile = editingProfile,
        editorApplyWarning = editorApplyWarning,
        showWifiSettings = showWifiSettings,
        showSetupGuide = showSetupGuide,
        onDismissPreset = { editingPreset = null },
        onDismissProfile = { editingProfile = null },
        onDismissWarning = { editorApplyWarning = null },
        onNavigateToConnect = {
            editorApplyWarning = null
            selectedTab = AppTab.CAMERA
        },
        onRunEditorApply = ::runEditorApply,
        onDismissWifiSettings = { showWifiSettings = false },
        onDismissSetupGuide = { showSetupGuide = false },
    )
}
