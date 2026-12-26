package uk.purrspective.covers

import android.content.Context
import android.net.Uri
import android.util.Log
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the covers screen can ask for. [CoverController] does all of it. */
interface CoverActions {
    /** Adds picked photos and videos, and shows the first of them. */
    fun add(uris: List<Uri>)
    fun show(id: String)
    fun move(id: String, toIndex: Int)
    fun place(placed: HomeCover)
    fun remove(id: String)
    fun setChange(mode: CoverChange)
    fun updateStyle(change: (HomeCoverStyle) -> HomeCoverStyle)
}

/**
 * Runs an app's covers. Keep one in the app's main view model, with that view model's [scope].
 *
 * @param onMessage shows a short message, such as "Cover added".
 * @param onChanged is called after covers are added, moved, placed or removed, for an app that backs up.
 * @param idPrefix what the id of every new cover starts with.
 */
class CoverController(
    context: Context,
    private val scope: CoroutineScope,
    private val store: CoverStore,
    private val files: CoverFiles,
    private val onMessage: (String) -> Unit,
    private val onChanged: () -> Unit = {},
    private val idPrefix: String = "cover_"
) : CoverActions {
    private val context = context.applicationContext
    private val _removed = MutableStateFlow<RemovedHomeCover?>(null)

    /** The cover you can still get back with Undo. */
    val removed: StateFlow<RemovedHomeCover?> = _removed.asStateFlow()

    private val _videoProgress = MutableStateFlow<Float?>(null)

    /** How far a picked video is from ready (0 to 1), or null when none is being prepared. */
    val videoProgress: StateFlow<Float?> = _videoProgress.asStateFlow()

    private var importJob: Job? = null
    private var watchJob: Job? = null
    private var leftAppAtMs: Long? = null

    /** Call when the app comes on screen: moves on to the next cover when it's time, until [onAppHidden]. */
    fun onAppShown() {
        if (watchJob?.isActive == true) return
        // A short trip away, such as to the photo picker or turning the phone, doesn't count as opening the app again.
        val opened = leftAppAtMs.let { it == null || System.currentTimeMillis() - it > 30_000L }
        watchJob = scope.launch {
            store.changeIfDue(System.currentTimeMillis(), opened)
            while (true) {
                delay(60_000L)
                store.changeIfDue(System.currentTimeMillis(), opened = false)
            }
        }
    }

    fun onAppHidden() {
        watchJob?.cancel()
        leftAppAtMs = System.currentTimeMillis()
    }

    override fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        importJob?.cancel()
        importJob = scope.launch {
            val room = HomeCovers.MAX - store.state.first().covers.size
            if (room <= 0) {
                onMessage(context.getString(R.string.covers_full, HomeCovers.MAX))
                return@launch
            }
            val tried = mutableListOf<String>()
            val added = mutableListOf<String>()
            var trimmed = false
            var saved = false
            try {
                uris.take(room).forEach { uri ->
                    val id = idPrefix + UUID.randomUUID().toString().replace("-", "").take(16)
                    tried += id
                    if (CoverVideoImporter.isVideo(context, uri)) {
                        _videoProgress.value = 0f
                        try {
                            val wasLong = CoverVideoImporter.import(context, uri, files.video(id), files.still(id)) {
                                _videoProgress.value = it
                            }
                            if (wasLong) trimmed = true
                            added += id
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("CoverController", "Couldn't use a picked cover video", e)
                        }
                    } else {
                        _videoProgress.value = null
                        if (CoverPhotoImporter.import(context, uri, files.still(id))) added += id
                    }
                }
                ensureActive()
                // The files are in place, so a late tap on Cancel must not leave them half set up.
                withContext(NonCancellable) {
                    store.add(added, System.currentTimeMillis())
                    saved = true
                    (tried - added.toSet()).forEach(files::delete)
                    if (added.isNotEmpty()) onChanged()
                }
                onMessage(
                    when {
                        uris.size > room -> context.getString(R.string.covers_some_left_out, HomeCovers.MAX)
                        added.isEmpty() -> context.getString(R.string.covers_none_opened)
                        added.size < tried.size -> context.getString(R.string.covers_some_not_opened)
                        trimmed -> context.getString(R.string.covers_video_trimmed, CoverVideoImporter.MAX_SECONDS)
                        else -> context.resources.getQuantityString(R.plurals.covers_added, added.size, added.size)
                    }
                )
            } finally {
                if (!saved) tried.forEach(files::delete)
                _videoProgress.value = null
            }
        }
    }

    fun cancelAdding() {
        importJob?.cancel()
    }

    override fun show(id: String) {
        scope.launch { store.show(id, System.currentTimeMillis()) }
    }

    fun showNext() {
        scope.launch { store.showNext(System.currentTimeMillis()) }
    }

    override fun setChange(mode: CoverChange) {
        scope.launch { store.setChange(mode, System.currentTimeMillis()) }
    }

    override fun updateStyle(change: (HomeCoverStyle) -> HomeCoverStyle) {
        scope.launch { store.updateStyle(change) }
    }

    override fun place(placed: HomeCover) {
        scope.launch {
            store.place(placed)
            onChanged()
        }
    }

    override fun move(id: String, toIndex: Int) {
        scope.launch {
            store.move(id, toIndex)
            onChanged()
        }
    }

    override fun remove(id: String) {
        scope.launch {
            val removed = store.remove(id) ?: return@launch
            val before = _removed.value
            _removed.value = removed
            // Only the latest removal can be undone.
            before?.let { deleteIfStillRemoved(it) }
            onChanged()
        }
    }

    fun undoRemove(removed: RemovedHomeCover) {
        if (!_removed.compareAndSet(removed, null)) return
        scope.launch {
            store.putBack(removed)
            onChanged()
        }
    }

    /** Call once Undo has gone. Until then the cover's files are kept. */
    fun finishRemove(removed: RemovedHomeCover) {
        if (!_removed.compareAndSet(removed, null)) return
        scope.launch { deleteIfStillRemoved(removed) }
    }

    private suspend fun deleteIfStillRemoved(removed: RemovedHomeCover) {
        // Restoring a backup can have brought it back in the meantime.
        val inUse = store.state.first().covers.any { it.id == removed.cover.id }
        if (!inUse) withContext(Dispatchers.IO) { files.delete(removed.cover.id) }
    }
}
