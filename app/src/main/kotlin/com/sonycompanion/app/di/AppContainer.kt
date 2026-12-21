package com.sonycompanion.app.di

import android.app.Application
import com.sonycompanion.app.diagnostics.DiagnosticsRecorder
import com.sonycompanion.app.media.MediaBitmapStore
import com.sonycompanion.core.ble.SonyBleConnector
import com.sonycompanion.core.ble.SonyBleScanner
import com.sonycompanion.core.database.SonyCompanionDatabase
import com.sonycompanion.core.model.AppDispatchers
import com.sonycompanion.core.ptp.MediaThumbnailCache
import com.sonycompanion.core.ptp.PtpIpSession
import com.sonycompanion.core.ptp.UsbPtpProbe
import com.sonycompanion.core.ptp.UsbPtpSession

/**
 * Manual dependency container owned by [SonyCompanionApp].
 * Provides app-scoped singletons and clean test seams without annotation-processing overhead.
 */
class AppContainer(
    val application: Application,
    val dispatchers: AppDispatchers = AppDispatchers.default(),
) {
    val diagnosticsRecorder: DiagnosticsRecorder by lazy { DiagnosticsRecorder() }
    val database: SonyCompanionDatabase by lazy { SonyCompanionDatabase.build(application) }
    val preferencesStore: CameraPreferencesStore by lazy {
        AndroidCameraPreferencesStore(application, dispatchers)
    }
    val bleConnector: SonyBleConnector by lazy {
        SonyBleConnector(application, diagnosticsRecorder, dispatchers)
    }
    val bleScanner: SonyBleScanner by lazy { SonyBleScanner(application) }
    val usbProbe: UsbPtpProbe by lazy { UsbPtpProbe(application, dispatchers) }
    val usbSession: UsbPtpSession by lazy { UsbPtpSession(application, diagnosticsRecorder, dispatchers) }
    val ptpIpSession: PtpIpSession by lazy { PtpIpSession(diagnosticsRecorder, dispatchers) }
    val thumbnailCache: MediaThumbnailCache by lazy { MediaThumbnailCache(application) }
    val bitmapStore: MediaBitmapStore by lazy { MediaBitmapStore(thumbnailCache, dispatchers) }
}
