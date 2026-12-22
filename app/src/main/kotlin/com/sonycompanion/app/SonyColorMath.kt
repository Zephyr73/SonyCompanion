package com.sonycompanion.app

import com.sonycompanion.core.model.CreativeLookBase
import com.sonycompanion.core.model.CreativeLookPreset
import com.sonycompanion.core.model.PictureProfileColorMode
import com.sonycompanion.core.model.PictureProfileGamma
import com.sonycompanion.core.model.PictureProfileKneeMode
import com.sonycompanion.core.model.PictureProfileKneeSensitivity
import com.sonycompanion.core.model.PictureProfileParameters
import com.sonycompanion.core.model.WhiteBalanceMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure color-science math engine operating in linear light and Björn Ottosson's OKLCH space.
 * Zero Compose dependencies so it runs identically in JVM unit tests and on device.
 */
internal object SonyColorMath {

    private const val REF_CCT_KELVIN = 5500f
    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f
    private const val RAD_TO_DEG = (180.0 / PI).toFloat()
    private const val DEG_TO_RAD = (PI / 180.0).toFloat()

    // Approximate OKLCH hue centers for Sony's 6-axis Color Depth controls
    private const val HUE_RED = 29f
    private const val HUE_YELLOW = 100f
    private const val HUE_GREEN = 142f
    private const val HUE_CYAN = 195f
    private const val HUE_BLUE = 264f
    private const val HUE_MAGENTA = 328f
    private val REF_WHITE_POINT_LINEAR: FloatArray = kelvinToLinearRgb(REF_CCT_KELVIN)
    private val IDENTITY_GAINS: FloatArray = floatArrayOf(1f, 1f, 1f)

    fun srgbToLinear(c: Float): Float {
        val v = c.coerceIn(0f, 1f)
        return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    fun linearToSrgb(c: Float): Float {
        val v = c.coerceIn(0f, 1f)
        return if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
    }

    fun linearLuma(r: Float, g: Float, b: Float): Float = LUMA_R * r + LUMA_G * g + LUMA_B * b

    fun linearRgbToOklab(r: Float, g: Float, b: Float): FloatArray {
        val l = (0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b).coerceAtLeast(0f)
        val m = (0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b).coerceAtLeast(0f)
        val s = (0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b).coerceAtLeast(0f)

        val lC = cbrt(l.toDouble()).toFloat()
        val mC = cbrt(m.toDouble()).toFloat()
        val sC = cbrt(s.toDouble()).toFloat()

        return floatArrayOf(
            0.2104542553f * lC + 0.7936177850f * mC - 0.0040720468f * sC,
            1.9779984951f * lC - 2.4285922050f * mC + 0.4505937099f * sC,
            0.0259040371f * lC + 0.7827717662f * mC - 0.8086757660f * sC,
        )
    }

    fun oklabToLinearRgb(labL: Float, labA: Float, labB: Float): FloatArray {
        val lC = labL + 0.3963377774f * labA + 0.2158037573f * labB
        val mC = labL - 0.1055613458f * labA - 0.0638541728f * labB
        val sC = labL - 0.0894841775f * labA - 1.2914855480f * labB

        val l = lC * lC * lC
        val m = mC * mC * mC
        val s = sC * sC * sC

        return floatArrayOf(
            (+4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s).coerceIn(0f, 1f),
            (-1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s).coerceIn(0f, 1f),
            (-0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s).coerceIn(0f, 1f),
        )
    }

    fun oklabToOklch(lab: FloatArray): FloatArray {
        val c = sqrt(lab[1] * lab[1] + lab[2] * lab[2])
        val hDeg = (atan2(lab[2], lab[1]) * RAD_TO_DEG + 360f) % 360f
        return floatArrayOf(lab[0], c, hDeg)
    }

    fun oklchToOklab(l: Float, c: Float, hDeg: Float): FloatArray {
        val rad = hDeg * DEG_TO_RAD
        return floatArrayOf(l, c * cos(rad), c * sin(rad))
    }

    /**
     * Smooth Planckian correlated color temperature approximation returning linear sRGB white point.
     */
    fun kelvinToLinearRgb(kelvin: Float): FloatArray {
        val t = (kelvin.coerceIn(2000f, 12000f)) / 100f
        val rSrgb = if (t <= 66f) {
            1f
        } else {
            (329.698727446 * (t - 60f).toDouble().pow(-0.1332047592) / 255.0).toFloat().coerceIn(0f, 1f)
        }
        val gSrgb = if (t <= 66f) {
            ((99.4708025861 * ln(t.toDouble()) - 161.1195681661) / 255.0).toFloat().coerceIn(0f, 1f)
        } else {
            ((288.1221695283 * (t - 60f).toDouble().pow(-0.0755148492)) / 255.0).toFloat().coerceIn(0f, 1f)
        }
        val bSrgb = when {
            t >= 66f -> 1f
            t <= 19f -> 0f
            else -> ((138.5177312231 * ln((t - 10f).toDouble()) - 305.0447927307) / 255.0).toFloat().coerceIn(0f, 1f)
        }
        return floatArrayOf(srgbToLinear(rSrgb), srgbToLinear(gSrgb), srgbToLinear(bSrgb))
    }

    /**
     * Precomputes the 3-channel linear-light White Balance gain triplet once per preset
     * so multi-swatch palette simulation avoids repeating Planckian `ln`/`pow`/`exp` math per swatch.
     */
    fun computeWhiteBalanceGains(
        wbMode: WhiteBalanceMode,
        kelvin: Int,
        abShift: Double,
        gmShift: Double,
    ): FloatArray {
        if (wbMode == WhiteBalanceMode.KEEP_CAMERA) return IDENTITY_GAINS
        val targetCct = when (wbMode) {
            WhiteBalanceMode.KELVIN -> kelvin.toFloat()
            WhiteBalanceMode.DAYLIGHT, WhiteBalanceMode.AWB -> REF_CCT_KELVIN
            WhiteBalanceMode.CLOUDY -> 6100f
            WhiteBalanceMode.SHADE -> 7200f
            WhiteBalanceMode.INCANDESCENT -> 3200f
            WhiteBalanceMode.FLUORESCENT -> 4300f
            WhiteBalanceMode.KEEP_CAMERA -> REF_CCT_KELVIN
        }

        val targetWp = if (targetCct == REF_CCT_KELVIN) {
            REF_WHITE_POINT_LINEAR
        } else {
            kelvinToLinearRgb(targetCct)
        }
        var gainR = REF_WHITE_POINT_LINEAR[0] / targetWp[0].coerceAtLeast(1e-3f)
        var gainG = REF_WHITE_POINT_LINEAR[1] / targetWp[1].coerceAtLeast(1e-3f)
        var gainB = REF_WHITE_POINT_LINEAR[2] / targetWp[2].coerceAtLeast(1e-3f)

        // Normalize CCT gain by mid-gray luminance so WB doesn't shift exposure dramatically
        val cctLuma = linearLuma(gainR, gainG, gainB).coerceAtLeast(1e-3f)
        gainR /= cctLuma
        gainG /= cctLuma
        gainB /= cctLuma

        // Fine A-B (+ = Amber/warm, - = Blue/cool) and G-M (- = Green, + = Magenta matching 0xD210)
        val abK = (abShift.toFloat() / 7f) * 0.34f
        val gmK = (gmShift.toFloat() / 7f) * 0.28f
        if (abK != 0f || gmK != 0f) {
            gainR *= exp(abK + gmK * 0.42f)
            gainG *= exp(-gmK)
            gainB *= exp(-abK + gmK * 0.42f)
        }

        return floatArrayOf(gainR, gainG, gainB)
    }

    fun applyWhiteBalanceGains(rgb: FloatArray, gains: FloatArray): FloatArray {
        if (gains === IDENTITY_GAINS) return rgb
        return floatArrayOf(
            (rgb[0] * gains[0]).coerceIn(0f, 1.5f),
            (rgb[1] * gains[1]).coerceIn(0f, 1.5f),
            (rgb[2] * gains[2]).coerceIn(0f, 1.5f),
        )
    }

    /**
     * Applies multiplicative linear-light White Balance gain so highlights warm/cool accurately
     * while pure black remains strictly neutral.
     */
    fun applyWhiteBalanceLinear(
        rgb: FloatArray,
        wbMode: WhiteBalanceMode,
        kelvin: Int,
        abShift: Double,
        gmShift: Double,
    ): FloatArray {
        if (wbMode == WhiteBalanceMode.KEEP_CAMERA) return rgb
        return applyWhiteBalanceGains(rgb, computeWhiteBalanceGains(wbMode, kelvin, abShift, gmShift))
    }

    /**
     * Evaluates the full Sony Picture Profile tone curve from scene-referred linear luminance `[0..1]`
     * to display-encoded output `[0..1]`.
     */
    fun evaluateProfileToneCurve(linearY: Float, params: PictureProfileParameters): Float {
        var y = evaluatePpOetf(linearY.coerceIn(0f, 1f), params.gamma)

        // Knee highlight compression (0xD0E4..0xD0E8)
        val applyManualKnee = params.kneeMode == PictureProfileKneeMode.MANUAL && params.kneeManualSlope < 5
        val applyAutoKnee = params.kneeMode == PictureProfileKneeMode.AUTO && !params.gamma.disablesAutoKnee
        if (applyManualKnee) {
            val pointNorm = (params.kneeManualPoint / 10000f).coerceIn(0.65f, 1.0f)
            // Slope -5 compresses strongly (~0.20), 0 moderate (~0.55), +5 bypasses (1.0)
            val slopeRatio = ((params.kneeManualSlope + 5f) / 10f).coerceIn(0f, 1f)
            val compression = 0.20f + slopeRatio * 0.80f
            y = applyKneeRoll(y, pointNorm, compression)
        } else if (applyAutoKnee) {
            val maxPoint = (params.kneeAutoMaxPoint / 10000f).coerceIn(0.85f, 1.0f)
            val sensStrength = when (params.kneeAutoSensitivity) {
                PictureProfileKneeSensitivity.HIGH -> 0.55f
                PictureProfileKneeSensitivity.MID -> 0.72f
                PictureProfileKneeSensitivity.LOW -> 0.86f
            }
            y = applyKneeRoll(y, (maxPoint - 0.14f).coerceAtLeast(0.68f), sensStrength)
        }

        // Black Gamma shadow shaping (ignored on HLG gammas per Sony camera lock)
        if (!params.gamma.isHlg && params.blackGammaLevel != 0) {
            val rangeCeiling = when (params.blackGammaRange) {
                com.sonycompanion.core.model.PictureProfileBlackGammaRange.NARROW -> 0.26f
                com.sonycompanion.core.model.PictureProfileBlackGammaRange.MIDDLE -> 0.46f
                com.sonycompanion.core.model.PictureProfileBlackGammaRange.WIDE -> 0.68f
            }
            val weight = if (y < rangeCeiling) {
                val u = 1f - (y / rangeCeiling)
                u * u * (3f - 2f * u) * (y / 0.08f).coerceIn(0.15f, 1f)
            } else {
                0f
            }
            y = (y + (params.blackGammaLevel / 7f) * 0.14f * weight).coerceIn(0f, 1f)
        }

        // Black Level pedestal shift (0xD0E0: -15..+15), tapering smoothly toward peak white
        if (params.blackLevel != 0) {
            val taper = (1f - y).coerceIn(0f, 1f).pow(1.6f)
            y = (y + (params.blackLevel / 15f) * 0.12f * taper).coerceIn(0f, 1f)
        }

        return y.coerceIn(0f, 1f)
    }

    private fun evaluatePpOetf(linearY: Float, gamma: PictureProfileGamma): Float {
        return when (gamma) {
            PictureProfileGamma.SLOG3 -> {
                if (linearY >= 0.01125f) {
                    ((420.0 + log10((linearY + 0.01) / 0.19) * 261.5) / 1023.0).toFloat()
                } else {
                    ((linearY * (171.2102946929 - 95.0) / 0.01125 + 95.0) / 1023.0).toFloat()
                }.coerceIn(0f, 1f)
            }
            PictureProfileGamma.SLOG2 -> {
                val v = (linearY * 0.9f).coerceAtLeast(0f)
                ((432.0 + 247.0 * log10(v + 0.037584) - 247.0 * log10(0.037584)) / 1023.0 + 0.035)
                    .toFloat().coerceIn(0f, 1f)
            }
            PictureProfileGamma.HLG,
            PictureProfileGamma.HLG1,
            PictureProfileGamma.HLG2,
            PictureProfileGamma.HLG3,
            -> evaluateHlgOetf(linearY, gamma)
            PictureProfileGamma.CINE1 -> applySCurve(linearToSrgb(linearY), contrast = -0.10f, hlRoll = 0.10f, toeLift = 0.03f)
            PictureProfileGamma.CINE2 -> applySCurve(linearToSrgb(linearY), contrast = -0.14f, hlRoll = 0.14f, toeLift = 0.04f)
            PictureProfileGamma.CINE3 -> applySCurve(linearToSrgb(linearY), contrast = 0.06f, hlRoll = 0.08f, toeLift = 0.0f)
            PictureProfileGamma.CINE4 -> applySCurve(linearToSrgb(linearY), contrast = 0.14f, hlRoll = 0.06f, toeLift = -0.02f)
            PictureProfileGamma.S_CINETONE -> applySCurve(linearToSrgb(linearY), contrast = -0.04f, hlRoll = 0.12f, toeLift = 0.02f)
            PictureProfileGamma.ITU709 -> linearToSrgb(linearY)
            PictureProfileGamma.ITU709_800 -> applySCurve(linearToSrgb(linearY), contrast = -0.18f, hlRoll = 0.18f, toeLift = 0.05f)
            PictureProfileGamma.STILL -> applySCurve(linearToSrgb(linearY), contrast = 0.16f, hlRoll = 0.0f, toeLift = -0.02f)
            PictureProfileGamma.MOVIE -> applySCurve(linearToSrgb(linearY), contrast = 0.04f, hlRoll = 0.04f, toeLift = 0.0f)
        }
    }

    private fun evaluateHlgOetf(linearY: Float, gamma: PictureProfileGamma): Float {
        val drScale = when (gamma) {
            PictureProfileGamma.HLG1 -> 0.80f
            PictureProfileGamma.HLG2 -> 0.92f
            PictureProfileGamma.HLG3 -> 1.00f
            else -> 0.88f
        }
        val y = (linearY * drScale).coerceIn(0f, 1f)
        val a = 0.17883277f
        val b = 1f - 4f * a
        val c = 0.5f - a * ln(4f * a)
        return if (y <= 1f / 12f) {
            sqrt(3f * y)
        } else {
            a * ln(12f * y - b) + c
        }.coerceIn(0f, 1f)
    }

    private fun applyKneeRoll(y: Float, point: Float, compression: Float): Float {
        if (y <= point) return y
        val excess = y - point
        val head = (1f - point).coerceAtLeast(1e-3f)
        // Smooth asymptotic shoulder above knee point
        val compressed = excess * compression
        val rolled = (compressed / (1f + compressed / (head * 1.15f))).coerceAtLeast(0f)
        return (point + rolled).coerceIn(0f, 1f)
    }

    private fun applySCurve(v: Float, contrast: Float, hlRoll: Float, toeLift: Float): Float {
        val x = v.coerceIn(0f, 1f)
        var out = ((x - 0.5f) * (1f + contrast) + 0.5f).coerceIn(0f, 1f)
        val hlWeight = ((out - 0.55f) / 0.45f).coerceIn(0f, 1f)
        val shWeight = ((0.45f - out) / 0.45f).coerceIn(0f, 1f)
        out -= hlRoll * hlWeight * hlWeight
        out += toeLift * shWeight * shWeight
        return out.coerceIn(0f, 1f)
    }

    /**
     * Evaluates a Creative Look tone curve from linear luminance `[0..1]` to display code `[0..1]`.
     */
    fun evaluateLookToneCurve(
        linearY: Float,
        preset: CreativeLookPreset,
        baseContrast: Float,
        baseFade: Float,
        highlightLift: Float,
        shadowLift: Float,
    ): Float {
        val x = linearToSrgb(linearY.coerceIn(0f, 1f))
        val totalContrast = (baseContrast + (preset.contrast / 9f) * 0.42f + (preset.clarity / 9f) * 0.10f)
            .coerceIn(-0.55f, 0.72f)
        val gamma = (1f - totalContrast * 0.35f).coerceIn(0.60f, 1.45f)
        var out = ((x - 0.5f) * (1f + totalContrast) + 0.5f).coerceIn(0f, 1f).pow(gamma)

        val hlWeight = ((out - 0.50f) / 0.50f).coerceIn(0f, 1f).pow(1.4f)
        out += ((preset.highlights / 9f) * 0.18f + highlightLift) * hlWeight

        val shWeight = ((0.50f - out) / 0.50f).coerceIn(0f, 1f).pow(1.4f)
        out += ((preset.shadows / 9f) * 0.20f + shadowLift) * shWeight

        val fadeFloor = ((preset.fade / 9f) * 0.20f + baseFade).coerceIn(0f, 0.35f)
        out = fadeFloor + out * (1f - fadeFloor)
        return out.coerceIn(0f, 1f)
    }

    /**
     * Applies Sony Creative Look base matrix nuances in OKLCH space.
     */
    fun applyBaseLookOklch(lch: FloatArray, baseLook: CreativeLookBase): FloatArray {
        var l = lch[0]
        var c = lch[1]
        var h = lch[2]

        when (baseLook) {
            CreativeLookBase.ST -> Unit
            CreativeLookBase.PT -> {
                c *= 1.04f
                h = shiftHueNear(h, 52f, 2f)
            }
            CreativeLookBase.NT -> c *= 0.80f
            CreativeLookBase.VV -> c *= 1.28f
            CreativeLookBase.VV2 -> {
                c *= 1.34f
                l = (l + 0.02f).coerceIn(0f, 1f)
            }
            CreativeLookBase.FL -> {
                c *= 0.88f
                h = shiftHueNear(h, HUE_GREEN, 12f)
                h = shiftHueNear(h, HUE_CYAN, 8f)
                l -= hueWeight(h, HUE_GREEN) * 0.055f
                c *= 1f - hueWeight(h, HUE_YELLOW) * 0.12f
            }
            CreativeLookBase.IN -> {
                c *= 0.70f
                h = shiftHueNear(h, HUE_GREEN, 8f)
            }
            CreativeLookBase.SH -> c *= 0.86f
            CreativeLookBase.BW -> c = 0f
            CreativeLookBase.SE -> {
                c = 0.055f
                h = 68f
            }
        }
        return floatArrayOf(l.coerceIn(0f, 1f), c.coerceIn(0f, 0.45f), (h % 360f + 360f) % 360f)
    }

    /**
     * Applies Sony Picture Profile Color Mode matrix approximation in OKLCH space.
     */
    fun applyColorModeOklch(lch: FloatArray, colorMode: PictureProfileColorMode): FloatArray {
        var l = lch[0]
        var c = lch[1]
        var h = lch[2]

        when (colorMode) {
            PictureProfileColorMode.MOVIE -> Unit
            PictureProfileColorMode.STILL -> c *= 1.12f
            PictureProfileColorMode.S_CINETONE -> {
                c *= 0.94f
                l += hueWeight(h, 52f) * 0.02f // flattering skin lift
                l -= hueWeight(h, HUE_GREEN) * 0.025f
            }
            PictureProfileColorMode.CINEMA -> {
                c *= 0.92f
                h = shiftHueNear(h, HUE_CYAN, 6f)
                l -= hueWeight(h, HUE_BLUE) * 0.03f
            }
            PictureProfileColorMode.PRO -> c *= 0.90f
            PictureProfileColorMode.ITU709_MATRIX -> c *= 1.02f
            PictureProfileColorMode.BW -> c = 0f
            PictureProfileColorMode.SGAMUT3_CINE -> {
                c *= 0.60f
                h = shiftHueNear(h, HUE_GREEN, 5f)
            }
            PictureProfileColorMode.SGAMUT3 -> c *= 0.50f
            PictureProfileColorMode.BT2020 -> c *= 0.82f
            PictureProfileColorMode.REC709 -> c *= 1.0f
        }
        return floatArrayOf(l.coerceIn(0f, 1f), c.coerceIn(0f, 0.45f), (h % 360f + 360f) % 360f)
    }

    /**
     * Applies Sony's 6-channel Color Depth (R, G, B, C, M, Y).
     * Positive values deepen/darken the hue (higher density); negative values lighten it.
     */
    fun applyColorDepth6Axis(lch: FloatArray, params: PictureProfileParameters): FloatArray {
        val h = lch[2]
        val wR = hueWeight(h, HUE_RED)
        val wY = hueWeight(h, HUE_YELLOW)
        val wG = hueWeight(h, HUE_GREEN)
        val wC = hueWeight(h, HUE_CYAN)
        val wB = hueWeight(h, HUE_BLUE)
        val wM = hueWeight(h, HUE_MAGENTA)

        val deltaDepth = (
            wR * params.colorDepthRed +
                wY * params.colorDepthYellow +
                wG * params.colorDepthGreen +
                wC * params.colorDepthCyan +
                wB * params.colorDepthBlue +
                wM * params.colorDepthMagenta
            ) / 7f

        // Gate effect by chroma so neutral blacks/whites/grays stay untouched
        val chromaGate = (lch[1] / 0.08f).coerceIn(0f, 1f)
        val lOut = (lch[0] - deltaDepth * 0.14f * chromaGate).coerceIn(0f, 1f)
        val cOut = (lch[1] * (1f + deltaDepth * 0.18f * chromaGate)).coerceIn(0f, 0.45f)
        return floatArrayOf(lOut, cOut, h)
    }

    private fun hueWeight(hDeg: Float, centerDeg: Float): Float {
        val d = abs(((hDeg - centerDeg + 540f) % 360f) - 180f)
        if (d >= 55f) return 0f
        val v = cos((d / 55f) * (PI / 2.0)).toFloat()
        return v * v
    }

    private fun shiftHueNear(hDeg: Float, centerDeg: Float, amountDeg: Float): Float =
        hDeg + hueWeight(hDeg, centerDeg) * amountDeg
}
