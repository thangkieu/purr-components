package uk.purrspective.drive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/** What came of getting a backup from Drive. */
sealed interface Fetched {
    /** It is in the file, unlocked, and ready for the app to read. */
    data object Ready : Fetched
    /** It needs a passphrase, or another one than was tried. */
    data object Locked : Fetched
    data class Problem(val message: String) : Fetched
}

/**
 * Backup, restore and sync through the person's own Google Drive. Make one for the whole app and keep it: two at once
 * would get in each other's way.
 *
 * Whatever returns a text returns null when it went well, and otherwise what to tell the person.
 */
class PurrDrive(
    val app: DriveApp,
    private val access: DriveAccess,
    private val store: DriveStore,
    /**
     * Holds this device's own name in Drive and what it has read there. It must not end up on another device, so on
     * Android put it in noBackupFilesDir.
     */
    private val memory: File,
    /** A folder for files that are only needed for a moment. */
    private val temp: File,
    /** What the person calls this device, to tell its backups from those of their others. */
    private val deviceName: () -> String,
    private val backups: BackupSource,
    /** Leave it out for an app that only backs up: it then never merges anything. */
    private val sync: SyncSource<*>? = null,
    private val schedule: SyncSchedule? = null,
    /** Leave it out for an app that never locks its files. */
    private val passphrase: Passphrase? = null,
    /**
     * Also saves the weekly backup while the app is closed, as far as [schedule] can. Nobody sees it fail there, so show
     * [DriveState.misses] in Settings.
     */
    private val weeklyWhileClosed: Boolean = false,
    /** This device's name in Drive from before the app had this library. It is asked for once, when [memory] is new. */
    private val earlierDevice: () -> String? = { null },
    /** For tests. */
    private val clock: () -> Long = System::currentTimeMillis,
    /** For tests: what answers instead of Google. */
    open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val client = DriveClient(app, open)
    private val oneAtATime = Mutex()
    private val oneWeekly = Mutex()

    /** Gets a token from Google. [pick] lets the person choose the account. */
    suspend fun authorize(pick: Boolean = false): DriveAuth = access.authorize(pick)

    /** Finishes connecting: remembers the account, saves the first backup, and turns sync on if the app has it. */
    suspend fun connect(token: String): String? = withContext(Dispatchers.IO) {
        try {
            client.folder(token)
            val email = client.email(token)
            store.update { it.copy(connected = true, email = email, weekly = true, misses = 0) }
        } catch (e: Exception) {
            return@withContext problem(e)
        }
        keepSyncing()
        if (sync != null) turnSyncOn(token) else if (backups.isEmpty()) null else backUp(token, automatic = true)
    }

    /**
     * Lets go of Drive on this device. What is in Drive stays there. Google's permission stays too, because taking it
     * back would also stop the person's other devices.
     */
    suspend fun disconnect() = withContext(Dispatchers.IO) {
        schedule?.stop()
        access.disconnect()
        store.update { DriveState() }
        Unit
    }

    // Backup

    suspend fun setWeekly(on: Boolean) {
        if (store.update { it.copy(weekly = on, misses = 0) }.scheduled) schedule?.keepGoing() else schedule?.stop()
    }

    /** Saves a backup now. [automatic] when nobody asked for it. */
    suspend fun backUp(token: String, automatic: Boolean): String? = withContext(Dispatchers.IO) {
        temp.mkdirs()
        val plain = File.createTempFile("backup", null, temp)
        val locked = File.createTempFile("locked", null, temp)
        try {
            val phrase = passphrase?.get()
            val note = try {
                backups.write(plain, automatic).also {
                    if (phrase != null) {
                        Lock.lock(plain, locked, phrase)
                        plain.delete()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withContext "${app.name} couldn't make the backup. Check that your ${app.device} has some free space."
            }
            val device = device()
            val copies = withFreshToken(token) { client.upload(it, note, if (phrase != null) locked else plain, phrase != null, device, deviceName()) }
            // Drive may have been disconnected in the meantime.
            store.update { if (it.connected) it.copy(savedAt = note.savedAt, copies = copies, misses = 0) else it }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem(e)
        } finally {
            plain.delete()
            locked.delete()
        }
    }

    /**
     * Call it when the app opens: saves the weekly backup if a week has passed. It never shows Google's screen; if
     * Google wants to ask again, that counts as a miss. True on the second miss in a row, so the app can say so once.
     */
    suspend fun weeklyIfDue(): Boolean = withContext(Dispatchers.IO) { oneWeekly.withLock { weekly() } }

    private suspend fun weekly(): Boolean {
        val s = store.read()
        if (!s.connected || !s.weekly || clock() - s.savedAt < WEEK || backups.isEmpty()) return false
        val ok = when (val a = access.authorize()) {
            is DriveAuth.Token -> backUp(a.token, automatic = true) == null
            else -> false
        }
        return !ok && store.update { it.copy(misses = it.misses + 1) }.misses == 2
    }

    /** The backups from all the person's devices, newest first. A failure's message is what to tell them. */
    suspend fun list(token: String): Result<List<DriveFile>> = withContext(Dispatchers.IO) {
        try {
            val device = device()
            Result.success(withFreshToken(token) { client.backups(it, device) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(Exception(problem(e)))
        }
    }

    /**
     * Gets the backup [id] into [to]. A locked one is tried with [typed], or else with this device's own passphrase.
     * A file this library didn't lock arrives as it is, so the app can open the ones its older versions made.
     */
    suspend fun fetch(token: String, id: String, to: File, typed: CharArray? = null): Fetched = withContext(Dispatchers.IO) {
        temp.mkdirs()
        val raw = File.createTempFile("fetched", null, temp)
        try {
            withFreshToken(token) { client.download(it, id, raw) }
            if (Lock.isLocked(raw)) {
                val phrase = typed ?: try { passphrase?.get() } catch (e: PassphraseLost) { null }
                Lock.unlock(raw, to, phrase ?: return@withContext Fetched.Locked)
            } else raw.copyTo(to, overwrite = true)
            Fetched.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            to.delete()
            if (e is WrongPassphrase) Fetched.Locked else Fetched.Problem(problem(e))
        } finally {
            raw.delete()
        }
    }

    // Sync

    /** Turns sync on. It saves a backup first, so there's a way back if two devices' data shouldn't have been joined. */
    suspend fun turnSyncOn(token: String): String? = withContext(Dispatchers.IO) {
        checkNotNull(sync) { "${app.name} has no sync" }
        if (!backups.isEmpty()) backUp(token, automatic = true)?.let { return@withContext it }
        oneAtATime.withLock {
            // While sync was off the person may have restored an old backup, so what this device read before may no
            // longer be in it. The next sync reads every file again.
            remembered().copy(seen = emptyMap()).save()
            store.update { it.copy(sync = true, problem = null) }
        }
        schedule?.keepGoing()
        syncNow(token)
    }

    suspend fun turnSyncOff() {
        if (!store.update { it.copy(sync = false, problem = null) }.scheduled) schedule?.stop()
    }

    /** Call it when the app opens, so what happens while it is closed goes on. */
    suspend fun keepSyncing() {
        if (store.read().scheduled) schedule?.keepGoing()
    }

    private val DriveState.scheduled get() = syncOn || (connected && weekly && weeklyWhileClosed)

    /** What the [schedule] does each time. [regular] when it isn't because of a change. */
    suspend fun whileClosed(regular: Boolean): String? {
        val problem = syncNow()
        if (regular && weeklyWhileClosed) weeklyIfDue()
        return problem
    }

    /** Does [work], such as a restore, while no sync is running. Don't sync or back up inside it. */
    suspend fun <T> betweenSyncs(work: suspend () -> T): T = oneAtATime.withLock { work() }

    /** Call it after every change to the data. */
    suspend fun changed() {
        if (store.read().syncOn) schedule?.soon()
    }

    /** Call it when the passphrase was set, changed or removed. The next sync reads and sends everything again. */
    suspend fun passphraseChanged() = withContext(Dispatchers.IO) {
        oneAtATime.withLock { remembered().copy(seen = emptyMap(), sent = null, locked = null).save() }
        changed()
    }

    /** Syncs once if sync is on. Without a [token] it asks Google for one, but never shows Google's screen. */
    suspend fun syncNow(token: String? = null): String? = withContext(Dispatchers.IO) {
        val source = sync ?: return@withContext null
        oneAtATime.withLock {
            if (!store.read().syncOn) return@withLock null
            val problem = try {
                when (val a = token?.let { DriveAuth.Token(it) } ?: access.authorize()) {
                    is DriveAuth.Token -> withFreshToken(a.token) { sync(source, it) }
                    is DriveAuth.NeedsYou -> "Google wants you to say yes again. Tap Sync now."
                    is DriveAuth.Failed -> a.message
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem(e)
            }
            store.update {
                // Drive may have been disconnected while the sync was running.
                if (!it.connected) it else it.copy(syncedAt = if (problem == null) clock() else it.syncedAt, problem = problem)
            }
            problem
        }
    }

    /** Null when every file was read. A file that can't be read doesn't hold up the others. */
    private suspend fun <S> sync(source: SyncSource<S>, token: String): String? {
        val before = remembered()
        val phrase = passphrase?.get()
        val files = client.syncFiles(token)
        val seen = mutableMapOf<String, String>()
        var problem: String? = null
        val news = files.filter { it.device != before.device }.mapNotNull { f ->
            if (f.md5 != null && before.seen[f.id] == f.md5) {
                seen[f.id] = f.md5
                return@mapNotNull null
            }
            // One that can't be read isn't remembered, so every sync tries it again.
            val content = client.bytes(token, f.id)
            val read = try {
                if (!Lock.isLocked(content)) source.read(content.decodeToString())
                else if (phrase == null) { problem = needsPassphrase; return@mapNotNull null }
                else source.read(passed(content) { a, b -> Lock.unlock(a, b, phrase) }.decodeToString())
            } catch (e: WrongPassphrase) {
                problem = needsPassphrase
                return@mapNotNull null
            } catch (e: LockedFileDamaged) {
                SyncRead.Damaged
            }
            when (read) {
                is SyncRead.Good -> { if (f.md5 != null) seen[f.id] = f.md5; read.state }
                SyncRead.Newer -> { problem = newer; null }
                SyncRead.Damaged -> { problem = damaged(f.name); null }
            }
        }
        // An edit can stop a sync that is running. Not here: what comes after saving, such as reminders, has to happen too.
        if (news.isNotEmpty()) withContext(NonCancellable) { source.mergeIn(news) }

        val text = source.write()
        val sent = hash("SHA-256", text.toByteArray())
        val mine = files.firstOrNull { it.device == before.device }
        // Also when the file in Drive isn't what this device sent, so a damaged one is put right.
        val same = when {
            mine == null -> false
            mine.md5 == null -> sent == before.sent
            // Locking the same text twice gives different files, so compare with the one that went up.
            phrase != null -> sent == before.sent && mine.md5 == before.locked
            else -> mine.md5 == hash("MD5", text.toByteArray())
        }
        var locked = if (phrase != null) before.locked else null
        if (!same) {
            val content = if (phrase == null) text.toByteArray()
            else passed(text.toByteArray()) { a, b -> Lock.lock(a, b, phrase) }.also { locked = hash("MD5", it) }
            client.saveSyncFile(token, mine?.id, before.device, content)
        }
        Memory(before.device, seen, sent, locked).save()
        return problem
    }

    private fun passed(content: ByteArray, work: (File, File) -> Unit): ByteArray {
        temp.mkdirs()
        val a = File.createTempFile("sync", null, temp)
        val b = File.createTempFile("sync", null, temp)
        try {
            a.writeBytes(content)
            work(a, b)
            return b.readBytes()
        } finally {
            a.delete()
            b.delete()
        }
    }

    /** Google can hand out a token that has just run out. Throw that one away and try once more. */
    private suspend fun <T> withFreshToken(token: String, work: suspend (String) -> T): T =
        try {
            work(token)
        } catch (e: DriveError) {
            if (e.code != 401) throw e
            access.forget(token)
            val again = access.authorize() as? DriveAuth.Token ?: throw e
            work(again.token)
        }

    // What to say

    private fun problem(e: Throwable): String = when {
        e is PassphraseLost -> "${app.name} can't read your passphrase on this ${app.device} any more. Type it again in Settings."
        e is LockedFileDamaged -> "That backup is damaged. Try another one."
        e is DriveError && e.reason == "storageQuotaExceeded" -> "Your Google Drive is full. Free up some space, then try again."
        e is DriveError && (e.code == 429 || e.reason == "rateLimitExceeded" || e.reason == "userRateLimitExceeded") ->
            "Google Drive is busy. Try again in a bit."
        e is DriveError && (e.code == 401 || e.code == 403) ->
            "Google Drive turned ${app.name} away (code ${e.code}). Try Disconnect, then Connect again."
        e is DriveError -> "Google Drive had a problem (code ${e.code}). Try again in a bit."
        else -> "${app.name} couldn't reach Google Drive. Check your connection and try again."
    }

    private val newer get() = "One of your devices has a newer ${app.name}. Update ${app.name} on this ${app.device} to get its changes."

    private val needsPassphrase get() = "Another of your devices locks its files with a passphrase this ${app.device} doesn't have. Use the same one on both."

    private fun damaged(name: String) = "${app.name} couldn't read $name in your Drive. Open ${app.name} on your other devices to send it again. " +
        "If it's from a device you no longer use, delete that file."

    // What this device remembers between syncs

    private suspend fun device(): String = oneAtATime.withLock { remembered().device }

    private fun hash(kind: String, bytes: ByteArray) = MessageDigest.getInstance(kind).digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * This device's own name, which files it has read, and what it last sent. [locked] is the checksum of the locked
     * file that went up, if it was locked.
     */
    private data class Memory(val device: String, val seen: Map<String, String> = emptyMap(), val sent: String? = null, val locked: String? = null)

    private fun Memory.save() = memory.replaceText(
        JSONObject().put("device", device).put("seen", JSONObject(seen)).put("sent", sent ?: JSONObject.NULL)
            .put("locked", locked ?: JSONObject.NULL).put("reads", sync?.reads ?: 1).toString(),
    )

    private fun remembered(): Memory {
        if (!memory.exists()) return Memory(earlierDevice() ?: UUID.randomUUID().toString()).also { it.save() }
        return runCatching {
            val o = JSONObject(memory.readText())
            val seen = if (o.optInt("reads", 1) == (sync?.reads ?: 1)) o.getJSONObject("seen") else JSONObject()
            Memory(o.getString("device"), seen.keys().asSequence().associateWith { seen.getString(it) }, o.textOrNull("sent"), o.textOrNull("locked"))
        }.getOrElse { Memory(UUID.randomUUID().toString()).also { it.save() } }
    }

    companion object {
        /** How many backups each device keeps in Drive. */
        const val KEEP = 5
        private const val WEEK = 7L * 24 * 60 * 60 * 1000
    }
}
