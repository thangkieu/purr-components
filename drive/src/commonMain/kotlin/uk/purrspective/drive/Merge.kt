package uk.purrspective.drive

import org.json.JSONArray
import org.json.JSONObject

/**
 * The rules for joining what two devices know. Every item has an id that is the same on every device and the time it
 * last changed, and every deletion is remembered with its time. Merging is the same in any order and any number of
 * times, so devices that have seen each other's files always agree.
 */
object Merge {
    /** Deletions by the item's id. The later one counts. */
    fun gone(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> = join(a, b) { x, y -> maxOf(x, y) }

    /**
     * One kind of item, by id. The later change wins, and a deletion wins over any change made before it. [gone] is
     * the deletions of both devices, already joined. The text of an item settles two changes in the same millisecond,
     * so every device makes the same choice: [T] has to be a data class, or something else whose text says it all.
     */
    fun <T> items(a: Map<String, T>, b: Map<String, T>, gone: Map<String, Long>, changedAt: (T) -> Long): Map<String, T> =
        join(a, b) { x, y -> later(x, y, changedAt) }.filter { (id, item) -> gone[id].let { it == null || changedAt(item) > it } }

    /**
     * The time to put on a change: now, but always after what it replaces, even if another device's clock runs ahead.
     * [last] is when the item changed before, and [goneAt] when it was deleted, if it ever was.
     */
    fun stamp(last: Long, goneAt: Long?, now: Long = System.currentTimeMillis()): Long = maxOf(now, last + 1, (goneAt ?: 0) + 1)

    private fun <T> join(a: Map<String, T>, b: Map<String, T>, pick: (T, T) -> T): Map<String, T> =
        a + b.mapValues { (k, v) -> a[k]?.let { pick(it, v) } ?: v }

    private fun <T> later(a: T, b: T, at: (T) -> Long): T = when {
        at(a) != at(b) -> if (at(a) > at(b)) a else b
        else -> if (a.toString() >= b.toString()) a else b
    }
}

/**
 * The text of a sync file: each kind of item as a list, and the deletions. [app] and [format] say what wrote it.
 * Raise [format] only when older versions of the app must not read the file any more.
 */
class SyncText(private val app: String, private val format: Int = 1) {
    /** What a file holds. */
    class Content internal constructor(private val root: JSONObject) {
        /** Throws when a kind that every version has written is missing. [optional] is for one that came later. */
        fun items(kind: String, optional: Boolean = false): List<JSONObject> =
            (if (optional) root.optJSONArray(kind) else root.getJSONArray(kind))?.objects().orEmpty()

        val gone: Map<String, Long> get() = root.getJSONArray("gone").objects().associate { it.getString("uid") to it.getLong("at") }
    }

    /** Put the items in a fixed order, such as by id, so the same data gives the same text. */
    fun write(kinds: List<Pair<String, List<JSONObject>>>, gone: Map<String, Long>): String {
        val root = JSONObject().put("app", app).put("kind", KIND).put("format", format)
        kinds.forEach { (kind, items) -> root.put(kind, JSONArray().apply { items.forEach { put(it) } }) }
        return root.put("gone", JSONArray().apply { gone.toSortedMap().forEach { (id, at) -> put(JSONObject().put("uid", id).put("at", at)) } }).toString()
    }

    /** [make] turns the content into what the app uses. If it throws or gives null, the file is damaged. */
    fun <S : Any> read(text: String, make: (Content) -> S?): SyncRead<S> = runCatching {
        val root = JSONObject(text)
        when {
            root.optString("app") != app || root.optString("kind") != KIND -> SyncRead.Damaged
            root.getInt("format") > format -> SyncRead.Newer
            else -> make(Content(root))?.let { SyncRead.Good(it) } ?: SyncRead.Damaged
        }
    }.getOrDefault(SyncRead.Damaged)

    private companion object {
        const val KIND = "sync"
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
