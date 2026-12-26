package uk.purrspective.drive

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import kotlin.random.Random

class LockTest {
    @get:Rule val temp = TemporaryFolder()
    private val phrase = "nine lives".toCharArray()

    private fun file(bytes: ByteArray) = temp.newFile().apply { writeBytes(bytes) }
    private fun locked(bytes: ByteArray) = temp.newFile().also { Lock.lock(file(bytes), it, phrase) }
    private fun opened(f: File, with: CharArray = phrase) = temp.newFile().also { Lock.unlock(f, it, with) }.readBytes()

    @Test
    fun whatGoesInComesOut() {
        // Empty, small, exactly one piece, and more than two.
        for (size in listOf(0, 10, 1 shl 20, (2 shl 20) + 5)) {
            val bytes = Random(size).nextBytes(size)
            val f = locked(bytes)
            assertTrue(Lock.isLocked(f))
            assertArrayEquals(bytes, opened(f))
        }
        assertFalse(Lock.isLocked(file("PK".toByteArray())))
    }

    @Test
    fun aWrongPassphraseAndADamagedFileAreToldApart() {
        val f = locked(ByteArray((1 shl 20) + 100))
        val out = File(temp.root, "out")
        assertThrows(WrongPassphrase::class.java) { Lock.unlock(f, out, "ten lives".toCharArray()) }
        assertFalse(out.exists())
        val bytes = f.readBytes()
        // Cut off in the middle, cut off neatly after the first piece, and changed near the end.
        assertThrows(LockedFileDamaged::class.java) { Lock.unlock(file(bytes.copyOf(bytes.size - 20)), out, phrase) }
        assertThrows(java.io.IOException::class.java) { Lock.unlock(file(bytes.copyOf(42 + 4 + (1 shl 20) + 16)), out, phrase) }
        bytes[bytes.size - 5]++
        assertThrows(LockedFileDamaged::class.java) { Lock.unlock(file(bytes), out, phrase) }
        assertThrows(LockedFileDamaged::class.java) { Lock.unlock(file("PRJE".toByteArray()), out, phrase) }
        assertFalse(out.exists())
    }

    @Test
    fun accentsOpenHoweverTheyWereTyped() {
        val one = "m\u00E8o con nh\u1ECF"
        val two = java.text.Normalizer.normalize(one, java.text.Normalizer.Form.NFD)
        val f = temp.newFile().also { Lock.lock(file("hi".toByteArray()), it, two.toCharArray()) }
        assertEquals("hi", opened(f, one.toCharArray()).decodeToString())
        assertEquals("hi", opened(f, two.toCharArray()).decodeToString())
    }

    /** Made by Purr Journal's own code (version 2), and by the version 1 it used before, with the letters as typed. */
    @Test
    fun purrJournalsBackupsOpen() {
        for (name in listOf("journal-v1", "journal-v2")) {
            val f = file(Base64.getDecoder().decode(javaClass.getResource("/$name.txt")!!.readText().trim()))
            assertEquals(name, "Dear diary, me\u0300o", opened(f, "me\u0300o con 123".toCharArray()).decodeToString())
        }
    }
}
