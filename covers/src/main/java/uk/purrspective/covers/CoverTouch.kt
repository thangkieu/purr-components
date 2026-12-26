package uk.purrspective.covers

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

/**
 * Tapping and holding the homepage cover. With no [onTap] only holding does something. For TalkBack,
 * [onNext] is there as an action of its own, whatever a tap does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.coverTouch(
    tapLabel: String,
    onTap: (() -> Unit)?,
    holdLabel: String,
    onHold: () -> Unit,
    nextLabel: String,
    onNext: (() -> Unit)?
): Modifier {
    val latestOnHold by rememberUpdatedState(onHold)
    val touch = if (onTap != null) {
        combinedClickable(
            onClickLabel = tapLabel,
            onClick = onTap,
            onLongClickLabel = holdLabel,
            onLongClick = onHold
        )
    } else {
        pointerInput(Unit) { detectTapGestures(onLongPress = { latestOnHold() }) }
            .semantics(mergeDescendants = true) {
                onLongClick(holdLabel) {
                    latestOnHold()
                    true
                }
            }
    }
    return touch.semantics {
        if (onNext != null) {
            customActions = listOf(
                CustomAccessibilityAction(nextLabel) {
                    onNext()
                    true
                }
            )
        }
    }
}
