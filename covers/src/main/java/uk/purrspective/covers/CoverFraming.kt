package uk.purrspective.covers

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * How tall the homepage cover is, by the same rule as in the owner's other apps: 29% of the screen,
 * or 32% with a card on it. Very small and very large screens count as 500 and 900 dp.
 */
fun homeCoverHeight(screenHeightDp: Int, hasCard: Boolean): Dp =
    (screenHeightDp.coerceIn(500, 900) * (if (hasCard) 0.32f else 0.29f)).dp

internal data class CoverCrop(val scaleX: Float, val scaleY: Float, val left: Float, val top: Float)

/**
 * How to stretch and shift a picture that fills a [width] x [height] view so it keeps its own
 * [aspectRatio], covers the view, and shows the part that [cover] asks for.
 */
internal fun coverCrop(width: Float, height: Float, aspectRatio: Float, cover: HomeCover): CoverCrop {
    val pictureWidth = maxOf(width, height * aspectRatio) * cover.zoom
    val pictureHeight = pictureWidth / aspectRatio
    return CoverCrop(
        scaleX = pictureWidth / width,
        scaleY = pictureHeight / height,
        left = (width - pictureWidth) * (1f + cover.alignX) / 2f,
        top = (height - pictureHeight) * (1f + cover.alignY) / 2f
    )
}

/** Moves a cover inside a [width] x [height] view by a drag and a pinch, never showing an edge. */
internal fun dragCover(
    cover: HomeCover,
    width: Float,
    height: Float,
    aspectRatio: Float,
    panX: Float,
    panY: Float,
    zoomBy: Float
): HomeCover {
    val zoom = HomeCovers.safeZoom(cover.zoom * zoomBy)
    val grown = zoom / cover.zoom
    val before = coverCrop(width, height, aspectRatio, cover)

    /** Where the picture ends up along one side, with what was in the middle staying there. */
    fun align(view: Float, picture: Float, start: Float, pan: Float, old: Float): Float {
        val slack = view - picture * grown
        // Nothing is cut off along this side, so there is nothing to move.
        if (abs(slack) < 0.5f) return old
        val moved = view / 2f - (view / 2f - start) * grown + pan
        return HomeCovers.safeAlign(moved / slack * 2f - 1f)
    }
    return cover.copy(
        alignX = align(width, before.scaleX * width, before.left, panX, cover.alignX),
        alignY = align(height, before.scaleY * height, before.top, panY, cover.alignY),
        zoom = zoom
    )
}
