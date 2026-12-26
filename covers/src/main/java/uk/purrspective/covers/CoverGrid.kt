package uk.purrspective.covers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import java.io.File

private const val COLUMNS = 3
private val TILE_GAP = 10.dp

/** The tile under [point] in a grid [width] pixels wide with [count] tiles, or -1 if there is none. */
internal fun tileAt(point: Offset, width: Float, gap: Float, count: Int): Int {
    val step = (width + gap) / COLUMNS
    if (point.x < 0f || point.y < 0f || point.x >= width) return -1
    val index = (point.y / step).toInt() * COLUMNS + (point.x / step).toInt()
    return if (index < count) index else -1
}

/** Every cover, with a tile to add more. Hold a cover and drag it to change the order. */
@Composable
fun CoverGrid(
    covers: List<HomeCover>,
    showingId: String?,
    files: CoverFiles,
    onAdd: () -> Unit,
    onShow: (String) -> Unit,
    onMove: (String, Int) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val latestOnMove by rememberUpdatedState(onMove)
    // The order while a cover is being dragged, and until the new order has been saved.
    var order by remember(covers) { mutableStateOf(covers) }
    var dragged by remember(covers) { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }

    Column(
        verticalArrangement = Arrangement.spacedBy(TILE_GAP),
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(covers) {
                val gap = TILE_GAP.toPx()
                fun stop() {
                    dragged = null
                    order = covers
                }
                detectDragGesturesAfterLongPress(
                    onDragStart = { start ->
                        val index = tileAt(start, size.width.toFloat(), gap, covers.size)
                        if (index >= 0 && covers.size > 1) {
                            finger = start
                            dragged = covers[index].id
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDragCancel = ::stop,
                    onDragEnd = {
                        val id = dragged
                        val to = order.indexOfFirst { it.id == id }
                        dragged = null
                        if (id != null && covers.getOrNull(to)?.id != id) latestOnMove(id, to) else stop()
                    },
                    onDrag = { change, _ ->
                        val id = dragged
                        if (id != null) {
                            change.consume()
                            finger = change.position
                            val over = tileAt(finger, size.width.toFloat(), gap, covers.size)
                            if (over >= 0 && order[over].id != id) order = HomeCovers.moved(order, id, over)
                        }
                    }
                )
            }
    ) {
        val tiles: List<HomeCover?> = if (order.size < HomeCovers.MAX) order + null else order
        val moveEarlier = stringResource(R.string.covers_move_earlier)
        val moveLater = stringResource(R.string.covers_move_later)
        tiles.chunked(COLUMNS).forEachIndexed { row, rowTiles ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
                modifier = Modifier.zIndex(if (rowTiles.any { it != null && it.id == dragged }) 1f else 0f)
            ) {
                rowTiles.forEachIndexed { column, cover ->
                    if (cover == null) {
                        AddCoverTile(onAdd, Modifier.weight(1f))
                    } else {
                        val index = row * COLUMNS + column
                        val isDragged = cover.id == dragged
                        val actions = buildList {
                            if (index > 0) {
                                add(CustomAccessibilityAction(moveEarlier) { onMove(cover.id, index - 1); true })
                            }
                            if (index < order.lastIndex) {
                                add(CustomAccessibilityAction(moveLater) { onMove(cover.id, index + 1); true })
                            }
                        }
                        CoverTile(
                            still = files.still(cover.id),
                            isVideo = remember(cover.id) { files.video(cover.id).exists() },
                            number = index + 1,
                            isShowing = cover.id == showingId,
                            actions = actions,
                            onClick = { onShow(cover.id) },
                            modifier = Modifier
                                .weight(1f)
                                .zIndex(if (isDragged) 1f else 0f)
                                .graphicsLayer {
                                    if (isDragged) {
                                        // The picture stays under the finger while the others make room.
                                        val step = size.width + TILE_GAP.toPx()
                                        translationX = finger.x - (column * step + size.width / 2f)
                                        translationY = finger.y - (row * step + size.height / 2f)
                                        scaleX = 1.06f
                                        scaleY = 1.06f
                                        shadowElevation = 8.dp.toPx()
                                        shape = RoundedCornerShape(18.dp)
                                    }
                                }
                        )
                    }
                }
                repeat(COLUMNS - rowTiles.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun AddCoverTile(onClick: () -> Unit, modifier: Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .testTag("home_cover_add")
    ) {
        Icon(
            Icons.Rounded.AddPhotoAlternate,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Text(
            stringResource(R.string.covers_add_tile),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun CoverTile(
    still: File,
    isVideo: Boolean,
    number: Int,
    isShowing: Boolean,
    actions: List<CustomAccessibilityAction>,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val ring = if (isShowing) {
        Modifier
            .border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp))
            .padding(5.dp)
    } else {
        Modifier
    }
    val description = stringResource(if (isVideo) R.string.covers_cd_video_tile else R.string.covers_cd_photo_tile, number)
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .then(ring)
            .clip(RoundedCornerShape(if (isShowing) 13.dp else 18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick)
            .semantics {
                selected = isShowing
                customActions = actions
                contentDescription = description
            }
            .testTag("home_cover_tile_$number")
    ) {
        AsyncImage(
            model = still,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        if (isVideo) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    .padding(3.dp)
            )
        }
    }
}
