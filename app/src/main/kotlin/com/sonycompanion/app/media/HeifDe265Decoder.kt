package com.sonycompanion.app.media

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import com.sonycompanion.core.ptp.HeifContainer

/**
 * Software HEIF preview decoder backed by pinned `libde265 v1.1.3` (`arm64-v8a` only).
 *
 * Only decodes single-item `hvc1` previews within [HeifContainer.MAX_PREVIEW_DIM] and
 * [HeifContainer.MAX_PREVIEW_PIXELS]. Safely returns `null` when the native library is absent
 * (32-bit ARM, x86/x86_64, or JVM unit tests) instead of throwing [UnsatisfiedLinkError].
 */
object HeifDe265Decoder {

    private val libraryLoaded: Boolean by lazy {
        try {
            System.loadLibrary("heif_de265")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    val isAvailable: Boolean
        get() = libraryLoaded

    /**
     * Decodes the embedded `hvc1` preview item from [bytes] (a full HIF or a single-item wrapped
     * preview from [HeifContainer.wrapSingleItemHeif]), applying `irot` rotation.
     */
    fun decodePreview(bytes: ByteArray): Bitmap? {
        if (!libraryLoaded) return null
        val payload = HeifContainer.extractPreviewPayload(bytes) ?: return null
        val loc = payload.location
        val outDims = IntArray(2)
        val pixels = try {
            nativeDecodeHevcPreview(
                hvcc = loc.hvcc,
                sample = payload.sampleBytes,
                expectedWidth = loc.width,
                expectedHeight = loc.height,
                matrixCoefficients = loc.matrixCoefficients,
                fullRange = loc.fullRange,
                outDims = outDims,
            )
        } catch (_: UnsatisfiedLinkError) {
            null
        } ?: return null
        val outW = outDims[0]
        val outH = outDims[1]
        if (outW <= 0 || outH <= 0 || pixels.size != outW * outH) return null
        val bitmap = Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
        return MediaBitmapStore.applyExifOrientation(bitmap, irotToExifOrientation(loc.rotationQuarterTurns))
    }

    /**
     * Maps ISO/IEC 23008-12 `irot` (counter-clockwise quarter turns, 0..3) to the equivalent
     * [ExifInterface] orientation constant so [MediaBitmapStore.applyExifOrientation] rotates properly.
     */
    internal fun irotToExifOrientation(quarterTurns: Int): Int = when (quarterTurns and 3) {
        1 -> ExifInterface.ORIENTATION_ROTATE_270
        2 -> ExifInterface.ORIENTATION_ROTATE_180
        3 -> ExifInterface.ORIENTATION_ROTATE_90
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    @JvmStatic
    private external fun nativeDecodeHevcPreview(
        hvcc: ByteArray,
        sample: ByteArray,
        expectedWidth: Int,
        expectedHeight: Int,
        matrixCoefficients: Int,
        fullRange: Boolean,
        outDims: IntArray,
    ): IntArray?
}
