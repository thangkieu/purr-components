package uk.purrspective.covers

import android.content.Context
import java.io.File

/** Where the pictures and videos of covers are. An app can have its own, or use [AppCoverFiles]. */
interface CoverFiles {
    /** The picture of a cover, or the still of a cover video. */
    fun still(id: String): File

    /** The video of a cover. It exists only for a cover video. */
    fun video(id: String): File

    /** Deletes the files of a cover that is no longer used. */
    fun delete(id: String)
}

/**
 * Keeps covers in the app's private storage, outside Android's own app backup: that stops working for
 * the whole app above 25 MB. Include them in the app's own backup instead.
 */
class AppCoverFiles(context: Context) : CoverFiles {
    private val stills = File(context.noBackupFilesDir, "cover_stills").apply { mkdirs() }
    private val videos = File(context.noBackupFilesDir, "cover_videos").apply { mkdirs() }

    override fun still(id: String) = File(stills, "$id.jpg")

    override fun video(id: String) = File(videos, "$id$VIDEO_SUFFIX")

    /** The video file with this name, such as one from a backup. */
    fun videoNamed(name: String) = File(videos, File(name).name)

    override fun delete(id: String) {
        still(id).delete()
        video(id).delete()
    }

    /**
     * Deletes the files of covers that are not in [keep], left behind if the app closed before a
     * removal was final. Recent files stay, as something may still be about to use them.
     */
    fun deleteLeftovers(keep: Set<String>, nowMs: Long = System.currentTimeMillis()) {
        listOf(stills, videos).flatMap { it.listFiles().orEmpty().toList() }
            .filter { idOf(it.name) !in keep }
            .filter { nowMs - it.lastModified() > 60 * 60 * 1000L }
            .forEach { it.delete() }
    }

    companion object {
        const val VIDEO_SUFFIX = ".cover.mp4"

        /** The id of the cover that a file belongs to. */
        fun idOf(fileName: String) = fileName.removeSuffix(VIDEO_SUFFIX).removeSuffix(".jpg")
    }
}
