package com.sonycompanion.app

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.sonycompanion.app.navigation.SonyCompanionRoot

/**
 * Single-activity entry point responsible solely for edge-to-edge configuration,
 * adaptive display refresh rate hints, USB attach intents, and hosting [SonyCompanionRoot].
 */
class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            vm.connectionController.refreshUsbDeviceState()
        }
        configureAdaptiveRefreshRate()
        setContent {
            SonyCompanionTheme {
                SonyCompanionRoot(vm = vm)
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
            vm.connectionController.refreshUsbDeviceState()
        }
    }
}
