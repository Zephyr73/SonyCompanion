package com.sonycompanion.app.navigation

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonycompanion.app.AlphaButton
import com.sonycompanion.app.AlphaDivider
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.AlphaModal
import com.sonycompanion.app.AlphaTextLink
import com.sonycompanion.app.InterFontFamily
import com.sonycompanion.app.MainViewModel
import com.sonycompanion.app.R
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.looks.CreativeLookEditorDialog
import com.sonycompanion.app.looks.PictureProfileEditorDialog
import com.sonycompanion.app.settings.CameraSetupGuideDialog
import com.sonycompanion.app.transfer.WifiTransferPromptDialog
import com.sonycompanion.app.ui.SonyIcons
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfilePreset

internal enum class AppTab(val label: String) {
    CAMERA("Connect"),
    LIVE("Live"),
    TRANSFER("Transfer"),
    LOOKS("Looks"),
    SETTINGS("Settings"),
}

internal enum class EditorApplyWarning {
    WIFI_NOT_CONNECTED,
    USB_NOT_CONNECTED,
}

private fun tabIcon(tab: AppTab) = when (tab) {
    AppTab.CAMERA -> SonyIcons.CameraLink
    AppTab.LIVE -> SonyIcons.EvfViewfinder
    AppTab.TRANSFER -> SonyIcons.SdTransfer
    AppTab.LOOKS -> SonyIcons.CreativePrism
    AppTab.SETTINGS -> SonyIcons.HardwareDial
}

@Composable
internal fun TopHeaderBar(
    selectedTab: AppTab,
    isProfileSection: Boolean,
    showEmblem: Boolean,
    onOpenSetupGuide: () -> Unit,
) {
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
                    onClick = onOpenSetupGuide,
                    tint = SonyAlphaPalette.TextMuted,
                )
            } else {
                Spacer(modifier = Modifier.size(38.dp))
            }
        }
        AlphaDivider()
    }
}

@Composable
internal fun RootMainContent(
    vm: MainViewModel,
    selectedTab: AppTab,
    isProfileSection: Boolean,
    snackbarHostState: SnackbarHostState,
    onSelectTab: (AppTab) -> Unit,
    onOpenWifiSettings: () -> Unit,
    onEditPreset: (CreativeLookPreset) -> Unit,
    onEditProfile: (PictureProfilePreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Crossfade(
            targetState = selectedTab,
            animationSpec = tween(160),
            modifier = Modifier.fillMaxSize(),
            label = "tabCrossfade",
        ) { tab ->
            when (tab) {
                AppTab.CAMERA -> CameraTabRoute(
                    vm = vm,
                    onOpenWifiSettings = onOpenWifiSettings,
                )
                AppTab.LIVE -> LiveTabRoute(vm = vm)
                AppTab.TRANSFER -> TransferTabRoute(
                    vm = vm,
                    onNavigateToConnect = { onSelectTab(AppTab.CAMERA) },
                )
                AppTab.LOOKS -> LooksTabRoute(
                    vm = vm,
                    onNavigateToConnect = { onSelectTab(AppTab.CAMERA) },
                    onEditPreset = onEditPreset,
                    onEditProfile = onEditProfile,
                )
                AppTab.SETTINGS -> SettingsTabRoute(vm = vm)
            }
        }

        AnimatedVisibility(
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
                            onEditProfile(PictureProfilePreset(name = "New Profile"))
                        } else {
                            onEditPreset(CreativeLookPreset(name = "New Look"))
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

@Composable
internal fun LandscapeNavigationRail(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
) {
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
                    .clickable { onSelectTab(tab) },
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
}

@Composable
internal fun PortraitNavigationBar(
    selectedTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
) {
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
                        .clickable { onSelectTab(tab) }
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

@Composable
internal fun RootOverlayDialogs(
    vm: MainViewModel,
    editingPreset: CreativeLookPreset?,
    editingProfile: PictureProfilePreset?,
    editorApplyWarning: EditorApplyWarning?,
    showWifiSettings: Boolean,
    showSetupGuide: Boolean,
    onDismissPreset: () -> Unit,
    onDismissProfile: () -> Unit,
    onDismissWarning: () -> Unit,
    onNavigateToConnect: () -> Unit,
    onRunEditorApply: (() -> Unit) -> Unit,
    onDismissWifiSettings: () -> Unit,
    onDismissSetupGuide: () -> Unit,
) {
    editingPreset?.let { preset ->
        CreativeLookEditorDialog(
            initial = preset,
            onDismiss = onDismissPreset,
            onSave = { updated ->
                vm.looksController.savePreset(updated)
                onDismissPreset()
            },
            onSaveAndApply = { updated ->
                vm.looksController.savePreset(updated)
                onDismissPreset()
                onRunEditorApply { vm.looksController.applyCreativeLookPreset(updated) }
            },
        )
    }

    val looks by vm.looks.collectAsStateWithLifecycle()
    editingProfile?.let { profile ->
        PictureProfileEditorDialog(
            initial = profile,
            readiness = looks.cameraReadiness,
            onCheckReadiness = { onRunEditorApply { vm.looksController.checkCameraReadiness() } },
            onDismiss = onDismissProfile,
            onSave = { updated ->
                vm.looksController.savePictureProfile(updated)
                onDismissProfile()
            },
            onSaveAndApply = { updated ->
                vm.looksController.savePictureProfile(updated)
                onDismissProfile()
                onRunEditorApply { vm.looksController.applyPictureProfilePreset(updated) }
            },
        )
    }

    editorApplyWarning?.let { warning ->
        AlphaModal(
            title = when (warning) {
                EditorApplyWarning.WIFI_NOT_CONNECTED -> "Saved — Wi-Fi Not Connected"
                EditorApplyWarning.USB_NOT_CONNECTED -> "Saved — USB Not Connected"
            },
            onDismiss = onDismissWarning,
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (warning) {
                        EditorApplyWarning.WIFI_NOT_CONNECTED -> {
                            AlphaTextLink(text = "OK", onClick = onDismissWarning)
                            Spacer(modifier = Modifier.width(8.dp))
                            AlphaButton(
                                text = "Go to Connect",
                                primary = true,
                                onClick = onNavigateToConnect,
                            )
                        }
                        EditorApplyWarning.USB_NOT_CONNECTED -> {
                            AlphaButton(
                                text = "Got It",
                                primary = true,
                                onClick = onDismissWarning,
                            )
                        }
                    }
                }
            },
        ) {
            Text(
                text = when (warning) {
                    EditorApplyWarning.WIFI_NOT_CONNECTED ->
                        "Your preset was saved. Connect to your camera over Wi-Fi on the Connect tab first before applying it."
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
            onDismiss = onDismissWifiSettings,
            onConnect = { updated ->
                onDismissWifiSettings()
                vm.transferController.updateSettings(updated)
            },
        )
    }

    if (showSetupGuide) {
        CameraSetupGuideDialog(onDismiss = onDismissSetupGuide)
    }
}
