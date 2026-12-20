package com.sonycompanion.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.math.abs
import kotlin.math.pow

/**
 * Curated 8-swatch photographic reference palette representing Standard (ST / neutral 0) tones:
 * Highlight -> Skin -> Warm Gold -> Foliage -> Coastal Cyan -> Deep Sky -> Crimson -> Shadow.
 */
data class PaletteSwatchSpec(
    val label: String,
    val baseColor: Color,
    val role: SwatchRole,
)

enum class SwatchRole {
    HIGHLIGHT,
    SKIN,
    WARM,
    GREEN,
    CYAN,
    BLUE,
    RED,
    SHADOW,
}

object SonyLookColorSimulator {
    val referenceSwatches: List<PaletteSwatchSpec> = listOf(
        PaletteSwatchSpec("HL", Color(0xFFEDE6DA), SwatchRole.HIGHLIGHT),
        PaletteSwatchSpec("Skin", Color(0xFFDDA587), SwatchRole.SKIN),
        PaletteSwatchSpec("Gold", Color(0xFFD4973A), SwatchRole.WARM),
        PaletteSwatchSpec("Leaf", Color(0xFF4F874E), SwatchRole.GREEN),
        PaletteSwatchSpec("Teal", Color(0xFF3E97A1), SwatchRole.CYAN),
        PaletteSwatchSpec("Sky", Color(0xFF376CB5), SwatchRole.BLUE),
        PaletteSwatchSpec("Red", Color(0xFFB53E47), SwatchRole.RED),
        PaletteSwatchSpec("Shdw", Color(0xFF262A33), SwatchRole.SHADOW),
    )

    fun simulateSwatch(spec: PaletteSwatchSpec, preset: CreativeLookPreset): Color {
        var r = spec.baseColor.red
        var g = spec.baseColor.green
        var b = spec.baseColor.blue

        // 1. Apply Sony base look profile characteristics
        val baseProfile = when (preset.baseLook) {
            CreativeLookBase.ST -> BaseProfile()
            CreativeLookBase.PT -> BaseProfile(contrast = -0.10f, saturation = 0.04f, highlightLift = 0.04f, shadowLift = 0.04f, warmBias = 0.04f)
            CreativeLookBase.NT -> BaseProfile(contrast = -0.20f, saturation = -0.20f, highlightLift = -0.02f, shadowLift = 0.03f)
            CreativeLookBase.VV -> BaseProfile(contrast = 0.16f, saturation = 0.30f, greenRich = 0.05f, blueDeep = 0.06f)
            CreativeLookBase.VV2 -> BaseProfile(contrast = 0.12f, saturation = 0.36f, highlightLift = 0.05f, clarityPop = 0.05f)
            CreativeLookBase.FL -> BaseProfile(contrast = 0.22f, saturation = -0.10f, fade = 0.06f, greenDeep = 0.10f, cyanMood = 0.08f, warmMuted = 0.08f)
            CreativeLookBase.IN -> BaseProfile(contrast = 0.08f, saturation = -0.28f, fade = 0.14f, slateShadowTint = 0.07f, warmBias = -0.02f)
            CreativeLookBase.SH -> BaseProfile(contrast = -0.22f, saturation = -0.14f, highlightLift = 0.08f, shadowLift = 0.14f, warmBias = 0.02f)
            CreativeLookBase.BW -> BaseProfile(contrast = 0.16f, monochrome = true)
            CreativeLookBase.SE -> BaseProfile(contrast = 0.06f, monochrome = true, sepia = true)
        }

        // Convert to HSV for controlled saturation & role-specific film curve emulation
        val hsv = FloatArray(3)
        rgbToHsv(r, g, b, hsv)

        val satFactor = (1f + baseProfile.saturation + (preset.saturation / 9f) * 0.55f).coerceIn(0f, 1.85f)
        hsv[1] = (hsv[1] * satFactor).coerceIn(0f, 1f)

        // Role nuances inspired by Sony's Creative Look color matrices
        when (spec.role) {
            SwatchRole.GREEN -> {
                if (baseProfile.greenDeep > 0f) {
                    hsv[0] = (hsv[0] + 10f).coerceIn(0f, 360f) // deeper emerald/pine shift in FL
                    hsv[2] = (hsv[2] - baseProfile.greenDeep).coerceIn(0.05f, 1f)
                }
                if (baseProfile.greenRich > 0f) {
                    hsv[1] = (hsv[1] + baseProfile.greenRich).coerceIn(0f, 1f)
                }
            }
            SwatchRole.CYAN -> {
                if (baseProfile.cyanMood > 0f) {
                    hsv[0] = (hsv[0] + 6f).coerceIn(0f, 360f)
                    hsv[1] = (hsv[1] * 0.92f).coerceIn(0f, 1f)
                }
            }
            SwatchRole.BLUE -> {
                if (baseProfile.blueDeep > 0f) {
                    hsv[1] = (hsv[1] + baseProfile.blueDeep).coerceIn(0f, 1f)
                    hsv[2] = (hsv[2] - 0.04f).coerceIn(0.05f, 1f)
                }
            }
            SwatchRole.WARM, SwatchRole.RED -> {
                if (baseProfile.warmMuted > 0f) {
                    hsv[1] = (hsv[1] * (1f - baseProfile.warmMuted * 0.9f)).coerceIn(0f, 1f)
                }
            }
            else -> Unit
        }

        val rgb = hsvToRgb(hsv[0], hsv[1], hsv[2])
        r = rgb[0]
        g = rgb[1]
        b = rgb[2]

        // 2. Monochrome / Sepia handling (BW & SE)
        if (baseProfile.monochrome) {
            val luma = 0.299f * r + 0.587f * g + 0.114f * b
            if (baseProfile.sepia) {
                r = (luma * 1.12f + 0.04f).coerceIn(0f, 1f)
                g = (luma * 0.98f + 0.01f).coerceIn(0f, 1f)
                b = (luma * 0.80f).coerceIn(0f, 1f)
            } else {
                r = luma
                g = luma
                b = luma
            }
        }

        // 3. Tone curve: Contrast, Highlights, Shadows, Clarity & Fade
        val totalContrast = (baseProfile.contrast + (preset.contrast / 9f) * 0.45f + (preset.clarity / 9f) * 0.12f)
            .coerceIn(-0.6f, 0.75f)
        val gamma = (1f - totalContrast * 0.45f).coerceIn(0.55f, 1.5f)
        fun shapeChannel(c: Float): Float {
            val contrasted = ((c - 0.5f) * (1f + totalContrast) + 0.5f).coerceIn(0f, 1f)
            var out = contrasted.pow(gamma)

            val lumaApprox = out
            // Highlights slider (-9..+9) emphasizes upper 45%
            val hlWeight = ((lumaApprox - 0.55f) / 0.45f).coerceIn(0f, 1f)
            out += (preset.highlights / 9f) * 0.18f * hlWeight + baseProfile.highlightLift * hlWeight

            // Shadows slider (-9..+9) emphasizes lower 45%
            val shWeight = ((0.45f - lumaApprox) / 0.45f).coerceIn(0f, 1f)
            out += (preset.shadows / 9f) * 0.20f * shWeight + baseProfile.shadowLift * shWeight

            // Fade (0..9) raises black floor and compresses bottom end
            val fadeFloor = (preset.fade / 9f) * 0.22f + baseProfile.fade
            out = fadeFloor + out * (1f - fadeFloor)
            return out.coerceIn(0f, 1f)
        }

        r = shapeChannel(r)
        g = shapeChannel(g)
        b = shapeChannel(b)

        // Subtle cool-slate shadow cast for IN look
        if (baseProfile.slateShadowTint > 0f && spec.role == SwatchRole.SHADOW) {
            b = (b + baseProfile.slateShadowTint).coerceIn(0f, 1f)
            g = (g + baseProfile.slateShadowTint * 0.4f).coerceIn(0f, 1f)
        }

        // 4. White balance mode / Kelvin + A-B / G-M live preview
        val effectiveWb = preset.effectiveWbMode
        val abTerm = (preset.wbShiftAmberBlue.toFloat() / 7f) * 0.10f
        val warmShift = when (effectiveWb) {
            WhiteBalanceMode.KEEP_CAMERA -> 0f
            WhiteBalanceMode.KELVIN -> ((preset.whiteBalanceKelvin - 5500) / 3500f).coerceIn(-0.8f, 0.9f) * 0.14f + abTerm
            WhiteBalanceMode.DAYLIGHT, WhiteBalanceMode.AWB -> abTerm
            WhiteBalanceMode.SHADE -> 0.06f + abTerm
            WhiteBalanceMode.CLOUDY -> 0.03f + abTerm
            WhiteBalanceMode.INCANDESCENT -> -0.08f + abTerm
            WhiteBalanceMode.FLUORESCENT -> -0.03f + abTerm
        } + baseProfile.warmBias

        val gmShift = if (effectiveWb != WhiteBalanceMode.KEEP_CAMERA) {
            (preset.wbShiftGreenMagenta.toFloat() / 7f) * 0.10f
        } else {
            0f
        }

        r = (r + warmShift).coerceIn(0f, 1f)
        b = (b - warmShift * 0.9f).coerceIn(0f, 1f)
        g = (g - gmShift).coerceIn(0f, 1f)
        r = (r + gmShift * 0.35f).coerceIn(0f, 1f)
        b = (b + gmShift * 0.35f).coerceIn(0f, 1f)

        return Color(red = r, green = g, blue = b)
    }

    private data class BaseProfile(
        val contrast: Float = 0f,
        val saturation: Float = 0f,
        val fade: Float = 0f,
        val highlightLift: Float = 0f,
        val shadowLift: Float = 0f,
        val warmBias: Float = 0f,
        val greenDeep: Float = 0f,
        val greenRich: Float = 0f,
        val cyanMood: Float = 0f,
        val blueDeep: Float = 0f,
        val warmMuted: Float = 0f,
        val slateShadowTint: Float = 0f,
        val clarityPop: Float = 0f,
        val monochrome: Boolean = false,
        val sepia: Boolean = false,
    )

    private fun rgbToHsv(r: Float, g: Float, b: Float, out: FloatArray) {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val h = when {
            delta <= 1e-6f -> 0f
            max == r -> ((g - b) / delta).let { if (it < 0f) it + 6f else it } * 60f
            max == g -> (((b - r) / delta) + 2f) * 60f
            else -> (((r - g) / delta) + 4f) * 60f
        }
        val s = if (max <= 1e-6f) 0f else delta / max
        out[0] = (h % 360f + 360f) % 360f
        out[1] = s.coerceIn(0f, 1f)
        out[2] = max.coerceIn(0f, 1f)
    }

    private fun hsvToRgb(h: Float, s: Float, v: Float): FloatArray {
        val c = v * s
        val hPrime = ((h % 360f + 360f) % 360f) / 60f
        val x = c * (1f - abs(hPrime % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            hPrime < 1f -> Triple(c, x, 0f)
            hPrime < 2f -> Triple(x, c, 0f)
            hPrime < 3f -> Triple(0f, c, x)
            hPrime < 4f -> Triple(0f, x, c)
            hPrime < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf(
            (rp + m).coerceIn(0f, 1f),
            (gp + m).coerceIn(0f, 1f),
            (bp + m).coerceIn(0f, 1f),
        )
    }
}

/**
 * Dual-row color comparison strip showing immutable Standard (ST) reference colors stacked
 * directly above the styled look's simulated colors.
 */
@Composable
fun LookPaletteComparisonStrip(
    preset: CreativeLookPreset,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
) {
    val swatches = SonyLookColorSimulator.referenceSwatches
    val styledColors = remember(preset) {
        swatches.map { SonyLookColorSimulator.simulateSwatch(it, preset) }.toImmutableList()
    }
    val swatchHeight = if (compact) 14.dp else 22.dp

    val labelWidth = if (compact) 42.dp else 68.dp

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp),
    ) {
        if (!compact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Spacer(modifier = Modifier.width(labelWidth))
                swatches.forEach { spec ->
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = spec.label,
                            fontSize = 9.sp,
                            fontFamily = JetBrainsMonoFamily,
                            color = SonyAlphaPalette.TextMuted,
                            maxLines = 1,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        )
                    }
                }
            }
        }

        // Row 1: Standard (ST Reference)
        val referenceColors = remember(swatches) { swatches.map { it.baseColor }.toImmutableList() }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (compact) "ST" else "STANDARD",
                modifier = Modifier.width(labelWidth),
                fontSize = 10.sp,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Medium,
                color = SonyAlphaPalette.TextMuted,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            )
            SwatchBarCanvas(
                colors = referenceColors,
                modifier = Modifier.weight(1f).height(swatchHeight),
            )
        }

        // Row 2: Styled Palette (Live Look Simulation)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = preset.baseLook.code,
                modifier = Modifier.width(labelWidth),
                fontSize = if (compact) 10.sp else 11.sp,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                color = SonyAlphaPalette.AlphaOrange,
                maxLines = 1,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            )
            SwatchBarCanvas(
                colors = styledColors,
                modifier = Modifier.weight(1f).height(swatchHeight),
            )
        }

        if (!compact) {
            val abTag = CreativeLookPreset.formatAbShift(preset.wbShiftAmberBlue, zeroLabel = "A0")
            val gmTag = CreativeLookPreset.formatGmShift(preset.wbShiftGreenMagenta, zeroLabel = "G0")
            val wbTag = when (val wb = preset.effectiveWbMode) {
                WhiteBalanceMode.KEEP_CAMERA -> "WB Keep"
                WhiteBalanceMode.KELVIN -> "${preset.whiteBalanceKelvin}K $abTag $gmTag"
                else -> "${wb.shortLabel} $abTag $gmTag"
            }
            Text(
                text = "Contrast ${signedPreview(preset.contrast)}  Highlights ${signedPreview(preset.highlights)}  Shadows ${signedPreview(preset.shadows)}  Fade +${preset.fade}  Sat ${signedPreview(preset.saturation)}  Clarity +${preset.clarity}  |  $wbTag",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = JetBrainsMonoFamily,
                color = SonyAlphaPalette.TextMuted,
            )
        }
    }
}

@Composable
private fun SwatchBarCanvas(
    colors: ImmutableList<Color>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        if (colors.isEmpty()) return@Canvas
        val gapPx = 2.dp.toPx()
        val totalGapPx = gapPx * (colors.size - 1)
        val cellWidth = (size.width - totalGapPx) / colors.size
        var x = 0f
        colors.forEach { color ->
            drawRect(
                color = color,
                topLeft = Offset(x, 0f),
                size = Size(cellWidth.coerceAtLeast(0f), size.height),
            )
            x += cellWidth + gapPx
        }
    }
}

private fun signedPreview(v: Int): String = if (v > 0) "+$v" else v.toString()
