package uk.purrspective.covers

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Blur needs Android 12 or newer. */
val canBlurCover: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Softens a cover by [blur] (0 to 1), and less so in a preview drawn at a smaller [scale]. */
fun Modifier.coverBlur(blur: Float, scale: Float = 1f): Modifier =
    if (blur > 0.01f && canBlurCover) this.blur((36f * blur * scale).dp) else this

/**
 * A cover whose picture has been read, so it never slides in empty, with what the app takes from it:
 * a colour, and how strong the shade behind words on it has to be. [still] is null if it can't be read.
 */
class LoadedCover(
    val cover: HomeCover,
    val still: ImageBitmap?,
    val video: File?,
    val seed: Int?,
    val shade: Float,
    /** The shape of the space it shows in, as width divided by height. */
    val viewAspect: Float
)

/** Reads [cover], keeping the one before it until this one is ready. [viewAspect] is the shape it shows in. */
@Composable
fun rememberLoadedCover(
    cover: HomeCover?,
    files: CoverFiles,
    viewAspect: Float
): LoadedCover? {
    val loaded by produceState<LoadedCover?>(null, cover, viewAspect) {
        val before = value
        value = if (cover == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val same = before?.takeIf { it.cover.id == cover.id }
                val still = if (same != null) {
                    same.still
                } else {
                    runCatching { BitmapFactory.decodeFile(files.still(cover.id).path) }
                        .getOrNull()?.asImageBitmap()
                }
                val pixels = still?.let { runCatching { shownPixels(it, cover, viewAspect) }.getOrNull() }
                LoadedCover(
                    cover = cover,
                    still = still,
                    video = files.video(cover.id).takeIf { it.exists() },
                    seed = pixels?.let(::seedFromPixels),
                    shade = pixels?.let(::shadeNeeded) ?: MIN_PHOTO_SHADE,
                    viewAspect = viewAspect
                )
            }
        }
    }
    return loaded
}

/** A 26 by 26 copy of the part of the picture you see. */
private fun shownPixels(still: ImageBitmap, cover: HomeCover, viewAspect: Float): IntArray {
    val size = 26
    val source = still.asAndroidBitmap()
    val crop = coverCrop(viewAspect, 1f, source.width.toFloat() / source.height, cover)
    val width = (source.width / crop.scaleX).roundToInt().coerceIn(1, source.width)
    val height = (source.height / crop.scaleY).roundToInt().coerceIn(1, source.height)
    val left = (-crop.left / viewAspect * width).roundToInt().coerceIn(0, source.width - width)
    val top = (-crop.top * height).roundToInt().coerceIn(0, source.height - height)
    var small = Bitmap.createBitmap(source, left, top, width, height)
    // Halving on the way down averages the pixels, so a sharp photo isn't judged by a few of them.
    while (small.width > size * 2 && small.height > size * 2) {
        small = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
    }
    small = Bitmap.createScaledBitmap(small, size, size, true)
    return IntArray(size * size).also { small.getPixels(it, 0, size, 0, 0, size, size) }
}

/** The still picture of a cover, filling its space with the part and zoom that [cover] asks for. */
@Composable
fun CoverStill(still: ImageBitmap, cover: HomeCover, modifier: Modifier = Modifier) {
    Canvas(modifier.clipToBounds()) {
        if (size.minDimension <= 0f) return@Canvas
        val crop = coverCrop(size.width, size.height, still.width.toFloat() / still.height, cover)
        drawImage(
            image = still,
            dstOffset = IntOffset(crop.left.roundToInt(), crop.top.roundToInt()),
            // Rounded up, so a thin line never shows along an edge.
            dstSize = IntSize(ceil(crop.scaleX * size.width).toInt() + 1, ceil(crop.scaleY * size.height).toInt() + 1),
            filterQuality = FilterQuality.Medium
        )
    }
}

/**
 * The homepage cover. A new one slides in when [slide] says you asked for it with a tap, and otherwise
 * fades in quietly. A video plays only while [play] is true, and once it has settled in place.
 */
@Composable
fun HomeCoverPicture(
    shown: LoadedCover,
    play: Boolean,
    animate: Boolean,
    slide: () -> Boolean,
    modifier: Modifier = Modifier
) {
    // Counts the changes, so a cover that comes back mid-slide arrives like a new one instead of
    // from wherever it was. Each one also goes above those before it.
    val turns = remember { CoverTurns(shown.cover.id) }
    val turn = turns.turnFor(shown.cover.id)
    AnimatedContent(
        targetState = shown to turn,
        transitionSpec = {
            when {
                !animate -> ContentTransform(fadeIn(tween(0)), fadeOut(tween(0)), turn.toFloat())
                slide() -> coverSlide(turn.toFloat())
                else -> coverFade(turn.toFloat())
            }
        },
        contentKey = { it.second },
        label = "home_cover",
        modifier = modifier
    ) { (current, _) ->
        Box(Modifier.fillMaxSize()) {
            if (current.still != null) {
                val description = stringResource(
                    if (current.video != null) R.string.covers_cd_video else R.string.covers_cd_photo
                )
                CoverStill(
                    still = current.still,
                    cover = current.cover,
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics {
                            role = Role.Image
                            contentDescription = description
                        }
                )
            }
            if (current.video != null && current.still != null) {
                val settled = transition.currentState == EnterExitState.Visible &&
                    transition.targetState == EnterExitState.Visible
                val player = remember(current.video) { CoverVideoPlayer(current.video) }
                CoverVideoLayer(
                    player = player,
                    aspectRatio = current.still.width.toFloat() / current.still.height,
                    cover = current.cover,
                    play = play && settled,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

private class CoverTurns(private var id: String) {
    private var turn = 0

    fun turnFor(newId: String): Int {
        if (newId != id) {
            id = newId
            turn++
        }
        return turn
    }
}

private const val COVER_SLIDE_MS = 450
private const val COVER_FADE_MS = 700

/** The new cover slides in from the right over the old one, which moves away more slowly underneath. */
private fun coverSlide(layer: Float) = ContentTransform(
    targetContentEnter = slideInHorizontally(tween(COVER_SLIDE_MS, easing = FastOutSlowInEasing)) { it },
    // It stays a little longer than the slide, so quick taps never show a gap.
    initialContentExit = slideOutHorizontally(tween(COVER_SLIDE_MS, easing = FastOutSlowInEasing)) { -it / 3 } +
        fadeOut(tween(1, delayMillis = COVER_SLIDE_MS + 150)),
    targetContentZIndex = layer
)

/** The new cover fades in over the old one, which stays put until it is covered. */
private fun coverFade(layer: Float) = ContentTransform(
    targetContentEnter = fadeIn(tween(COVER_FADE_MS)),
    initialContentExit = fadeOut(tween(1, delayMillis = COVER_FADE_MS)),
    targetContentZIndex = layer
)
