package com.sonycompanion.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.PictureProfilePreset
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.util.Collections

/**
 * Curated 10-swatch ColorChecker-inspired photographic reference strip:
 * Deep Black -> Shadow -> Skin -> Red -> Gold -> Foliage -> Cyan -> Sky -> Magenta -> Highlight.
 */
data class PaletteSwatchSpec(
    val label: String,
    val baseColor: Color,
    val role: SwatchRole,
)

enum class SwatchRole {
    DEEP_BLACK,
    SHADOW,
    SKIN,
    RED,
    WARM,
    GREEN,
    CYAN,
    BLUE,
    MAGENTA,
    HIGHLIGHT,
}

object SonyLookColorSimulator {
    val referenceSwatches: ImmutableList<PaletteSwatchSpec> = persistentListOf(
        PaletteSwatchSpec("Blk", Color(0xFF14161B), SwatchRole.DEEP_BLACK),
        PaletteSwatchSpec("Shdw", Color(0xFF343944), SwatchRole.SHADOW),
        PaletteSwatchSpec("Skin", Color(0xFFDDA587), SwatchRole.SKIN),
        PaletteSwatchSpec("Red", Color(0xFFC23B43), SwatchRole.RED),
        PaletteSwatchSpec("Gold", Color(0xFFD99B34), SwatchRole.WARM),
        PaletteSwatchSpec("Leaf", Color(0xFF4A8C4D), SwatchRole.GREEN),
        PaletteSwatchSpec("Teal", Color(0xFF3698A2), SwatchRole.CYAN),
        PaletteSwatchSpec("Sky", Color(0xFF356AC0), SwatchRole.BLUE),
        PaletteSwatchSpec("Mag", Color(0xFFAC499A), SwatchRole.MAGENTA),
        PaletteSwatchSpec("HL", Color(0xFFEFEAE0), SwatchRole.HIGHLIGHT),
    )

    internal val referenceColors: ImmutableList<Color> =
        referenceSwatches.map { it.baseColor }.toImmutableList()

    private val referenceLinearRgb: Array<FloatArray> = Array(referenceSwatches.size) { idx ->
        val c = referenceSwatches[idx].baseColor
        floatArrayOf(
            SonyColorMath.srgbToLinear(c.red),
            SonyColorMath.srgbToLinear(c.green),
            SonyColorMath.srgbToLinear(c.blue),
        )
    }

    private data class LookVisualKey(
        val baseLook: CreativeLookBase,
        val contrast: Int,
        val highlights: Int,
        val shadows: Int,
        val fade: Int,
        val saturation: Int,
        val wbMode: WhiteBalanceMode,
        val kelvin: Int,
        val abShift: Double,
        val gmShift: Double,
    )

    private data class ProfileVisualKey(
        val params: PictureProfileParameters,
        val wbMode: WhiteBalanceMode,
        val kelvin: Int,
        val abShift: Double,
        val gmShift: Double,
    )

    private const val PALETTE_CACHE_MAX = 128

    private val lookPaletteCache: MutableMap<LookVisualKey, ImmutableList<Color>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<LookVisualKey, ImmutableList<Color>>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LookVisualKey, ImmutableList<Color>>): Boolean =
                    size > PALETTE_CACHE_MAX
            },
        )

    private val profilePaletteCache: MutableMap<ProfileVisualKey, ImmutableList<Color>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<ProfileVisualKey, ImmutableList<Color>>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ProfileVisualKey, ImmutableList<Color>>): Boolean =
                    size > PALETTE_CACHE_MAX
            },
        )

    private fun toWhiteBalancedOklch(linIn: FloatArray, wbGains: FloatArray): FloatArray {
        val wbLin = SonyColorMath.applyWhiteBalanceGains(linIn, wbGains)
        return SonyColorMath.oklabToOklch(
            SonyColorMath.linearRgbToOklab(
                wbLin[0].coerceIn(0f, 1f),
                wbLin[1].coerceIn(0f, 1f),
                wbLin[2].coerceIn(0f, 1f),
            ),
        )
    }

    fun simulateLookPalette(preset: CreativeLookPreset): ImmutableList<Color> {
        val key = LookVisualKey(
            baseLook = preset.baseLook,
            contrast = preset.contrast,
            highlights = preset.highlights,
            shadows = preset.shadows,
            fade = preset.fade,
            saturation = preset.saturation,
            wbMode = preset.effectiveWbMode,
            kelvin = preset.whiteBalanceKelvin,
            abShift = preset.wbShiftAmberBlue,
            gmShift = preset.wbShiftGreenMagenta,
        )
        lookPaletteCache[key]?.let { return it }
        val wbGains = SonyColorMath.computeWhiteBalanceGains(
            wbMode = key.wbMode,
            kelvin = key.kelvin,
            abShift = key.abShift,
            gmShift = key.gmShift,
        )
        val lookCurve = curveParamsFor(preset.baseLook)
        val computed = List(referenceSwatches.size) { idx ->
            simulateSwatchInternal(referenceSwatches[idx], referenceLinearRgb[idx], wbGains, lookCurve, preset)
        }.toImmutableList()
        lookPaletteCache[key] = computed
        return computed
    }

    fun simulateProfilePalette(preset: PictureProfilePreset): ImmutableList<Color> {
        val params = if (preset.customizeParameters) {
            preset.parameters.clamped()
        } else {
            PictureProfileParameters.defaultsForSlot(preset.slot)
        }
        val key = ProfileVisualKey(
            params = params,
            wbMode = preset.wbMode,
            kelvin = preset.whiteBalanceKelvin,
            abShift = preset.wbShiftAmberBlue,
            gmShift = preset.wbShiftGreenMagenta,
        )
        profilePaletteCache[key]?.let { return it }
        val wbGains = SonyColorMath.computeWhiteBalanceGains(
            wbMode = key.wbMode,
            kelvin = key.kelvin,
            abShift = key.abShift,
            gmShift = key.gmShift,
        )
        val computed = List(referenceSwatches.size) { idx ->
            simulateProfileSwatchInternal(referenceLinearRgb[idx], wbGains, params)
        }.toImmutableList()
        profilePaletteCache[key] = computed
        return computed
    }

    private data class LookCurveParams(
        val contrast: Float = 0f,
        val fade: Float = 0f,
        val highlightLift: Float = 0f,
        val shadowLift: Float = 0f,
        val coolShadowTint: Float = 0f,
    )

    private fun curveParamsFor(baseLook: CreativeLookBase): LookCurveParams = when (baseLook) {
        CreativeLookBase.ST -> LookCurveParams()
        CreativeLookBase.PT -> LookCurveParams(contrast = -0.10f, highlightLift = 0.04f, shadowLift = 0.04f)
        CreativeLookBase.NT -> LookCurveParams(contrast = -0.18f, shadowLift = 0.03f)
        CreativeLookBase.VV -> LookCurveParams(contrast = 0.14f)
        CreativeLookBase.VV2 -> LookCurveParams(contrast = 0.10f, highlightLift = 0.04f)
        CreativeLookBase.FL -> LookCurveParams(contrast = 0.20f, fade = 0.06f)
        CreativeLookBase.IN -> LookCurveParams(contrast = 0.06f, fade = 0.12f, coolShadowTint = 0.05f)
        CreativeLookBase.SH -> LookCurveParams(contrast = -0.20f, highlightLift = 0.08f, shadowLift = 0.12f)
        CreativeLookBase.BW -> LookCurveParams(contrast = 0.16f)
        CreativeLookBase.SE -> LookCurveParams(contrast = 0.06f)
    }

    fun simulateSwatch(spec: PaletteSwatchSpec, preset: CreativeLookPreset): Color {
        val linIn = floatArrayOf(
            SonyColorMath.srgbToLinear(spec.baseColor.red),
            SonyColorMath.srgbToLinear(spec.baseColor.green),
            SonyColorMath.srgbToLinear(spec.baseColor.blue),
        )
        val wbGains = SonyColorMath.computeWhiteBalanceGains(
            wbMode = preset.effectiveWbMode,
            kelvin = preset.whiteBalanceKelvin,
            abShift = preset.wbShiftAmberBlue,
            gmShift = preset.wbShiftGreenMagenta,
        )
        return simulateSwatchInternal(spec, linIn, wbGains, curveParamsFor(preset.baseLook), preset)
    }

    private fun simulateSwatchInternal(
        spec: PaletteSwatchSpec,
        linIn: FloatArray,
        wbGains: FloatArray,
        lookCurve: LookCurveParams,
        preset: CreativeLookPreset,
    ): Color {
        val lch = toWhiteBalancedOklch(linIn, wbGains)
        val styledLch = SonyColorMath.applyBaseLookOklch(lch, preset.baseLook)

        val satScale = (1f + (preset.saturation / 9f) * 0.55f).coerceIn(0f, 1.85f)
        if (preset.baseLook != CreativeLookBase.BW && preset.baseLook != CreativeLookBase.SE) {
            styledLch[1] = (styledLch[1] * satScale).coerceIn(0f, 0.45f)
        }

        val lab = SonyColorMath.oklchToOklab(styledLch[0], styledLch[1], styledLch[2])
        val linStyled = SonyColorMath.oklabToLinearRgb(lab[0], lab[1], lab[2])

        val yIn = SonyColorMath.linearLuma(linStyled[0], linStyled[1], linStyled[2]).coerceIn(0f, 1f)
        val yOutSrgb = SonyColorMath.evaluateLookToneCurve(
            linearY = yIn,
            preset = preset,
            baseContrast = lookCurve.contrast,
            baseFade = lookCurve.fade,
            highlightLift = lookCurve.highlightLift,
            shadowLift = lookCurve.shadowLift,
        )

        var r = SonyColorMath.linearToSrgb(linStyled[0])
        var g = SonyColorMath.linearToSrgb(linStyled[1])
        var b = SonyColorMath.linearToSrgb(linStyled[2])
        val baseSrgbY = SonyColorMath.linearToSrgb(yIn).coerceAtLeast(1e-3f)
        if (yIn < 0.002f) {
            r = yOutSrgb
            g = yOutSrgb
            b = yOutSrgb
        } else {
            val ratio = (yOutSrgb / baseSrgbY).coerceIn(0f, 6f)
            val floorBlend = lookCurve.fade + (preset.fade / 9f) * 0.20f
            r = (floorBlend * 0.5f + r * ratio * (1f - floorBlend * 0.5f)).coerceIn(0f, 1f)
            g = (floorBlend * 0.5f + g * ratio * (1f - floorBlend * 0.5f)).coerceIn(0f, 1f)
            b = (floorBlend * 0.5f + b * ratio * (1f - floorBlend * 0.5f)).coerceIn(0f, 1f)
        }

        if (lookCurve.coolShadowTint > 0f && spec.role == SwatchRole.SHADOW) {
            b = (b + lookCurve.coolShadowTint).coerceIn(0f, 1f)
            g = (g + lookCurve.coolShadowTint * 0.35f).coerceIn(0f, 1f)
        }
        return Color(red = r, green = g, blue = b)
    }

    fun simulateProfileSwatch(spec: PaletteSwatchSpec, preset: PictureProfilePreset): Color {
        val params = if (preset.customizeParameters) {
            preset.parameters.clamped()
        } else {
            PictureProfileParameters.defaultsForSlot(preset.slot)
        }
        val linIn = floatArrayOf(
            SonyColorMath.srgbToLinear(spec.baseColor.red),
            SonyColorMath.srgbToLinear(spec.baseColor.green),
            SonyColorMath.srgbToLinear(spec.baseColor.blue),
        )
        val wbGains = SonyColorMath.computeWhiteBalanceGains(
            wbMode = preset.wbMode,
            kelvin = preset.whiteBalanceKelvin,
            abShift = preset.wbShiftAmberBlue,
            gmShift = preset.wbShiftGreenMagenta,
        )
        return simulateProfileSwatchInternal(linIn, wbGains, params)
    }

    private fun simulateProfileSwatchInternal(
        linIn: FloatArray,
        wbGains: FloatArray,
        params: PictureProfileParameters,
    ): Color {
        val lch = toWhiteBalancedOklch(linIn, wbGains)
        val modeLch = SonyColorMath.applyColorModeOklch(lch, params.colorMode)
        if (params.colorMode != PictureProfileColorMode.BW) {
            val satFactor = ((params.saturation + 32f) / 32f).let { raw ->
                if (raw <= 1f) raw else 1f + (raw - 1f) * 0.85f
            }.coerceIn(0f, 1.85f)
            modeLch[1] = (modeLch[1] * satFactor).coerceIn(0f, 0.45f)
            modeLch[2] = (modeLch[2] + (params.colorPhase / 7f) * 14f + 360f) % 360f
        }
        val depthLch = SonyColorMath.applyColorDepth6Axis(modeLch, params)
        val lab = SonyColorMath.oklchToOklab(depthLch[0], depthLch[1], depthLch[2])
        val linColored = SonyColorMath.oklabToLinearRgb(lab[0], lab[1], lab[2])

        val yIn = SonyColorMath.linearLuma(linColored[0], linColored[1], linColored[2]).coerceIn(0f, 1f)
        val yOut = SonyColorMath.evaluateProfileToneCurve(yIn, params)
        val linOutY = SonyColorMath.srgbToLinear(yOut)

        // Blend ratio in linear space while keeping lifted log/pedestal black floors clean
        val ratio = if (yIn > 1e-4f) (linOutY / yIn).coerceIn(0f, 12f) else 0f
        val liftRgb = floatArrayOf(
            (linColored[0] * ratio).coerceIn(0f, 1f),
            (linColored[1] * ratio).coerceIn(0f, 1f),
            (linColored[2] * ratio).coerceIn(0f, 1f),
        )
        val outY = SonyColorMath.linearLuma(liftRgb[0], liftRgb[1], liftRgb[2])
        val floorDelta = (linOutY - outY).coerceAtLeast(0f)

        return Color(
            red = SonyColorMath.linearToSrgb((liftRgb[0] + floorDelta).coerceIn(0f, 1f)),
            green = SonyColorMath.linearToSrgb((liftRgb[1] + floorDelta).coerceIn(0f, 1f)),
            blue = SonyColorMath.linearToSrgb((liftRgb[2] + floorDelta).coerceIn(0f, 1f)),
        )
    }

    fun sampleLookCurve(preset: CreativeLookPreset, steps: Int = 33): ImmutableList<Float> {
        val lookCurve = curveParamsFor(preset.baseLook)
        return List(steps) { idx ->
            val xSrgb = idx.toFloat() / (steps - 1).coerceAtLeast(1)
            SonyColorMath.evaluateLookToneCurve(
                linearY = SonyColorMath.srgbToLinear(xSrgb),
                preset = preset,
                baseContrast = lookCurve.contrast,
                baseFade = lookCurve.fade,
                highlightLift = lookCurve.highlightLift,
                shadowLift = lookCurve.shadowLift,
            )
        }.toImmutableList()
    }

    fun sampleProfileCurve(preset: PictureProfilePreset, steps: Int = 33): ImmutableList<Float> {
        val params = if (preset.customizeParameters) {
            preset.parameters.clamped()
        } else {
            PictureProfileParameters.defaultsForSlot(preset.slot)
        }
        return List(steps) { idx ->
            val xSrgb = idx.toFloat() / (steps - 1).coerceAtLeast(1)
            SonyColorMath.evaluateProfileToneCurve(
                linearY = SonyColorMath.srgbToLinear(xSrgb),
                params = params,
            )
        }.toImmutableList()
    }
}

/**
 * Dual-row color comparison strip for Creative Looks showing Standard (ST) reference swatches
 * above simulated look swatches, with a live mini tone-curve graph in studio editor mode.
 */
@Composable
fun LookPaletteComparisonStrip(
    preset: CreativeLookPreset,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
) {
    val styledColors = remember(preset) {
        SonyLookColorSimulator.simulateLookPalette(preset)
    }
    val curvePoints = remember(preset, compact) {
        if (compact) null else SonyLookColorSimulator.sampleLookCurve(preset)
    }
    val summary = remember(preset, compact) {
        if (compact) {
            null
        } else {
            val wbTag = PictureProfilePreset.formatWhiteBalanceSummary(
                wbMode = preset.effectiveWbMode,
                kelvin = preset.whiteBalanceKelvin,
                abShift = preset.wbShiftAmberBlue,
                gmShift = preset.wbShiftGreenMagenta,
            )
            "Con ${CreativeLookPreset.formatSigned(preset.contrast)}  HL ${CreativeLookPreset.formatSigned(preset.highlights)}  Sh ${CreativeLookPreset.formatSigned(preset.shadows)}  Fade ${CreativeLookPreset.formatSigned(preset.fade)}  Sat ${CreativeLookPreset.formatSigned(preset.saturation)}  |  $wbTag"
        }
    }

    ColorPaletteComparisonStrip(
        referenceLabel = if (compact) "ST" else "STD",
        activeLabel = preset.baseLook.code,
        referenceColors = SonyLookColorSimulator.referenceColors,
        styledColors = styledColors,
        curvePoints = curvePoints,
        summaryText = summary,
        compact = compact,
        modifier = modifier,
    )
}

/**
 * Dual-row color comparison strip for Picture Profiles showing Standard reference swatches
 * above simulated PP swatches (Gamma, Knee, Black Gamma, Color Mode, Saturation, Phase, Color Depth, WB).
 */
@Composable
fun PictureProfilePaletteComparisonStrip(
    preset: PictureProfilePreset,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
) {
    val styledColors = remember(preset) {
        SonyLookColorSimulator.simulateProfilePalette(preset)
    }
    val curvePoints = remember(preset, compact) {
        if (compact) null else SonyLookColorSimulator.sampleProfileCurve(preset)
    }
    val summary = remember(preset, compact) {
        if (compact) {
            null
        } else {
            val p = if (preset.customizeParameters) preset.parameters else PictureProfileParameters.defaultsForSlot(preset.slot)
            val kneeTag = if (p.kneeMode == PictureProfileKneeMode.AUTO) {
                "Auto"
            } else {
                PictureProfileParameters.formatKneePoint(p.kneeManualPoint)
            }
            "${p.gamma.label}  ${p.colorMode.label}  Blk ${CreativeLookPreset.formatSigned(p.blackLevel)}  Sat ${CreativeLookPreset.formatSigned(p.saturation)}  Knee $kneeTag"
        }
    }

    ColorPaletteComparisonStrip(
        referenceLabel = if (compact) "REF" else "STD",
        activeLabel = preset.slot.code,
        referenceColors = SonyLookColorSimulator.referenceColors,
        styledColors = styledColors,
        curvePoints = curvePoints,
        summaryText = summary,
        compact = compact,
        modifier = modifier,
    )
}

@Composable
private fun ColorPaletteComparisonStrip(
    referenceLabel: String,
    activeLabel: String,
    referenceColors: ImmutableList<Color>,
    styledColors: ImmutableList<Color>,
    curvePoints: ImmutableList<Float>?,
    summaryText: String?,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val swatches = SonyLookColorSimulator.referenceSwatches
    val swatchHeight = if (compact) 13.dp else 20.dp
    val barGap = if (compact) 3.dp else 4.dp
    val curveSize = swatchHeight * 2 + barGap
    val labelWidth = 32.dp
    val showCurve = !compact && curvePoints != null

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp),
    ) {
        if (!compact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Spacer(modifier = Modifier.width(labelWidth))
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        swatches.forEach { spec ->
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Text(
                                    text = spec.label,
                                    fontSize = 8.sp,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = SonyAlphaPalette.TextMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                                )
                            }
                        }
                    }
                }
                if (showCurve) {
                    Box(modifier = Modifier.width(curveSize), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Tone",
                            fontSize = 8.sp,
                            fontFamily = JetBrainsMonoFamily,
                            color = SonyAlphaPalette.TextMuted,
                            maxLines = 1,
                            softWrap = false,
                            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(barGap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = referenceLabel,
                        modifier = Modifier.width(labelWidth),
                        fontSize = 9.sp,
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = activeLabel,
                        modifier = Modifier.width(labelWidth),
                        fontSize = 9.sp,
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
            }
            if (!compact && curvePoints != null) {
                ToneCurveMiniGraph(
                    curvePoints = curvePoints,
                    modifier = Modifier.size(curveSize),
                )
            }
        }
        if (!compact && !summaryText.isNullOrBlank()) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = JetBrainsMonoFamily,
                color = SonyAlphaPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val TONE_CURVE_GRID_FRACTIONS = floatArrayOf(0.25f, 0.5f, 0.75f)

@Composable
private fun ToneCurveMiniGraph(
    curvePoints: ImmutableList<Float>,
    modifier: Modifier = Modifier,
) {
    val curvePath = remember { Path() }
    Canvas(
        modifier = modifier
            .background(SonyAlphaPalette.ObsidianBg)
            .border(1.dp, SonyAlphaPalette.HairlineBorder)
            .clipToBounds(),
    ) {
        val strokeWidthPx = 1.75.dp.toPx()
        val pad = 1.dp.toPx() + strokeWidthPx * 0.5f
        val plotLeft = pad
        val plotTop = pad
        val plotW = (size.width - pad * 2f).coerceAtLeast(1f)
        val plotH = (size.height - pad * 2f).coerceAtLeast(1f)
        val gridColor = SonyAlphaPalette.SubtleDivider
        // Subtle 25/50/75% grid + identity diagonal
        TONE_CURVE_GRID_FRACTIONS.forEach { frac ->
            val gx = plotLeft + plotW * frac
            val gy = plotTop + plotH * frac
            drawLine(gridColor, Offset(gx, plotTop), Offset(gx, plotTop + plotH), strokeWidth = 1f)
            drawLine(gridColor, Offset(plotLeft, gy), Offset(plotLeft + plotW, gy), strokeWidth = 1f)
        }
        drawLine(
            color = SonyAlphaPalette.TextMuted.copy(alpha = 0.35f),
            start = Offset(plotLeft, plotTop + plotH),
            end = Offset(plotLeft + plotW, plotTop),
            strokeWidth = 1f,
        )
        if (curvePoints.size < 2) return@Canvas
        curvePath.rewind()
        val lastIdx = (curvePoints.size - 1).coerceAtLeast(1)
        for (idx in curvePoints.indices) {
            val y = curvePoints[idx]
            val px = plotLeft + plotW * (idx.toFloat() / lastIdx)
            val py = plotTop + plotH * (1f - y.coerceIn(0f, 1f))
            if (idx == 0) curvePath.moveTo(px, py) else curvePath.lineTo(px, py)
        }
        drawPath(
            path = curvePath,
            color = SonyAlphaPalette.AlphaOrange,
            style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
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
        for (i in colors.indices) {
            drawRect(
                color = colors[i],
                topLeft = Offset(x, 0f),
                size = Size(cellWidth.coerceAtLeast(0f), size.height),
            )
            x += cellWidth + gapPx
        }
    }
}
