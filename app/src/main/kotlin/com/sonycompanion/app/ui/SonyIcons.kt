package com.sonycompanion.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom 24dp camera-native vector iconography designed for SonyCompanion's flat OLED UI,
 * replacing generic Material placeholders (e.g. painter's palette, chain link, beetle).
 */
object SonyIcons {

    /** Camera body silhouette with shutter release and wireless link arc. */
    val CameraLink: ImageVector by lazy {
        ImageVector.Builder(
            name = "CameraLink",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            // Camera body
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Square,
                strokeLineJoin = StrokeJoin.Miter,
            ) {
                moveTo(3f, 8.5f)
                lineTo(7.5f, 8.5f)
                lineTo(9.2f, 6f)
                lineTo(14.8f, 6f)
                lineTo(16.5f, 8.5f)
                lineTo(21f, 8.5f)
                lineTo(21f, 19.5f)
                lineTo(3f, 19.5f)
                close()
            }
            // Lens mount ring
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
            ) {
                moveTo(12f, 10.5f)
                arcToRelative(3.5f, 3.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 0f, 7f)
                arcToRelative(3.5f, 3.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 0f, -7f)
            }
            // Top-right RF arc
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(18f, 3.5f)
                arcToRelative(4.2f, 4.2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 3.5f, 3.5f)
            }
        }.build()
    }

    /** Electronic viewfinder (EVF) corner reticle + center AF bracket. */
    val EvfViewfinder: ImageVector by lazy {
        ImageVector.Builder(
            name = "EvfViewfinder",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Square,
            ) {
                // Top-left corner
                moveTo(3.5f, 8f)
                lineTo(3.5f, 4.5f)
                lineTo(8f, 4.5f)
                // Top-right corner
                moveTo(16f, 4.5f)
                lineTo(20.5f, 4.5f)
                lineTo(20.5f, 8f)
                // Bottom-right corner
                moveTo(20.5f, 16f)
                lineTo(20.5f, 19.5f)
                lineTo(16f, 19.5f)
                // Bottom-left corner
                moveTo(8f, 19.5f)
                lineTo(3.5f, 19.5f)
                lineTo(3.5f, 16f)
            }
            // Center AF target box
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Square,
            ) {
                moveTo(9f, 9f)
                lineTo(15f, 9f)
                lineTo(15f, 15f)
                lineTo(9f, 15f)
                close()
            }
        }.build()
    }

    /** Notched SD card silhouette with contact pins. */
    val SdTransfer: ImageVector by lazy {
        ImageVector.Builder(
            name = "SdTransfer",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Square,
                strokeLineJoin = StrokeJoin.Miter,
            ) {
                moveTo(6f, 3.5f)
                lineTo(14.5f, 3.5f)
                lineTo(18.5f, 7.5f)
                lineTo(18.5f, 20.5f)
                lineTo(6f, 20.5f)
                close()
            }
            // Contact pins
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Square,
            ) {
                moveTo(9f, 7f)
                lineTo(9f, 10f)
                moveTo(11.75f, 7f)
                lineTo(11.75f, 10f)
                moveTo(14.5f, 7f)
                lineTo(14.5f, 10f)
            }
            // Transfer arrow inside card
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Square,
            ) {
                moveTo(12.25f, 13f)
                lineTo(12.25f, 17.5f)
                moveTo(9.75f, 15.2f)
                lineTo(12.25f, 17.7f)
                lineTo(14.75f, 15.2f)
            }
        }.build()
    }

    /** Tone-curve / Picture Profile frame for Creative Looks (replaces painter's palette). */
    val CreativePrism: ImageVector by lazy {
        ImageVector.Builder(
            name = "CreativePrism",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Square,
            ) {
                moveTo(4f, 4f)
                lineTo(20f, 4f)
                lineTo(20f, 20f)
                lineTo(4f, 20f)
                close()
            }
            // S-curve film tone curve
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(6.5f, 17.5f)
                curveTo(10.5f, 17.5f, 10.5f, 6.5f, 17.5f, 6.5f)
            }
            // Subtle baseline grid tick
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.25f,
            ) {
                moveTo(4.5f, 12f)
                lineTo(7f, 12f)
                moveTo(17f, 12f)
                lineTo(19.5f, 12f)
            }
        }.build()
    }

    /** Precision mechanical control dial for Settings. */
    val HardwareDial: ImageVector by lazy {
        ImageVector.Builder(
            name = "HardwareDial",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
            ) {
                moveTo(12f, 5.5f)
                arcToRelative(6.5f, 6.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 0f, 13f)
                arcToRelative(6.5f, 6.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 0f, -13f)
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Square,
            ) {
                moveTo(12f, 2.5f)
                lineTo(12f, 4.5f)
                moveTo(12f, 19.5f)
                lineTo(12f, 21.5f)
                moveTo(2.5f, 12f)
                lineTo(4.5f, 12f)
                moveTo(19.5f, 12f)
                lineTo(21.5f, 12f)
                moveTo(5.3f, 5.3f)
                lineTo(6.7f, 6.7f)
                moveTo(17.3f, 17.3f)
                lineTo(18.7f, 18.7f)
                moveTo(18.7f, 5.3f)
                lineTo(17.3f, 6.7f)
                moveTo(6.7f, 17.3f)
                lineTo(5.3f, 18.7f)
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
            ) {
                moveTo(12f, 10f)
                arcToRelative(2f, 2f, 0f, isMoreThanHalf = true, isPositiveArc = true, 0f, 4f)
                arcToRelative(2f, 2f, 0f, isMoreThanHalf = true, isPositiveArc = true, 0f, -4f)
            }
        }.build()
    }

    /** Oscilloscope / telemetry pulse for Advanced Diagnostics. */
    val DiagnosticsPulse: ImageVector by lazy {
        ImageVector.Builder(
            name = "DiagnosticsPulse",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Square,
            ) {
                moveTo(3f, 5f)
                lineTo(21f, 5f)
                lineTo(21f, 19f)
                lineTo(3f, 19f)
                close()
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5.5f, 12.5f)
                lineTo(8.5f, 12.5f)
                lineTo(10.5f, 8.5f)
                lineTo(13.5f, 15.5f)
                lineTo(15.5f, 12.5f)
                lineTo(18.5f, 12.5f)
            }
        }.build()
    }
}
