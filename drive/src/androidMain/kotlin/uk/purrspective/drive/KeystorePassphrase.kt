package uk.purrspective.drive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the passphrase on this phone, locked with a key that never leaves it, so automatic backups don't have to ask.
 * Leave the [prefs] file out of Android's own backup: it can't be opened on another phone. It is kept the way Purr
 * Journal does, so Journal can give its own names here and nobody has to type theirs again.
 */
class KeystorePassphrase(
    context: Context,
    prefs: String = "purr_drive_passphrase",
    private val alias: String = "purr_drive_passphrase",
) : Passphrase {
    private val prefs = context.applicationContext.getSharedPreferences(prefs, Context.MODE_PRIVATE)

    val isSet: Boolean get() = prefs.contains(TEXT)

    override suspend fun get(): CharArray? {
        if (!isSet) return null
        return try {
            val cipher = Cipher.getInstance(KIND)
            cipher.init(Cipher.DECRYPT_MODE, key()!!, GCMParameterSpec(128, bytes(NONCE)))
            cipher.doFinal(bytes(TEXT)).decodeToString().toCharArray()
        } catch (e: Exception) {
            throw PassphraseLost()
        }
    }

    /** Tell [PurrDrive.passphraseChanged] afterwards. */
    fun set(passphrase: String) {
        require(passphrase.length >= Lock.MIN_LENGTH) { "Too short" }
        val cipher = Cipher.getInstance(KIND)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        val text = cipher.doFinal(passphrase.toByteArray())
        val saved = prefs.edit().putString(TEXT, Base64.encodeToString(text, Base64.NO_WRAP))
            .putString(NONCE, Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).commit()
        check(saved) { "Couldn't save the passphrase" }
    }

    /** Files go up unlocked from now on. Tell [PurrDrive.passphraseChanged] afterwards. */
    fun clear() {
        prefs.edit().remove(TEXT).remove(NONCE).commit()
    }

    private fun bytes(name: String) = Base64.decode(prefs.getString(name, null)!!, Base64.NO_WRAP)

    private fun key(): SecretKey? =
        (KeyStore.getInstance(STORE).apply { load(null) }.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val KIND = "AES/GCM/NoPadding"
        const val TEXT = "wrapped_passphrase"
        const val NONCE = "wrapped_passphrase_iv"
    }
}
