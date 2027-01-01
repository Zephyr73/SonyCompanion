package com.sonycompanion.core.ptp

import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.roundToInt

data class MediaExifMetadata(
    val cameraModel: String? = null,
    val lensModel: String? = null,
    val focalLength: String? = null,
    val aperture: String? = null,
    val shutterSpeed: String? = null,
    val iso: String? = null,
    val exposureBias: String? = null,
    val whiteBalance: String? = null,
    val dateTimeOriginal: String? = null,
    val dimensions: String? = null,
    val gpsCoordinates: String? = null,
) {
    val hasCameraTags: Boolean
        get() = listOf(
            cameraModel, lensModel, focalLength, aperture, shutterSpeed, iso,
            exposureBias, whiteBalance, gpsCoordinates,
        ).any { !it.isNullOrBlank() }
}

/**
 * Extracts EXIF metadata from JPEG, HEIF, or ARW header bytes using AndroidX ExifInterface.
 */
object MediaMetadataExtractor {

    fun extract(bytes: ByteArray, fallbackWidth: Int = 0, fallbackHeight: Int = 0): MediaExifMetadata {
        if (bytes.isEmpty()) return MediaExifMetadata()
        if (HeifContainer.isHeif(bytes)) return extractHeif(bytes, fallbackWidth, fallbackHeight)
        return extractExifBytes(bytes, fallbackWidth, fallbackHeight)
    }

    /**
     * HEIF never goes through `ExifInterface`'s container path (it needs `MediaMetadataRetriever`, which
     * fails for Sony 4:2:2 10-bit HIF and for truncated header reads). The `Exif` item's TIFF payload and
     * the primary `ispe`/`irot` are read directly instead.
     */
    private fun extractHeif(bytes: ByteArray, fallbackWidth: Int, fallbackHeight: Int): MediaExifMetadata {
        val heif = HeifContainer.parse(bytes)
        val w = heif?.displayWidth?.takeIf { it > 0 } ?: fallbackWidth
        val h = heif?.displayHeight?.takeIf { it > 0 } ?: fallbackHeight
        val tiff = heif?.exifTiff ?: return MediaExifMetadata(dimensions = if (w > 0 && h > 0) "$w × $h" else null)
        val meta = extractExifBytes(tiff, w, h)
        return if (w > 0 && h > 0) meta.copy(dimensions = "$w × $h") else meta
    }

    private fun extractExifBytes(bytes: ByteArray, fallbackWidth: Int, fallbackHeight: Int): MediaExifMetadata {
        val exifMeta = runCatching {
            extractWithExifInterface(bytes, fallbackWidth, fallbackHeight)
        }.getOrDefault(MediaExifMetadata())
        if (exifMeta.hasCameraTags) return exifMeta

        // Fallback for truncated RAW/ARW headers where ExifInterface aborts on out-of-range SubIFD offsets.
        val tiffMeta = runCatching {
            extractTiffFallback(bytes, fallbackWidth, fallbackHeight)
        }.getOrNull()
        return if (tiffMeta != null && (tiffMeta.hasCameraTags || tiffMeta.dimensions != null)) {
            tiffMeta
        } else {
            exifMeta
        }
    }

    private fun extractWithExifInterface(
        bytes: ByteArray,
        fallbackWidth: Int,
        fallbackHeight: Int,
    ): MediaExifMetadata {
        val exif = ExifInterface(ByteArrayInputStream(bytes))

        val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        val cameraModel = formatCameraModel(make, model)

        val lens = exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()
            ?.takeIf { it.isNotBlank() }

        val focal35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        val focalVal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
        val focalLength = formatFocalLength(focalVal, focal35)

        val fNum = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
        val aperture = formatAperture(fNum)

        val expTime = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
        val shutterSpeed = formatShutterSpeed(expTime)

        val isoVal = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED)
        val iso = isoVal?.trim()?.takeIf { it.isNotBlank() }?.let { "ISO $it" }

        val ev = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, Double.NaN)
        val exposureBias = formatExposureBias(ev)

        val wbAttr = exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1)
        val whiteBalance = when (wbAttr) {
            ExifInterface.WHITE_BALANCE_AUTO.toInt() -> "Auto"
            ExifInterface.WHITE_BALANCE_MANUAL.toInt() -> "Manual"
            else -> null
        }

        val dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)

        val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 } ?: fallbackWidth
        val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 } ?: fallbackHeight
        val dimensions = if (w > 0 && h > 0) "$w × $h" else null

        val latLong = exif.latLong
        val gps = latLong?.let {
            String.format(Locale.US, "%.5f, %.5f", it[0], it[1])
        }

        return MediaExifMetadata(
            cameraModel = cameraModel,
            lensModel = lens,
            focalLength = focalLength,
            aperture = aperture,
            shutterSpeed = shutterSpeed,
            iso = iso,
            exposureBias = exposureBias,
            whiteBalance = whiteBalance,
            dateTimeOriginal = dateTime,
            dimensions = dimensions,
            gpsCoordinates = gps,
        )
    }

    private fun extractTiffFallback(
        bytes: ByteArray,
        fallbackWidth: Int,
        fallbackHeight: Int,
    ): MediaExifMetadata? {
        if (bytes.size < 16) return null
        val order = when {
            bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val buf = ByteBuffer.wrap(bytes).order(order)
        if ((buf.getShort(2).toInt() and 0xFFFF) != 0x002A) return null
        val ifd0Offset = buf.getInt(4)
        if (ifd0Offset <= 0 || ifd0Offset >= bytes.size - 2) return null

        var make = ""
        var model = ""
        var dateTime: String? = null
        var exifIfdOffset = -1
        var lens: String? = null
        var focalVal = 0.0
        var focal35 = 0
        var fNum = 0.0
        var expTime = 0.0
        var isoInt = 0
        var ev = Double.NaN
        var wbAttr = -1

        fun readAscii(type: Int, count: Int, valOffsetFieldPos: Int): String? {
            if (type != 2 || count <= 0) return null
            val rawOffset = if (count <= 4) valOffsetFieldPos else buf.getInt(valOffsetFieldPos)
            if (rawOffset < 0 || rawOffset + count > bytes.size) return null
            return String(bytes, rawOffset, count, Charsets.UTF_8).trimEnd('\u0000').trim().takeIf { it.isNotEmpty() }
        }

        fun readShort(type: Int, count: Int, valOffsetFieldPos: Int): Int? {
            if (type != 3 || count <= 0) return null
            return if (count == 1) {
                buf.getShort(valOffsetFieldPos).toInt() and 0xFFFF
            } else {
                val off = buf.getInt(valOffsetFieldPos)
                if (off < 0 || off + 2 > bytes.size) null else (buf.getShort(off).toInt() and 0xFFFF)
            }
        }

        fun readLong(type: Int, valOffsetFieldPos: Int): Int? {
            if (type != 4) return null
            return buf.getInt(valOffsetFieldPos)
        }

        fun readRational(type: Int, valOffsetFieldPos: Int): Double? {
            if (type != 5 && type != 10) return null
            val off = buf.getInt(valOffsetFieldPos)
            if (off < 0 || off + 8 > bytes.size) return null
            return if (type == 5) {
                val num = buf.getInt(off).toLong() and 0xFFFFFFFFL
                val den = buf.getInt(off + 4).toLong() and 0xFFFFFFFFL
                if (den == 0L) null else num.toDouble() / den.toDouble()
            } else {
                val num = buf.getInt(off)
                val den = buf.getInt(off + 4)
                if (den == 0) null else num.toDouble() / den.toDouble()
            }
        }

        fun walkIfd(offset: Int, handler: (tag: Int, type: Int, count: Int, valPos: Int) -> Unit) {
            if (offset <= 0 || offset + 2 > bytes.size) return
            val count = buf.getShort(offset).toInt() and 0xFFFF
            var pos = offset + 2
            repeat(count) {
                if (pos + 12 > bytes.size) return
                val tag = buf.getShort(pos).toInt() and 0xFFFF
                val type = buf.getShort(pos + 2).toInt() and 0xFFFF
                val cnt = buf.getInt(pos + 4)
                handler(tag, type, cnt, pos + 8)
                pos += 12
            }
        }

        walkIfd(ifd0Offset) { tag, type, cnt, valPos ->
            when (tag) {
                0x010F -> make = readAscii(type, cnt, valPos).orEmpty()
                0x0110 -> model = readAscii(type, cnt, valPos).orEmpty()
                0x0132 -> if (dateTime == null) dateTime = readAscii(type, cnt, valPos)
                0x8769 -> exifIfdOffset = readLong(type, valPos) ?: -1
            }
        }

        if (exifIfdOffset > 0) {
            walkIfd(exifIfdOffset) { tag, type, cnt, valPos ->
                when (tag) {
                    0x829A -> expTime = readRational(type, valPos) ?: expTime
                    0x829D -> fNum = readRational(type, valPos) ?: fNum
                    0x8827 -> isoInt = readShort(type, cnt, valPos) ?: isoInt
                    0x9003 -> dateTime = readAscii(type, cnt, valPos) ?: dateTime
                    0x9204 -> ev = readRational(type, valPos) ?: ev
                    0x920A -> focalVal = readRational(type, valPos) ?: focalVal
                    0xA403 -> wbAttr = readShort(type, cnt, valPos) ?: wbAttr
                    0xA405 -> focal35 = readShort(type, cnt, valPos) ?: focal35
                    0xA434 -> lens = readAscii(type, cnt, valPos) ?: lens
                }
            }
        }

        val dimensions = if (fallbackWidth > 0 && fallbackHeight > 0) "$fallbackWidth × $fallbackHeight" else null
        return MediaExifMetadata(
            cameraModel = formatCameraModel(make, model),
            lensModel = lens,
            focalLength = formatFocalLength(focalVal, focal35),
            aperture = formatAperture(fNum),
            shutterSpeed = formatShutterSpeed(expTime),
            iso = isoInt.takeIf { it > 0 }?.let { "ISO $it" },
            exposureBias = formatExposureBias(ev),
            whiteBalance = when (wbAttr) {
                0 -> "Auto"
                1 -> "Manual"
                else -> null
            },
            dateTimeOriginal = dateTime,
            dimensions = dimensions,
        )
    }

    private fun formatCameraModel(make: String, model: String): String? = when {
        model.isBlank() -> make.takeIf { it.isNotBlank() }
        make.isBlank() || model.startsWith(make, ignoreCase = true) -> model
        else -> "$make $model"
    }

    private fun formatFocalLength(focalVal: Double, focal35: Int): String? = when {
        focalVal > 0.0 && focal35 > 0 && focal35 != focalVal.roundToInt() ->
            String.format(Locale.US, "%.0f mm (%d mm eq.)", focalVal, focal35)
        focalVal > 0.0 -> String.format(Locale.US, "%.0f mm", focalVal)
        focal35 > 0 -> "$focal35 mm"
        else -> null
    }

    private fun formatAperture(fNum: Double): String? {
        if (fNum <= 0.0) return null
        val formatted = if (fNum == fNum.toInt().toDouble()) "${fNum.toInt()}" else String.format(Locale.US, "%.1f", fNum)
        return "f/$formatted"
    }

    private fun formatExposureBias(ev: Double): String? {
        if (ev.isNaN()) return null
        val sign = if (ev > 0.0) "+" else ""
        return String.format(Locale.US, "%s%.1f EV", sign, ev)
    }

    private fun formatShutterSpeed(seconds: Double): String? {
        if (seconds <= 0.0) return null
        return if (seconds < 1.0) {
            val denom = (1.0 / seconds).roundToInt().coerceAtLeast(1)
            "1/${denom}s"
        } else {
            String.format(Locale.US, "%.1fs", seconds)
        }
    }
}
