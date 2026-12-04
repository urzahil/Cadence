package rocks.urzahil.cadence.data.preferences

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts secrets before they are written to preferences. */
interface CredentialCipher {
    fun encrypt(plainText: String): String

    /** Returns the plain text, or `null` when [stored] cannot be decrypted (e.g. restored on a new device). */
    fun decrypt(stored: String): String?
}

/** Pass-through cipher for tests. */
object PlainTextCredentialCipher : CredentialCipher {
    override fun encrypt(plainText: String): String = plainText
    override fun decrypt(stored: String): String = stored
}

/**
 * AES-GCM with a non-exportable Android Keystore key. Values restored from a backup on
 * another device can't be decrypted, so credentials never travel in backups in usable form.
 * Values without the [PREFIX] are legacy plain text and are returned as-is (re-encrypted on next save).
 */
class KeystoreCredentialCipher : CredentialCipher {

    /** Loaded once: every Keystore lookup is IPC to the keystore daemon. */
    @Volatile private var cachedKey: SecretKey? = null

    override fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + encrypted
        return PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String? {
        if (!stored.startsWith(PREFIX)) return stored
        return runCatching {
            val payload = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val iv = payload.copyOfRange(0, IV_LENGTH)
            val cipherText = payload.copyOfRange(IV_LENGTH, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        }.getOrNull()
    }

    /**
     * Synchronized so two first-run callers can't each generate a key under the same alias,
     * the second replacing the key the first one already encrypted with.
     */
    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        return loadOrCreateKey().also { cachedKey = it }
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFIX = "enc:v1:"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "cadence_credentials"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
    }
}
