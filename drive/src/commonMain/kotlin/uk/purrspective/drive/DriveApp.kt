package uk.purrspective.drive

import java.io.File

/**
 * What sets one app's files in Drive apart from another's. People's files are found by [id], [folder], [syncKind] and
 * [isBackup], so never change those once an app is out.
 */
class DriveApp(
    /** As people know it, such as "Purrdo". */
    val name: String,
    /** Short and without spaces, such as "purrdo". It marks the app's files and starts the name of its sync files. */
    val id: String,
    /** The folder people see in their Drive. */
    val folder: String = "$name backups",
    /** What to call this device in messages: "phone" or "Mac". */
    val device: String = "phone",
    /** Whether a file in the folder is one of the app's backups, by its name. Include the names older versions used. */
    val isBackup: (String) -> Boolean = { it.startsWith("$id-backup-") },
    /** What the "kind" label of the app's sync files says. Only for an app that already used another word. */
    val syncKind: String = "sync",
) {
    companion object {
        /** Lets the app see only the files and folders it made itself. */
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
    }
}

/** What the app remembers about Drive on this device. */
data class DriveState(
    val connected: Boolean = false,
    val email: String? = null,
    /** Back up once a week. */
    val weekly: Boolean = true,
    /** When the last backup was saved, and how many from this device the folder had then. */
    val savedAt: Long = 0,
    val copies: Int = 0,
    /** Weekly backups in a row that didn't go through. */
    val misses: Int = 0,
    /** The sync switch. */
    val sync: Boolean = false,
    /** When the last sync went through, and what went wrong if the latest one didn't. */
    val syncedAt: Long = 0,
    val problem: String? = null,
) {
    val syncOn: Boolean get() = connected && sync
}

/** Where [DriveState] is kept: [FileDriveStore], or the app's own settings. */
interface DriveStore {
    suspend fun read(): DriveState

    /** Changes it in one go, on top of whatever it is by then, and answers with the new one. */
    suspend fun update(change: (DriveState) -> DriveState): DriveState
}

/** What one backup is, for its name in Drive and the list you restore from. */
class BackupNote(
    val savedAt: Long,
    /** The name of the file. The app's [DriveApp.isBackup] has to know it. */
    val name: String,
    val type: String = "application/zip",
    /** Such as "tasks" to "12". Each label and its value together have to stay under 124 bytes. */
    val labels: Map<String, String> = emptyMap(),
)

/** The app's side of a backup. */
interface BackupSource {
    /** Nothing here is the person's own yet. An empty app never backs up by itself. */
    suspend fun isEmpty(): Boolean

    /** Writes everything into [file]. [automatic] is a backup nobody asked for, which can leave out very large files. */
    suspend fun write(file: File, automatic: Boolean): BackupNote
}

/** The app's side of sync. [S] is everything one device knows, deletions included. [Merge] joins two of them. */
interface SyncSource<S> {
    /** Everything this device knows, as the text the other devices read. The same data must always give the same text. */
    suspend fun write(): String

    /** Reads a text that another device wrote. */
    fun read(text: String): SyncRead<S>

    /** Brings in what the other devices changed. When this returns, all of it has to be saved. */
    suspend fun mergeIn(others: List<S>)

    /**
     * Raise it when an update has to read every file once more, because the app learned to read something new in them.
     */
    val reads: Int get() = 1
}

/** What came of reading another device's sync file. */
sealed interface SyncRead<out S> {
    data class Good<S>(val state: S) : SyncRead<S>
    /** It comes from a newer version of the app. */
    data object Newer : SyncRead<Nothing>
    data object Damaged : SyncRead<Nothing>
}

/** The passphrase that locks this device's files in Drive. */
fun interface Passphrase {
    /**
     * Null when files aren't locked. Throws [PassphraseLost] when they should be but the passphrase can't be read,
     * so nothing goes up unlocked by accident.
     */
    suspend fun get(): CharArray?
}

class PassphraseLost : Exception("The passphrase saved on this device can't be read")

/** Syncs without being asked. How far it goes while the app is closed depends on the device. */
interface SyncSchedule {
    /** A few seconds after the last change, so a burst of edits goes up once. */
    fun soon()

    fun keepGoing()

    fun stop()
}
