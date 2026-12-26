package uk.purrspective.covers

import androidx.annotation.StringRes
import java.util.Calendar
import java.util.TimeZone

/**
 * One homepage cover. Its picture is the photo with the same id; a video cover has a video next to it
 * too. [alignX] and [alignY] (-1 to 1) say which part shows when the picture is cropped, and [zoom]
 * (1 to 4) how far it is zoomed in beyond just filling its space.
 */
data class HomeCover(
    val id: String,
    val alignX: Float = 0f,
    val alignY: Float = 0f,
    val zoom: Float = 1f
)

/** What a tap on the homepage cover does. */
enum class CoverTap(@StringRes val label: Int) {
    NEXT(R.string.covers_tap_next),
    COVERS(R.string.covers_title),
    NOTHING(R.string.covers_tap_nothing);

    companion object {
        fun fromRaw(raw: String?): CoverTap = entries.firstOrNull { it.name == raw } ?: NEXT
    }
}

/** How every homepage cover looks and behaves. [dim] is 0 to 0.7 and [blur] 0 to 1. */
data class HomeCoverStyle(
    val dim: Float = 0f,
    val blur: Float = 0f,
    val matchColours: Boolean = true,
    val tap: CoverTap = CoverTap.NEXT
) {
    /** The same style with anything out of range, such as from a damaged backup, put right. */
    fun safe(): HomeCoverStyle = copy(
        dim = if (dim.isFinite()) dim.coerceIn(0f, MAX_DIM) else 0f,
        blur = if (blur.isFinite()) blur.coerceIn(0f, 1f) else 0f
    )

    companion object {
        const val MAX_DIM = 0.7f
    }
}

/** When the homepage moves on to your next cover by itself. Only matters with two or more covers. */
enum class CoverChange(@StringRes val label: Int) {
    OFF(R.string.covers_change_off),
    OPEN(R.string.covers_change_open),
    HOUR(R.string.covers_change_hour),
    DAY(R.string.covers_change_day);

    companion object {
        fun fromRaw(raw: String?): CoverChange = entries.firstOrNull { it.name == raw } ?: DAY
    }
}

object HomeCovers {
    const val MAX = 12
    const val MAX_ZOOM = 4f

    /** Where a new cover starts: a little above the middle, where faces usually are. */
    const val START_ALIGN_Y = -0.4f

    fun encode(covers: List<HomeCover>): String =
        covers.joinToString(";") { "${it.id},${it.alignX},${it.alignY},${it.zoom}" }

    fun decode(raw: String): List<HomeCover> = raw.split(";").mapNotNull { part ->
        val fields = part.split(",")
        // Covers saved before there was zoom have three fields.
        if (fields.size !in 3..4 || fields[0].isBlank()) return@mapNotNull null
        HomeCover(
            id = fields[0],
            alignX = safeAlign(fields[1].toFloatOrNull()),
            alignY = safeAlign(fields[2].toFloatOrNull()),
            zoom = safeZoom(fields.getOrNull(3)?.toFloatOrNull())
        )
    }.distinctBy { it.id }

    fun safeAlign(value: Float?): Float = if (value != null && value.isFinite()) value.coerceIn(-1f, 1f) else 0f

    fun safeZoom(value: Float?): Float =
        if (value != null && value.isFinite()) value.coerceIn(1f, MAX_ZOOM) else 1f

    /** The covers with [id] moved to [toIndex], or unchanged if there is nothing to move. */
    fun moved(covers: List<HomeCover>, id: String, toIndex: Int): List<HomeCover> {
        val from = covers.indexOfFirst { it.id == id }
        if (from < 0) return covers
        val to = toIndex.coerceIn(0, covers.lastIndex)
        return covers.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** The cover after [currentId], going back to the first after the last. */
    fun next(covers: List<HomeCover>, currentId: String?): HomeCover? =
        if (covers.isEmpty()) null else covers[(covers.indexOfFirst { it.id == currentId } + 1) % covers.size]

    /** Whether it's time for the next cover. [opened] is true when the app has just been opened. */
    fun isDue(
        mode: CoverChange,
        changedAtMs: Long,
        nowMs: Long,
        opened: Boolean,
        zone: TimeZone = TimeZone.getDefault()
    ): Boolean = when (mode) {
        CoverChange.OFF -> false
        CoverChange.OPEN -> opened
        CoverChange.HOUR -> nowMs - changedAtMs >= 60 * 60 * 1000L || nowMs < changedAtMs
        CoverChange.DAY -> day(changedAtMs, zone) != day(nowMs, zone)
    }

    private fun day(atMs: Long, zone: TimeZone): Pair<Int, Int> {
        val calendar = Calendar.getInstance(zone).apply { timeInMillis = atMs }
        return calendar.get(Calendar.YEAR) to calendar.get(Calendar.DAY_OF_YEAR)
    }
}
