package com.sonycompanion.app.qr

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.sonycompanion.app.AlphaIconButton
import com.sonycompanion.app.JetBrainsMonoFamily
import com.sonycompanion.app.ParsedWifiQr
import com.sonycompanion.app.SonyAlphaPalette
import com.sonycompanion.app.SonyQrParser
import com.sonycompanion.app.ui.rememberPermissionFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal class WifiQrScannerController(
    val launchScan: () -> Unit,
)

/**
 * Shared pure-FOSS (CameraX + ZXing) Sony Wi-Fi QR scanner state holder & modal host,
 * including unified 3-state `CAMERA` permission handling.
 */
@Composable
internal fun rememberWifiQrScanner(
    onQrParsed: (ParsedWifiQr) -> Unit,
    onFeedback: (String) -> Unit,
): WifiQrScannerController {
    val context = LocalContext.current
    val latestOnParsed by rememberUpdatedState(onQrParsed)
    val latestOnFeedback by rememberUpdatedState(onFeedback)
    var showScanner by rememberSaveable { mutableStateOf(false) }

    val cameraPermission = rememberPermissionFlow(
        permissions = listOf(Manifest.permission.CAMERA),
        title = "Camera Permission Required",
        rationaleMessage = "Camera permission is required to scan the Sony Wi-Fi Direct QR code shown on your camera screen.",
        onGranted = { showScanner = true },
    )

    if (showScanner) {
        QrScannerDialog(
            onScanned = { rawValue ->
                showScanner = false
                val parsed = SonyQrParser.parse(rawValue)
                if (parsed != null) {
                    latestOnParsed(parsed)
                } else {
                    latestOnFeedback("Unsupported QR code. Open Wi-Fi Direct Info on camera.")
                }
            },
            onError = { message ->
                showScanner = false
                latestOnFeedback(message)
            },
            onDismiss = { showScanner = false },
        )
    }

    return remember(cameraPermission) {
        WifiQrScannerController(
            launchScan = {
                val hasCamHw = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
                if (!hasCamHw) {
                    latestOnFeedback("No camera hardware available on this device.")
                } else {
                    cameraPermission.launch()
                }
            },
        )
    }
}

@Composable
private fun QrScannerDialog(
    onScanned: (String) -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var hasFlash by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    val latestOnScanned by rememberUpdatedState(onScanned)
    val latestOnError by rememberUpdatedState(onError)

    DisposableEffect(lifecycleOwner, previewView) {
        val analysisExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "SonyQrAnalyzer").apply { isDaemon = true }
        }
        val reader = QRCodeReader()
        val delivered = AtomicBoolean(false)
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        var providerRef: ProcessCameraProvider? = null

        cameraProviderFuture.addListener(
            {
                runCatching {
                    val provider = cameraProviderFuture.get()
                    providerRef = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build()
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .apply {
                            setAnalyzer(analysisExecutor) { image ->
                                try {
                                    if (!delivered.get()) {
                                        val decoded = decodeQrFromImageProxy(image, reader)
                                        if (decoded != null && delivered.compareAndSet(false, true)) {
                                            mainExecutor.execute { latestOnScanned(decoded) }
                                        }
                                    }
                                } finally {
                                    image.close()
                                }
                            }
                        }

                    provider.unbindAll()
                    val camera = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                    boundCamera = camera
                    hasFlash = camera.cameraInfo.hasFlashUnit()
                }.onFailure { err ->
                    latestOnError("Unable to open camera scanner: ${err.message}")
                }
            },
            mainExecutor,
        )

        onDispose {
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            runCatching { providerRef?.unbindAll() }
            runCatching { analysisExecutor.shutdownNow() }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SonyAlphaPalette.ObsidianBg),
        ) {
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxSize(),
            )

            // Center targeting reticle
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(240.dp)
                    .drawBehind {
                        val corner = 26.dp.toPx()
                        val stroke = 2.5.dp.toPx()
                        val c = SonyAlphaPalette.AlphaOrange
                        // Top-left
                        drawLine(c, Offset(0f, 0f), Offset(corner, 0f), stroke)
                        drawLine(c, Offset(0f, 0f), Offset(0f, corner), stroke)
                        // Top-right
                        drawLine(c, Offset(size.width - corner, 0f), Offset(size.width, 0f), stroke)
                        drawLine(c, Offset(size.width, 0f), Offset(size.width, corner), stroke)
                        // Bottom-left
                        drawLine(c, Offset(0f, size.height - corner), Offset(0f, size.height), stroke)
                        drawLine(c, Offset(0f, size.height), Offset(corner, size.height), stroke)
                        // Bottom-right
                        drawLine(c, Offset(size.width - corner, size.height), Offset(size.width, size.height), stroke)
                        drawLine(c, Offset(size.width, size.height - corner), Offset(size.width, size.height), stroke)
                    },
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AlphaIconButton(
                        icon = Icons.Default.Close,
                        contentDescription = "Close scanner",
                        onClick = onDismiss,
                        tint = SonyAlphaPalette.TextPrimary,
                    )
                    Text(
                        text = "SCAN CAMERA WI-FI QR",
                        fontSize = 13.sp,
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        color = SonyAlphaPalette.AlphaOrange,
                    )
                }
                if (hasFlash) {
                    AlphaIconButton(
                        icon = if (torchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                        contentDescription = if (torchEnabled) "Turn off torch" else "Turn on torch",
                        tint = if (torchEnabled) SonyAlphaPalette.AlphaOrange else SonyAlphaPalette.TextPrimary,
                        bordered = true,
                        onClick = {
                            val next = !torchEnabled
                            torchEnabled = next
                            runCatching { boundCamera?.cameraControl?.enableTorch(next) }
                        },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(SonyAlphaPalette.PanelDark.copy(alpha = 0.88f))
                    .border(1.dp, SonyAlphaPalette.HairlineBorder)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Point at the QR code shown on your camera screen",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = SonyAlphaPalette.TextPrimary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Menu → Network → Cnct./PC Remote → Wi-Fi Direct Info.",
                    fontSize = 11.sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = SonyAlphaPalette.TextMuted,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private val qrHints: Map<DecodeHintType, Any> = mapOf(
    DecodeHintType.TRY_HARDER to true,
    DecodeHintType.ALSO_INVERTED to true,
    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
)

private fun decodeQrFromImageProxy(image: ImageProxy, reader: QRCodeReader): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null
    val yBytes = extractTightYPlane(
        buffer = plane.buffer,
        width = width,
        height = height,
        rowStride = plane.rowStride,
        pixelStride = plane.pixelStride,
    )
    return decodeQrFromTightLuma(yBytes, width, height, reader)
}

private fun extractTightYPlane(
    buffer: java.nio.ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
): ByteArray {
    val out = ByteArray(width * height)
    val dup = buffer.duplicate()
    if (pixelStride == 1 && rowStride == width) {
        dup.rewind()
        dup.get(out, 0, minOf(out.size, dup.remaining()))
        return out
    }
    for (row in 0 until height) {
        val rowStart = row * rowStride
        if (pixelStride == 1) {
            dup.position(rowStart)
            dup.get(out, row * width, minOf(width, dup.remaining()))
        } else {
            val outOffset = row * width
            for (col in 0 until width) {
                val idx = rowStart + col * pixelStride
                if (idx < dup.limit()) {
                    out[outOffset + col] = dup.get(idx)
                }
            }
        }
    }
    return out
}

internal fun decodeQrFromTightLuma(
    yLuma: ByteArray,
    width: Int,
    height: Int,
    reader: QRCodeReader = QRCodeReader(),
): String? {
    if (yLuma.size < width * height || width <= 0 || height <= 0) return null
    val source = PlanarYUVLuminanceSource(
        yLuma,
        width,
        height,
        0,
        0,
        width,
        height,
        false,
    )
    tryDecodeSource(source, reader)?.let { return it }

    // Camera EVF / OLED screens photographed in dim light can present light-on-dark polarity.
    val invertedLuma = ByteArray(width * height) { idx ->
        (255 - (yLuma[idx].toInt() and 0xFF)).toByte()
    }
    val invertedSource = PlanarYUVLuminanceSource(
        invertedLuma,
        width,
        height,
        0,
        0,
        width,
        height,
        false,
    )
    return tryDecodeSource(invertedSource, reader)
}

private fun tryDecodeSource(
    source: com.google.zxing.LuminanceSource,
    reader: QRCodeReader,
): String? {
    val bitmaps = arrayOf(
        BinaryBitmap(HybridBinarizer(source)),
        BinaryBitmap(GlobalHistogramBinarizer(source)),
    )
    for (bitmap in bitmaps) {
        try {
            return reader.decode(bitmap, qrHints).text
        } catch (_: ReaderException) {
            // Try next binarizer / polarity fallback
        } finally {
            reader.reset()
        }
    }
    return null
}
