package uk.purrspective.covers

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Every homepage cover, the one on show, and the settings that go with them. */
data class CoverState(
    val covers: List<HomeCover> = emptyList(),
    val showing: HomeCover? = null,
    val change: CoverChange = CoverChange.DAY,
    val style: HomeCoverStyle = HomeCoverStyle()
)

/** A cover that was just removed, with where it was, so it can be put back. */
data class RemovedHomeCover(val cover: HomeCover, val index: Int, val wasShowing: Boolean)

/**
 * Keeps the covers in the app's own settings [store], in keys that start with "home_cover" or
 * "home_banner". It only knows the covers' ids: their files are the job of [CoverFiles].
 */
class CoverStore(private val store: DataStore<Preferences>) {

    val state: Flow<CoverState> = store.data.map(::read)

    /** The covers in [prefs], for an app that reads all its settings in one go. */
    fun read(prefs: Preferences): CoverState = CoverState(
        covers = coversIn(prefs),
        showing = currentCover(prefs),
        change = CoverChange.fromRaw(prefs[KEY_CHANGE]),
        style = styleIn(prefs)
    )

    /** Makes this the only cover, or removes them all when null. */
    suspend fun setOnly(id: String?) {
        store.edit { prefs ->
            val covers = if (id.isNullOrBlank()) emptyList() else listOf(HomeCover(id))
            prefs.setCovers(covers, covers.firstOrNull()?.id)
        }
    }

    /** Saves which part of a cover you see. */
    suspend fun place(placed: HomeCover) {
        val safe = HomeCover(
            id = placed.id,
            alignX = HomeCovers.safeAlign(placed.alignX),
            alignY = HomeCovers.safeAlign(placed.alignY),
            zoom = HomeCovers.safeZoom(placed.zoom)
        )
        store.edit { prefs ->
            prefs.setCovers(coversIn(prefs).map { if (it.id == safe.id) safe else it }, currentCover(prefs)?.id)
        }
    }

    /** Moves a cover to another place in the order they take turns in. */
    suspend fun move(id: String, toIndex: Int) {
        store.edit { prefs ->
            prefs.setCovers(HomeCovers.moved(coversIn(prefs), id, toIndex), currentCover(prefs)?.id)
        }
    }

    /** Changes how covers look and what a tap does. */
    suspend fun updateStyle(change: (HomeCoverStyle) -> HomeCoverStyle) {
        store.edit { prefs -> prefs.setStyle(change(styleIn(prefs)).safe()) }
    }

    /** Adds covers and shows the first of them. */
    suspend fun add(ids: List<String>, nowMs: Long) {
        if (ids.isEmpty()) return
        store.edit { prefs ->
            prefs.setCovers(coversIn(prefs) + ids.map { HomeCover(it, alignY = HomeCovers.START_ALIGN_Y) }, ids.first())
            prefs[KEY_CHANGED_AT] = nowMs
        }
    }

    suspend fun show(id: String, nowMs: Long) {
        store.edit { prefs ->
            val covers = coversIn(prefs)
            if (covers.none { it.id == id }) return@edit
            prefs.setCovers(covers, id)
            prefs[KEY_CHANGED_AT] = nowMs
        }
    }

    suspend fun showNext(nowMs: Long) {
        store.edit { prefs -> prefs.moveToNext(nowMs) }
    }

    /** Moves on to the next cover when it's time to. */
    suspend fun changeIfDue(nowMs: Long, opened: Boolean) {
        fun isDue(prefs: Preferences) = coversIn(prefs).size > 1 && HomeCovers.isDue(
            mode = CoverChange.fromRaw(prefs[KEY_CHANGE]),
            changedAtMs = prefs[KEY_CHANGED_AT] ?: 0L,
            nowMs = nowMs,
            opened = opened
        )
        // This runs every minute, so it only opens a write when there is something to change.
        if (!isDue(store.data.first())) return
        store.edit { prefs -> if (isDue(prefs)) prefs.moveToNext(nowMs) }
    }

    /**
     * Removes one cover. If it was on show, the one after it takes its place. Returns what [putBack]
     * needs to undo it, or null if there was no such cover.
     */
    suspend fun remove(id: String): RemovedHomeCover? {
        var removed: RemovedHomeCover? = null
        store.edit { prefs ->
            val old = coversIn(prefs)
            val showing = currentCover(prefs)?.id
            removed = old.firstOrNull { it.id == id }
                ?.let { RemovedHomeCover(it, index = old.indexOf(it), wasShowing = showing == id) }
            val nextId = if (showing == id) HomeCovers.next(old, id)?.id else showing
            prefs.setCovers(old.filter { it.id != id }, nextId)
        }
        return removed
    }

    suspend fun putBack(removed: RemovedHomeCover) {
        store.edit { prefs ->
            val covers = coversIn(prefs).toMutableList()
            if (covers.any { it.id == removed.cover.id }) return@edit
            covers.add(removed.index.coerceIn(0, covers.size), removed.cover)
            prefs.setCovers(covers, if (removed.wasShowing) removed.cover.id else currentCover(prefs)?.id)
        }
    }

    suspend fun setChange(mode: CoverChange, nowMs: Long) {
        store.edit { prefs ->
            prefs[KEY_CHANGE] = mode.name
            prefs[KEY_CHANGED_AT] = nowMs
        }
    }

    /** Brings back the covers of a backup. Any others on this phone stay, unless [replace] is set. */
    suspend fun restore(
        restored: List<HomeCover>,
        replace: Boolean,
        showingId: String?,
        mode: CoverChange?,
        style: HomeCoverStyle?,
        nowMs: Long
    ) {
        if (restored.isEmpty() && !replace) return
        store.edit { prefs ->
            val ids = restored.map { it.id }.toSet()
            val others = if (replace) emptyList() else coversIn(prefs).filter { it.id !in ids }
            prefs.setCovers(restored + others, showingId)
            if (mode != null) prefs[KEY_CHANGE] = mode.name
            if (style != null) prefs.setStyle(style.safe())
            prefs[KEY_CHANGED_AT] = nowMs
        }
    }

    private fun coversIn(prefs: Preferences): List<HomeCover> =
        prefs[KEY_COVERS]?.let(HomeCovers::decode)
            // Earlier versions kept a single cover in keys of its own.
            ?: prefs[KEY_SHOWING_ID]?.takeIf { it.isNotBlank() }?.let { id ->
                listOf(
                    HomeCover(id, HomeCovers.safeAlign(prefs[KEY_OLD_ALIGN_X]), HomeCovers.safeAlign(prefs[KEY_OLD_ALIGN_Y]))
                )
            }
            ?: emptyList()

    private fun currentCover(prefs: Preferences): HomeCover? {
        val covers = coversIn(prefs)
        return covers.firstOrNull { it.id == prefs[KEY_SHOWING_ID] } ?: covers.firstOrNull()
    }

    private fun MutablePreferences.setCovers(covers: List<HomeCover>, showingId: String?) {
        this[KEY_COVERS] = HomeCovers.encode(covers)
        val showing = covers.firstOrNull { it.id == showingId } ?: covers.firstOrNull()
        if (showing == null) remove(KEY_SHOWING_ID) else this[KEY_SHOWING_ID] = showing.id
        remove(KEY_OLD_ALIGN_X)
        remove(KEY_OLD_ALIGN_Y)
    }

    private fun styleIn(prefs: Preferences) = HomeCoverStyle(
        dim = prefs[KEY_DIM] ?: 0f,
        blur = prefs[KEY_BLUR] ?: 0f,
        matchColours = prefs[KEY_MATCH_COLOURS] ?: true,
        tap = CoverTap.fromRaw(prefs[KEY_TAP])
    ).safe()

    private fun MutablePreferences.setStyle(style: HomeCoverStyle) {
        this[KEY_DIM] = style.dim
        this[KEY_BLUR] = style.blur
        this[KEY_MATCH_COLOURS] = style.matchColours
        this[KEY_TAP] = style.tap.name
    }

    private fun MutablePreferences.moveToNext(nowMs: Long) {
        val covers = coversIn(this)
        val next = HomeCovers.next(covers, currentCover(this)?.id) ?: return
        setCovers(covers, next.id)
        this[KEY_CHANGED_AT] = nowMs
    }

    // Purr Journal already has covers saved under these names, so they must stay as they are.
    private companion object {
        val KEY_SHOWING_ID = stringPreferencesKey("home_banner_media_id")
        val KEY_COVERS = stringPreferencesKey("home_covers")
        val KEY_CHANGE = stringPreferencesKey("home_cover_change")
        val KEY_CHANGED_AT = longPreferencesKey("home_cover_changed_at")
        val KEY_DIM = floatPreferencesKey("home_cover_dim")
        val KEY_BLUR = floatPreferencesKey("home_cover_blur")
        val KEY_MATCH_COLOURS = booleanPreferencesKey("home_cover_match_colours")
        val KEY_TAP = stringPreferencesKey("home_cover_tap")
        val KEY_OLD_ALIGN_X = floatPreferencesKey("home_banner_align_x")
        val KEY_OLD_ALIGN_Y = floatPreferencesKey("home_banner_align_y")
    }
}
