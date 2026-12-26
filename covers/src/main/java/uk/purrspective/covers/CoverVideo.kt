package uk.purrspective.covers

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import java.io.File

/**
 * Plays one cover video, silent and looping. It holds the phone's video decoder only while the cover
 * is on screen: [update] with active false lets go of it, and the next start carries on from the
 * same moment.
 */
class CoverVideoPlayer(private val file: File) {
    /** True once the video's own picture is on screen; until then the still shows through. */
    var isShowing by mutableStateOf(false)
        private set

    val isOpen: Boolean get() = player != null
    val isPlaying: Boolean get() = prepared && player?.isPlaying == true

    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var failed = false
    private var positionMs = 0
    private var active = false
    private var play = false

    fun update(active: Boolean, play: Boolean) {
        this.active = active
        this.play = play
        // Coming back to the app is a fresh chance for a video that couldn't play.
        if (!active) failed = false
        sync()
    }

    fun attach(texture: SurfaceTexture) {
        surface = Surface(texture)
        sync()
    }

    fun detach() {
        close()
        surface?.release()
        surface = null
    }

    private fun sync() {
        if (!active || failed || surface == null) return close()
        val current = player
        when {
            current == null -> if (play) open()
            !prepared || current.isPlaying == play -> Unit
            play -> current.start()
            else -> current.pause()
        }
    }

    private fun open() {
        val opened = MediaPlayer()
        player = opened
        try {
            opened.setDataSource(file.path)
            opened.setSurface(surface)
            opened.setVolume(0f, 0f)
            opened.isLooping = true
            opened.setOnPreparedListener {
                prepared = true
                if (positionMs > 0) it.seekTo(positionMs)
                sync()
            }
            opened.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) isShowing = true
                false
            }
            opened.setOnErrorListener { _, what, extra ->
                fail("$what, $extra")
                true
            }
            opened.prepareAsync()
        } catch (e: Exception) {
            fail(e.toString())
        }
    }

    private fun fail(reason: String) {
        Log.w("CoverVideoPlayer", "Couldn't play the cover video: $reason")
        failed = true
        positionMs = 0
        close()
    }

    private fun close() {
        isShowing = false
        val closing = player ?: return
        if (prepared && !failed) positionMs = closing.currentPosition
        player = null
        prepared = false
        closing.release()
    }
}

/**
 * The moving part of a cover video. Draw its still underneath: this stays invisible until the video
 * has a picture, and never plays with animations turned off or Battery Saver on.
 */
@Composable
fun CoverVideoLayer(
    player: CoverVideoPlayer,
    aspectRatio: Float,
    cover: HomeCover,
    play: Boolean,
    modifier: Modifier = Modifier
) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val allowed = !rememberAnimationsDisabled() && !rememberPowerSaveMode()
    val active = allowed && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val playing = play && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    LaunchedEffect(player, active, playing) { player.update(active, playing) }
    AndroidView(
        factory = { CoverVideoTexture(it, player) },
        update = { it.place(aspectRatio, cover) },
        onRelease = { player.detach() },
        modifier = modifier.graphicsLayer { alpha = if (player.isShowing) 1f else 0f }
    )
}

/** Shows the video's frames cropped and aligned the way the still picture is. */
class CoverVideoTexture(context: Context, val player: CoverVideoPlayer) : TextureView(context) {
    private var aspectRatio = 0f
    private var cover = HomeCover("")

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) =
                player.attach(texture)

            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                player.detach()
                return true
            }
        }
    }

    fun place(aspectRatio: Float, cover: HomeCover) {
        this.aspectRatio = aspectRatio
        this.cover = cover
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    private fun fit() {
        if (width == 0 || height == 0 || aspectRatio <= 0f) return
        val crop = coverCrop(width.toFloat(), height.toFloat(), aspectRatio, cover)
        // Without this the video is stretched to the view's own shape.
        setTransform(
            Matrix().apply {
                setScale(crop.scaleX, crop.scaleY)
                postTranslate(crop.left, crop.top)
            }
        )
    }
}

/** Shown while a picked video is being made ready. */
@Composable
fun CoverVideoProgressDialog(progress: Float, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.covers_video_preparing_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.covers_video_preparing_body, CoverVideoImporter.MAX_SECONDS))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.covers_cancel)) }
        },
        modifier = Modifier.testTag("cover_video_progress_dialog")
    )
}

/** True while the phone's Battery Saver is on. */
@Composable
private fun rememberPowerSaveMode(): Boolean {
    val context = LocalContext.current
    val power = remember(context) { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    var saving by remember { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                saving = power.isPowerSaveMode
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return saving
}

/** True when the phone's "Remove animations" setting is on. */
@Composable
internal fun rememberAnimationsDisabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            !ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }
    }
}
