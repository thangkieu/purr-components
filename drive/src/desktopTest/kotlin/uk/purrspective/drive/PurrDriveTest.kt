package uk.purrspective.drive

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uk.purrspective.drive.testing.FakeDrive
import java.io.File
import kotlin.random.Random

/** A tiny app of notes on a few devices, with one stand-in for Google Drive. It is also the example in the README. */
class PurrDriveTest {
    @get:Rule val temp = TemporaryFolder()

    @Before fun start() = FakeDrive.clear()

    data class Note(val id: String, val text: String, val changedAt: Long)

    data class Notes(val notes: Map<String, Note> = emptyMap(), val gone: Map<String, Long> = emptyMap()) {
        operator fun plus(other: Notes): Notes {
            val gone = Merge.gone(gone, other.gone)
            return Notes(Merge.items(notes, other.notes, gone) { it.changedAt }, gone)
        }
    }

    private inner class Device(name: String = "Notes", syncs: Boolean = true, val folder: File = temp.newFolder(), app: DriveApp = DriveApp(name, name.lowercase()), before: String? = null) : SyncSource<Notes>, BackupSource {
        var data = Notes()
        var merges = 0
        var phrase: String? = null
        var lost = false
        var token = "good"
        var now = 1_000_000L
        var going = false
        private val schedule = object : SyncSchedule {
            override fun soon() {}
            override fun keepGoing() { going = true }
            override fun stop() { going = false }
        }
        val store = FileDriveStore(File(folder, "drive.json"))
        private val text = SyncText(name)
        val access = object : DriveAccess {
            override suspend fun authorize(pick: Boolean) = DriveAuth.Token(token)
            override suspend fun forget(token: String) { this@Device.token = "good" }
            override suspend fun disconnect() {}
        }
        val drive = PurrDrive(
            app, access, store, File(folder, "memory.json"), folder, { "My phone" }, this, if (syncs) this else null,
            schedule = schedule, passphrase = { if (lost) throw PassphraseLost() else phrase?.toCharArray() },
            weeklyWhileClosed = true, earlierDevice = { before }, clock = { now }, open = FakeDrive::open,
        )

        fun put(id: String, text: String) { data = data.copy(notes = data.notes + (id to Note(id, text, Merge.stamp(data.notes[id]?.changedAt ?: 0, data.gone[id])))) }
        fun delete(id: String) { data = Notes(data.notes - id, data.gone + (id to Merge.stamp(data.notes[id]?.changedAt ?: 0, data.gone[id]))) }
        fun texts() = data.notes.values.map { it.text }.sorted()

        override suspend fun write() = text.write(
            listOf("notes" to data.notes.toSortedMap().values.map { JSONObject().put("uid", it.id).put("text", it.text).put("updatedAt", it.changedAt) }),
            data.gone,
        )
        override fun read(text: String) = this.text.read(text) { c ->
            Notes(c.items("notes").map { Note(it.getString("uid"), it.getString("text"), it.getLong("updatedAt")) }.associateBy { it.id }, c.gone)
        }
        override suspend fun mergeIn(others: List<Notes>) { merges++; data = others.fold(data) { a, b -> a + b } }

        override suspend fun isEmpty() = data.notes.isEmpty()
        override suspend fun write(file: File, automatic: Boolean): BackupNote {
            file.writeText(write())
            return BackupNote(now, "${drive.app.id}-backup-1.json", "application/json", mapOf("notes" to "${data.notes.size}"))
        }

        suspend fun fetched(id: String, typed: String? = null): Pair<Fetched, String?> {
            val to = File(folder, "got")
            val got = drive.fetch("good", id, to, typed?.toCharArray())
            return got to to.takeIf { it.exists() }?.readText()
        }
    }

    private val backups get() = FakeDrive.files.values.filter { "-backup-" in it.name }

    @Test
    fun devicesEndUpTheSame() = runBlocking {
        val devices = List(3) { Device() }
        devices.forEach { assertNull(it.drive.connect("good")) }
        val r = Random(7)
        repeat(150) {
            val d = devices.random(r)
            val id = "n${r.nextInt(8)}"
            when (r.nextInt(4)) {
                0 -> assertNull(d.drive.syncNow())
                1 -> if (id in d.data.notes) d.delete(id)
                else -> d.put(id, "text ${r.nextInt()}")
            }
        }
        repeat(2) { devices.forEach { assertNull(it.drive.syncNow()) } }
        assertEquals(1, devices.map { it.data }.toSet().size)
        assertEquals(3, FakeDrive.syncFiles.size)
    }

    @Test
    fun anAppThatOnlyBacksUpNeverSyncs() = runBlocking {
        val a = Device(syncs = false)
        a.put("1", "Hello")
        assertNull(a.drive.connect("good"))
        assertFalse(a.store.read().syncOn)
        assertNull(a.drive.syncNow("good"))
        assertEquals(emptyList<Any>(), FakeDrive.syncFiles)
        val saved = a.drive.list("good").getOrThrow().single()
        assertEquals(mapOf("notes" to "1"), saved.labels)
        assertEquals(listOf("My phone", true, false), listOf(saved.device, saved.here, saved.locked))
        assertEquals(Fetched.Ready to a.write(), a.fetched(saved.id))
    }

    @Test
    fun appsThatSeeEachOthersFilesLeaveThemAlone() = runBlocking {
        val notes = Device()
        val other = Device("Other")
        notes.put("1", "Mine")
        other.put("1", "Theirs")
        assertNull(notes.drive.connect("good"))
        assertNull(other.drive.connect("good"))
        assertNull(notes.drive.syncNow())
        assertEquals(listOf("Mine"), notes.texts())
        assertEquals(listOf("other-backup-1.json"), other.drive.list("good").getOrThrow().map { it.name })
    }

    @Test
    fun lockedFilesNeedThePassphrase() = runBlocking {
        val a = Device().apply { phrase = "nine lives"; put("1", "Secret") }
        val b = Device().apply { put("2", "Open") }
        assertNull(a.drive.connect("good"))
        assertTrue(FakeDrive.files.values.none { "Secret" in it.body.decodeToString() })

        // Without it b still sends its own, and says why a's is missing.
        assertTrue("passphrase" in b.drive.connect("good")!!)
        assertEquals(listOf("Open"), b.texts())
        b.phrase = "wrong one"
        b.drive.passphraseChanged()
        assertTrue("passphrase" in b.drive.syncNow()!!)
        b.phrase = "nine lives"
        b.drive.passphraseChanged()
        assertNull(b.drive.syncNow())
        assertNull(a.drive.syncNow())
        assertEquals(listOf("Open", "Secret"), a.texts())
        assertEquals(a.data, b.data)
        assertTrue(FakeDrive.syncFiles.none { "Open" in it.body.decodeToString() })

        // Nothing new: nothing goes up, although locking again would give another file.
        assertNull(a.drive.syncNow())
        assertNull(b.drive.syncNow())
        val bodies = FakeDrive.syncFiles.map { it.body }
        assertNull(a.drive.syncNow())
        assertTrue(FakeDrive.syncFiles.map { it.body }.zip(bodies).all { (x, y) -> x === y })
        // A damaged one is put right.
        FakeDrive.syncFiles.first().let { it.body = it.body.copyOf(60) }
        assertNotNull(b.drive.syncNow())
        assertNull(a.drive.syncNow())
        assertNull(b.drive.syncNow())

        val saved = b.drive.list("good").getOrThrow().first { it.locked }
        val stranger = Device()
        assertEquals(Fetched.Locked to null, stranger.fetched(saved.id))
        assertEquals(Fetched.Locked to null, stranger.fetched(saved.id, "ten lives"))
        assertTrue("Secret" in stranger.fetched(saved.id, "nine lives").second!!)
    }

    @Test
    fun aLostPassphraseNeverMeansAnUnlockedFile() = runBlocking {
        val a = Device().apply { phrase = "nine lives"; put("1", "Secret") }
        assertNull(a.drive.connect("good"))
        a.lost = true
        a.put("2", "Secret too")
        assertTrue("passphrase" in a.drive.backUp("good", automatic = false)!!)
        assertTrue("passphrase" in a.drive.syncNow()!!)
        assertEquals(1, backups.size)
        assertTrue(FakeDrive.files.values.none { "Secret" in it.body.decodeToString() })
    }

    @Test
    fun aBackupTheLibraryDidNotLockArrivesAsItIs() = runBlocking {
        val a = Device(syncs = false).apply { put("1", "x") }
        assertNull(a.drive.connect("good"))
        backups.single().body = """{"encrypted":true,"data":"older lock"}""".toByteArray()
        a.phrase = "nine lives"
        assertEquals(Fetched.Ready to """{"encrypted":true,"data":"older lock"}""", a.fetched(a.drive.list("good").getOrThrow().single().id))
    }

    @Test
    fun aTokenThatRanOutIsReplacedForBackupsToo() = runBlocking {
        val a = Device().apply { put("1", "x") }
        assertNull(a.drive.connect("good"))
        FakeDrive.refuse = { if (it == "old") 401 to "authError" else null }
        a.token = "old"
        assertNull(a.drive.backUp("old", automatic = false))
        a.token = "old"
        assertEquals(2, a.drive.list("old").getOrThrow().size)
        a.token = "old"
        assertNull(a.drive.syncNow("old"))
    }

    @Test
    fun googlesReasonDecidesWhatToSay() = runBlocking {
        val a = Device().apply { put("1", "x") }
        assertNull(a.drive.connect("good"))
        suspend fun said(code: Int, reason: String): String {
            FakeDrive.refuse = { code to reason }
            return a.drive.backUp("good", automatic = false)!!
        }
        assertTrue("full" in said(403, "storageQuotaExceeded"))
        assertTrue("busy" in said(403, "userRateLimitExceeded"))
        assertTrue("Disconnect" in said(403, "insufficientPermissions"))
        assertTrue("code 500" in said(500, "backendError"))
        assertTrue("code 500" in a.fetched(backups.single().id).let { (it.first as Fetched.Problem).message })
        assertTrue("code 500" in a.drive.list("good").exceptionOrNull()!!.message!!)
    }

    @Test
    fun theWeeklyBackupSaysOnceThatItKeepsFailing() = runBlocking {
        val a = Device(syncs = false).apply { put("1", "x") }
        assertFalse(a.drive.weeklyIfDue())
        assertNull(a.drive.connect("good"))
        assertFalse(a.drive.weeklyIfDue())
        assertEquals("not due yet", 1, backups.size)

        a.now += 8L * 24 * 60 * 60 * 1000
        FakeDrive.refuse = { 500 to "backendError" }
        assertEquals(listOf(false, true, false), List(3) { a.drive.weeklyIfDue() })
        FakeDrive.refuse = { null }
        assertFalse(a.drive.weeklyIfDue())
        assertEquals(0, a.store.read().misses)
        assertEquals(2, backups.size)
    }

    @Test
    fun theStateAndTheNameOfTheDeviceAreKept() = runBlocking {
        val a = Device().apply { put("1", "x") }
        assertNull(a.drive.connect("good"))
        assertEquals("me@example.com", a.store.read().email)
        val again = Device(folder = a.folder)
        assertEquals(a.store.read(), again.store.read())
        again.data = a.data
        assertNull(again.drive.syncNow())
        assertEquals(1, FakeDrive.syncFiles.size)
        again.drive.disconnect()
        assertEquals(DriveState(), a.run { FileDriveStore(File(folder, "drive.json")).read() })
    }

    /** The file Purrdo kept before this library. Its device must not become a new one. */
    @Test
    fun whatPurrdoRememberedStillCounts() = runBlocking {
        val folder = temp.newFolder()
        File(folder, "memory.json").writeText("""{"device":"0123456789","seen":{"file9":"abc"},"sent":"def","reads":1}""")
        val a = Device(folder = folder)
        assertNull(a.drive.connect("good"))
        assertEquals("0123456789", FakeDrive.syncFiles.single().label("device"))
        assertEquals("notes-sync-01234567.json", FakeDrive.syncFiles.single().name)
    }

    /** The labels, names and device that Purr Pet's test build 22 used. */
    @Test
    fun filesFromPurrPetsOwnCodeAreFound() = runBlocking {
        val app = DriveApp("Purr Pet", "purrpet", syncKind = "purrpet-sync")
        val old = Device(app = app, before = "aaaaaaaa-old").apply { put("1", "Mochi") }
        assertNull(old.drive.connect("good"))
        val file = FakeDrive.syncFiles.single()
        assertEquals(listOf("purrpet-sync-aaaaaaaa.json", "purrpet-sync", "purrpet", "aaaaaaaa-old"), listOf(file.name) + listOf("kind", "app", "device").map { file.label(it) })
        assertEquals(listOf("Purr Pet backups"), FakeDrive.files.values.filter { it.isFolder }.map { it.name })

        // The phone moves to this library without its memory file, and stays the same device.
        val moved = Device(app = app, before = "aaaaaaaa-old").apply { data = old.data }
        assertNull(moved.drive.connect("good"))
        assertEquals(1, FakeDrive.syncFiles.size)
        assertTrue(moved.drive.list("good").getOrThrow().all { it.here })
        // Another app's files stay out of it.
        assertNull(Device().drive.connect("good"))
        assertNull(moved.drive.syncNow())
        assertEquals(listOf("Mochi"), moved.texts())
    }

    @Test
    fun theWeeklyBackupIsSavedWhileTheAppIsClosed() = runBlocking {
        for (syncs in listOf(true, false)) {
            FakeDrive.clear()
            val a = Device(syncs = syncs).apply { put("1", "x") }
            assertNull(a.drive.connect("good"))
            assertTrue(a.going)
            a.now += 8L * 24 * 60 * 60 * 1000
            assertNull(a.drive.whileClosed(regular = false))
            assertEquals(1, backups.size)
            assertNull(a.drive.whileClosed(regular = true))
            assertNull(a.drive.whileClosed(regular = true))
            assertEquals(2, backups.size)
            if (syncs) a.drive.turnSyncOff()
            assertTrue("the weekly backup still needs it", a.going)
            a.drive.setWeekly(false)
            assertFalse(a.going)
        }
    }

    /** Photos make a backup large, so it goes from file to file and never as a whole through memory. */
    @Test
    fun aBackupPastGooglesSmallLimitArrivesWhole() = runBlocking {
        val big = String(CharArray(6 * 1024 * 1024) { 'a' + it % 26 })
        val a = Device(syncs = false).apply { put("1", big); phrase = "nine lives" }
        assertNull(a.drive.connect("good"))
        assertEquals(Fetched.Ready to a.write(), a.fetched(a.drive.list("good").getOrThrow().single().id))
    }

    @Test
    fun aLongDeviceNameFitsInItsLabel() {
        assertEquals("Thang's phone", DriveClient.labelFor("Thang's phone"))
        val cats = DriveClient.labelFor("\uD83D\uDC31".repeat(60))
        assertEquals("\uD83D\uDC31".repeat(25), cats)
    }
}
