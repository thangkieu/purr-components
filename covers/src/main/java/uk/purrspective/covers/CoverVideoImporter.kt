package uk.purrspective.covers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import kotlin.math.min
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Turns a picked video into a homepage cover: a small, silent copy of at most [MAX_SECONDS], plus a
 * still picture. The still is saved where a cover photo would be, so everything that works with
 * cover photos keeps working, and it shows whenever the video can't play.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object CoverVideoImporter {
    const val MAX_SECONDS = 30
    private const val TAG = "CoverVideoImporter"
    private const val SHORT_SIDE_PX = 720
    private const val FRAME_RATE = 30f
    private const val BITRATE = 4_000_000

    fun isVideo(context: Context, uri: Uri): Boolean =
        context.contentResolver.getType(uri)?.startsWith("video/") == true

    /** Writes [video] and [still], and returns true if the video was longer than [MAX_SECONDS]. */
    suspend fun import(
        context: Context,
        uri: Uri,
        video: File,
        still: File,
        onProgress: (Float) -> Unit
    ): Boolean {
        // Work in side files, so failing or cancelling halfway leaves nothing behind.
        val newVideo = File(context.cacheDir, "${video.name}.new")
        val newStill = File(context.cacheDir, "${still.name}.new")
        try {
            val source = withContext(Dispatchers.IO) { readFacts(context, uri) }
            val trim = source.durationMs > MAX_SECONDS * 1000L + 500L
            shrink(context, uri, source, trim, newVideo, onProgress)
            withContext(Dispatchers.IO) {
                val picture = checkNotNull(brightestFrame(newVideo)) { "No picture in the video" }
                newStill.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                picture.recycle()
                video.parentFile?.mkdirs()
                still.parentFile?.mkdirs()
                val kept = newVideo.renameTo(video) && newStill.renameTo(still)
                if (!kept) {
                    video.delete()
                    still.delete()
                    error("Couldn't save the video")
                }
            }
            return trim
        } finally {
            newVideo.delete()
            newStill.delete()
        }
    }

    private class Facts(val durationMs: Long, val shortSide: Int)

    private fun readFacts(context: Context, uri: Uri): Facts =
        withRetriever({ setDataSource(context, uri) }) { retriever ->
            fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
            Facts(
                durationMs = number(MediaMetadataRetriever.METADATA_KEY_DURATION),
                shortSide = min(
                    number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
                    number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ).toInt()
            )
        }

    /** Saves the small silent copy to [target]. Throws when the phone can't convert the video. */
    private suspend fun shrink(
        context: Context,
        uri: Uri,
        source: Facts,
        trim: Boolean,
        target: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.Main) {
        coroutineScope {
            val item = MediaItem.Builder().setUri(uri).apply {
                if (trim) {
                    setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setEndPositionMs(MAX_SECONDS * 1000L)
                            .build()
                    )
                }
            }.build()
            val effects = buildList<Effect> {
                add(FrameDropEffect.createDefaultFrameDropEffect(FRAME_RATE))
                // Never larger than it was.
                if (source.shortSide > SHORT_SIDE_PX) {
                    add(Presentation.createForShortSide(SHORT_SIDE_PX))
                }
            }
            val edited = EditedMediaItem.Builder(item)
                .setRemoveAudio(true)
                .setEffects(Effects(emptyList(), effects))
                .build()
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(edited).build()).apply {
                // HDR videos look washed out in a normal window, so they become normal ones.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                }
            }.build()

            val done = CompletableDeferred<Unit>()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(
                            VideoEncoderSettings.Builder().setBitrate(BITRATE).build()
                        )
                        .build()
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        done.complete(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        Log.w(TAG, "Couldn't convert the video", exportException)
                        done.completeExceptionally(exportException)
                    }
                })
                .build()
            val progressTicks = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(200)
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(holder.progress / 100f)
                    }
                }
            }
            try {
                transformer.start(composition, target.path)
                done.await()
            } finally {
                progressTicks.cancel()
                if (!done.isCompleted) transformer.cancel()
            }
        }
    }

    /** One of the brighter moments, because videos often open on a dark or black frame. */
    private fun brightestFrame(video: File): Bitmap? =
        withRetriever({ setDataSource(video.path) }) { retriever ->
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            var best: Bitmap? = null
            var bestLight = -1f
            for (i in 0 until 5) {
                val frame = retriever.getFrameAtTime(
                    durationMs * 1000L * i / 5,
                    MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: continue
                val light = brightness(frame)
                if (light > bestLight) {
                    best?.recycle()
                    best = frame
                    bestLight = light
                } else {
                    frame.recycle()
                }
            }
            best
        }

    private fun brightness(frame: Bitmap): Float {
        val size = 16
        val pixels = IntArray(size * size)
        Bitmap.createScaledBitmap(frame, size, size, true).getPixels(pixels, 0, size, 0, 0, size, size)
        return pixels.map { (0.2126f * Color.red(it) + 0.7152f * Color.green(it) + 0.0722f * Color.blue(it)) / 255f }
            .average()
            .toFloat()
    }

    private inline fun <T> withRetriever(
        open: MediaMetadataRetriever.() -> Unit,
        read: (MediaMetadataRetriever) -> T
    ): T {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.open()
            return read(retriever)
        } finally {
            retriever.release()
        }
    }
}
