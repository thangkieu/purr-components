package uk.purrspective.covers

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

// Colours taken from a photo.

/** A colour from lightness (0 to 1), strength (0 to about 0.3) and hue in degrees, even to the eye across hues. */
fun oklch(lightness: Float, chroma: Float, hue: Float): Color {
    val angle = hue * PI.toFloat() / 180f
    return Color(lightness, chroma * cos(angle), chroma * sin(angle), 1f, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
}

/** Its hue in degrees, and how strong it is. */
fun Color.hueAndChroma(): Pair<Float, Float> {
    val lab = convert(ColorSpaces.Oklab)
    val hue = (atan2(lab.blue, lab.green) * 180f / PI.toFloat() + 360f) % 360f
    return hue to hypot(lab.green, lab.blue)
}

/** Nearly black with a hint of the accent's hue, for the shade behind words on a photo. */
fun shadeOf(accent: Color): Color = oklch(0.15f, 0.022f, accent.hueAndChroma().first)

/** The app colour a photo asks for: its strongest hue, or a quiet grey when the photo has hardly any colour. */
fun seedFromPixels(pixels: IntArray): Int {
    if (pixels.isEmpty()) return oklch(0.5f, 0.02f, 250f).toArgb()
    val bins = FloatArray(24)
    var total = 0f
    for (pixel in pixels) {
        val (hue, chroma) = Color(pixel).hueAndChroma()
        total += chroma
        bins[(hue / 15f).toInt() % 24] += chroma.pow(1.5f)
    }
    val best = bins.indices.maxBy { bins[it] + 0.6f * (bins[(it + 1) % 24] + bins[(it + 23) % 24]) }
    val chroma = if (total / pixels.size < 0.012f) 0.02f else 0.11f
    return oklch(0.5f, chroma, best * 15f + 7f).toArgb()
}

const val MIN_PHOTO_SHADE = 0.5f
const val MAX_PHOTO_SHADE = 0.9f

/** How strong the shade behind white words has to be so they read on the photo's brightest part. */
fun shadeNeeded(pixels: IntArray): Float {
    fun linear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    fun luminance(pixel: Int, shade: Float): Float {
        val left = 1f - shade
        return 0.2126f * linear(((pixel shr 16) and 0xFF) / 255f * left + 0.04f * shade) +
            0.7152f * linear(((pixel shr 8) and 0xFF) / 255f * left + 0.07f * shade) +
            0.0722f * linear((pixel and 0xFF) / 255f * left + 0.09f * shade)
    }
    if (pixels.isEmpty()) return MIN_PHOTO_SHADE
    // The brightest 2% is left out, so one tiny sparkle doesn't darken the whole photo.
    val bright = pixels.sortedByDescending { luminance(it, 0f) }[(pixels.size * 0.02f).toInt()]
    var shade = MIN_PHOTO_SHADE
    while (shade < MAX_PHOTO_SHADE && luminance(bright, shade) > 0.115f) shade += 0.01f
    return shade.coerceAtMost(MAX_PHOTO_SHADE)
}
