package uk.purrspective.drive

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The passphrase doesn't open the file. */
class WrongPassphrase : IOException("The passphrase doesn't open this file")

/** The file was cut short or changed. */
class LockedFileDamaged : IOException("The locked file is damaged")

/**
 * Locks files with a passphrase: PBKDF2 turns it into a key, and AES-256-GCM locks the file with it, a piece at a time,
 * so a backup with videos never has to fit in memory. The format is the one Purr Journal has always used, versions 1
 * and 2, so its backups open here and the other way round.
 *
 * A locked file starts with "PRJE", the version, how the key is made (1: SHA-256, 2: SHA-1), the rounds, 16 bytes of
 * salt and a 12-byte nonce. Version 2 then has the size of a piece, and each piece as its length and its bytes. The
 * number of a piece, and whether it's the last, are locked in too, so pieces can't be swapped or cut off.
 */
object Lock {
    const val MIN_LENGTH = 8

    private val MAGIC = "PRJE".toByteArray()
    private const val V1 = 1
    private const val V2 = 2
    private const val SHA256 = 1
    private const val SHA1 = 2
    private const val ROUNDS = 210_000
    private const val SALT = 16
    private const val NONCE = 12
    private const val TAG = 16
    private const val PIECE = 1024 * 1024

    fun isLocked(file: File): Boolean = file.inputStream().use { isLocked(it.upTo(MAGIC.size)) }

    fun isLocked(start: ByteArray): Boolean = start.size >= MAGIC.size && start.copyOf(MAGIC.size).contentEquals(MAGIC)

    fun lock(from: File, to: File, passphrase: CharArray) = into(to) { out -> from.inputStream().use { lock(it, out, spellings(passphrase).first()) } }

    /** Throws [WrongPassphrase] or [LockedFileDamaged], leaving nothing at [to]. */
    fun unlock(from: File, to: File, passphrase: CharArray) {
        // Which way the passphrase was typed isn't in the file; see [spellings].
        val ways = spellings(passphrase)
        ways.forEachIndexed { i, way ->
            try {
                return into(to) { out -> from.inputStream().buffered().use { unlock(it, out, way) } }
            } catch (e: WrongPassphrase) {
                if (i == ways.lastIndex) throw e
            }
        }
    }

    private fun into(to: File, write: (OutputStream) -> Unit) {
        try {
            to.outputStream().buffered().use(write)
        } catch (e: Throwable) {
            to.delete()
            throw e
        }
    }

    /**
     * The same accented letter can be typed as one character or two, depending on the keyboard. Files are locked with
     * the first of these. Purr Journal used to take the letters as typed, so the second one opens its older files.
     */
    private fun spellings(passphrase: CharArray): List<CharArray> {
        val one = Normalizer.normalize(String(passphrase), Normalizer.Form.NFC).toCharArray()
        return if (one.contentEquals(passphrase)) listOf(one) else listOf(one, passphrase)
    }

    private fun lock(from: InputStream, to: OutputStream, passphrase: CharArray) {
        require(passphrase.isNotEmpty()) { "No passphrase" }
        val salt = random(SALT)
        val nonce = random(NONCE)
        // Android 7 has no SHA-256 for this.
        val (kind, key) = try {
            SHA256 to key(passphrase, salt, ROUNDS, SHA256)
        } catch (e: NoSuchAlgorithmException) {
            SHA1 to key(passphrase, salt, ROUNDS, SHA1)
        }
        val header = ByteBuffer.allocate(MAGIC.size + 6 + SALT + NONCE + 4)
            .put(MAGIC).put(V2.toByte()).put(kind.toByte()).putInt(ROUNDS).put(salt).put(nonce).putInt(PIECE).array()
        to.write(header)
        var piece = from.upTo(PIECE)
        var n = 0L
        while (true) {
            val next = if (piece.size < PIECE) ByteArray(0) else from.upTo(PIECE)
            val last = next.isEmpty()
            val locked = cipher(Cipher.ENCRYPT_MODE, key, nonce, header, n++, last).doFinal(piece)
            to.write(ByteBuffer.allocate(4).putInt(locked.size).array())
            to.write(locked)
            if (last) return
            piece = next
        }
    }

    private fun unlock(from: InputStream, to: OutputStream, passphrase: CharArray) {
        val start = from.exactly(MAGIC.size + 6 + SALT + NONCE)
        if (!isLocked(start)) throw LockedFileDamaged()
        val b = ByteBuffer.wrap(start, MAGIC.size, start.size - MAGIC.size)
        val version = b.get().toInt()
        val kind = b.get().toInt()
        val rounds = b.int
        val salt = ByteArray(SALT).also { b.get(it) }
        val nonce = ByteArray(NONCE).also { b.get(it) }
        // A silly number of rounds would hang the device.
        if (kind !in SHA256..SHA1 || rounds !in 10_000..2_000_000) throw LockedFileDamaged()
        when (version) {
            V1 -> unlockWhole(from, to, key(passphrase, salt, rounds, kind), nonce, start)
            V2 -> {
                val size = from.exactly(4)
                val limit = ByteBuffer.wrap(size).int
                if (limit !in 16 * 1024..8 * 1024 * 1024) throw LockedFileDamaged()
                unlockPieces(from, to, key(passphrase, salt, rounds, kind), nonce, start + size, limit)
            }
            else -> throw LockedFileDamaged()
        }
    }

    private fun unlockPieces(from: InputStream, to: OutputStream, key: SecretKeySpec, nonce: ByteArray, header: ByteArray, limit: Int) {
        var length = from.exactly(4)
        var n = 0L
        while (true) {
            val size = ByteBuffer.wrap(length).int
            if (size !in TAG..limit + TAG) throw LockedFileDamaged()
            val locked = from.exactly(size)
            length = from.upTo(4)
            val last = length.isEmpty()
            val plain = try {
                cipher(Cipher.DECRYPT_MODE, key, nonce, header, n, last).doFinal(locked)
            } catch (e: GeneralSecurityException) {
                // Once a piece has opened, the passphrase is right.
                throw if (n == 0L) WrongPassphrase() else LockedFileDamaged()
            }
            to.write(plain)
            if (last) return
            if (length.size < 4) throw LockedFileDamaged()
            n++
        }
    }

    private fun unlockWhole(from: InputStream, to: OutputStream, key: SecretKeySpec, nonce: ByteArray, header: ByteArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG * 8, nonce))
        c.updateAAD(header)
        try {
            while (true) {
                val some = from.upTo(64 * 1024)
                if (some.isEmpty()) break
                c.update(some)?.let { to.write(it) }
            }
            to.write(c.doFinal())
        } catch (e: GeneralSecurityException) {
            throw WrongPassphrase()
        }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, nonce: ByteArray, header: ByteArray, n: Long, last: Boolean): Cipher {
        // Every piece has a nonce of its own: the first one, mixed with the number of the piece.
        val own = nonce.copyOf()
        ByteBuffer.allocate(8).putLong(n).array().forEachIndexed { i, b -> own[4 + i] = (own[4 + i].toInt() xor b.toInt()).toByte() }
        if (last) own[0] = (own[0].toInt() xor 1).toByte()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG * 8, own))
            updateAAD(ByteBuffer.allocate(header.size + 9).put(header).putLong(n).put(if (last) 1 else 0).array())
        }
    }

    private fun key(passphrase: CharArray, salt: ByteArray, rounds: Int, kind: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, rounds, 256)
        try {
            val name = if (kind == SHA256) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"
            return SecretKeySpec(SecretKeyFactory.getInstance(name).generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

    /** Fewer than [n] only at the end of the file. */
    private fun InputStream.upTo(n: Int): ByteArray {
        val bytes = ByteArray(n)
        var have = 0
        while (have < n) {
            val more = read(bytes, have, n - have)
            if (more < 0) break
            have += more
        }
        return if (have == n) bytes else bytes.copyOf(have)
    }

    private fun InputStream.exactly(n: Int): ByteArray = upTo(n).also { if (it.size < n) throw LockedFileDamaged() }
}
