package uk.purrspective.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Keeps [DriveState] in a small file, for an app that has no place for it yet. Make only one for a file. */
class FileDriveStore(private val file: File) : DriveStore {
    private val oneAtATime = Mutex()
    private val now by lazy { MutableStateFlow(load()) }

    /** For the settings screen. The first use reads the file. */
    val state: StateFlow<DriveState> get() = now.asStateFlow()

    override suspend fun read(): DriveState = withContext(Dispatchers.IO) { now.value }

    override suspend fun update(change: (DriveState) -> DriveState): DriveState = withContext(Dispatchers.IO) {
        oneAtATime.withLock { change(now.value).also { save(it); now.value = it } }
    }

    private fun load(): DriveState = runCatching {
        val o = JSONObject(file.readText())
        DriveState(
            connected = o.getBoolean("connected"),
            email = o.textOrNull("email"),
            weekly = o.getBoolean("weekly"),
            savedAt = o.getLong("savedAt"),
            copies = o.getInt("copies"),
            misses = o.getInt("misses"),
            sync = o.getBoolean("sync"),
            syncedAt = o.getLong("syncedAt"),
            problem = o.textOrNull("problem"),
        )
    }.getOrDefault(DriveState())

    private fun save(s: DriveState) = file.replaceText(
        JSONObject().put("connected", s.connected).put("email", s.email ?: JSONObject.NULL).put("weekly", s.weekly)
            .put("savedAt", s.savedAt).put("copies", s.copies).put("misses", s.misses)
            .put("sync", s.sync).put("syncedAt", s.syncedAt).put("problem", s.problem ?: JSONObject.NULL).toString(),
    )
}

internal fun JSONObject.textOrNull(key: String): String? = if (isNull(key)) null else getString(key)

/** Writes beside the file first, so a crash halfway leaves the old one. */
internal fun File.replaceText(text: String) {
    parentFile?.mkdirs()
    val part = File("$path.part")
    part.writeText(text)
    check(part.renameTo(this)) { "Couldn't save $name" }
}
