package uk.purrspective.covers

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Place a cover: drag to move it, pinch to zoom. The preview has the shape of the real one, [viewAspect]. */
@Composable
fun PlaceCoverDialog(
    cover: HomeCover,
    still: ImageBitmap,
    style: HomeCoverStyle,
    viewAspect: Float,
    onDismiss: () -> Unit,
    onSave: (HomeCover) -> Unit
) {
    var draft by remember(cover) { mutableStateOf(cover) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.OpenWith,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(stringResource(R.string.covers_adjust_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.covers_adjust_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val description = stringResource(R.string.covers_adjust_title)
                CoverPreview(
                    still = still,
                    cover = draft,
                    style = style,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(viewAspect)
                        .clip(RoundedCornerShape(14.dp))
                        .semantics { contentDescription = description }
                        .pointerInput(cover, still) {
                            val aspectRatio = still.width.toFloat() / still.height
                            detectTransformGestures { _, pan, zoom, _ ->
                                draft = dragCover(
                                    cover = draft,
                                    width = size.width.toFloat(),
                                    height = size.height.toFloat(),
                                    aspectRatio = aspectRatio,
                                    panX = pan.x,
                                    panY = pan.y,
                                    zoomBy = zoom
                                )
                            }
                        }
                        .testTag("banner_position_preview")
                )
            }
        },
        confirmButton = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = { draft = HomeCover(cover.id, alignY = HomeCovers.START_ALIGN_Y) },
                    modifier = Modifier.testTag("banner_position_reset_button")
                ) {
                    Text(stringResource(R.string.covers_adjust_reset))
                }
                Button(
                    onClick = { onSave(draft) },
                    modifier = Modifier.testTag("banner_position_save_button")
                ) {
                    Text(stringResource(R.string.covers_adjust_save))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("banner_position_cancel_button")
            ) {
                Text(stringResource(R.string.covers_cancel))
            }
        }
    )
}

/** A small picture of how a cover looks with [style]. [scale] is its width next to that of the real cover. */
@Composable
fun CoverPreview(still: ImageBitmap, cover: HomeCover, style: HomeCoverStyle, modifier: Modifier = Modifier, scale: Float = 0.75f) {
    Box(modifier) {
        CoverStill(still, cover, Modifier.fillMaxSize().coverBlur(style.blur, scale))
        Box(
            Modifier
                .fillMaxSize()
                .background(shadeOf(MaterialTheme.colorScheme.primary).copy(alpha = style.dim))
        )
    }
}
