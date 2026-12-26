package uk.purrspective.covers

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Shows how far a picked video is, and Undo after a cover is removed. Put it once at the top of the
 * app, with the [snackbarHostState] of a snackbar host that shows on every screen.
 */
@Composable
fun CoverMessages(controller: CoverController, snackbarHostState: SnackbarHostState) {
    val progress by controller.videoProgress.collectAsStateWithLifecycle()
    progress?.let { CoverVideoProgressDialog(progress = it, onCancel = controller::cancelAdding) }

    val removed by controller.removed.collectAsStateWithLifecycle()
    val message = stringResource(R.string.covers_removed)
    val undo = stringResource(R.string.covers_undo)
    LaunchedEffect(removed) {
        val cover = removed ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(message, actionLabel = undo, duration = SnackbarDuration.Short)
        if (result == SnackbarResult.ActionPerformed) controller.undoRemove(cover) else controller.finishRemove(cover)
    }
}

/** Returns a function that opens the phone's picker for photos and videos. */
@Composable
fun rememberCoverPicker(onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(HomeCovers.MAX),
        onPicked
    )
    return { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
}
