package dev.taylorgibson.nfcmusic.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the stored credentials (Plex token, Spotify client id/secret) with an
 * AES-256-GCM key held in the Android Keystore — hardware-backed (StrongBox /
 * Titan M2) when the device supports it. The key material never enters app
 * memory, so a filesystem dump on a rooted device yields only ciphertext.
 *
 * Stored form: "v1:<base64 iv>:<base64 ciphertext>". Values without the prefix
 * are treated as legacy plaintext so existing installs keep working; they are
 * re-encrypted by [SettingsStore.migrateSecrets].
 */
object SecretCipher {

    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "nfcmusic_settings_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    const val PREFIX = "v1:"

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    /** Returns the encrypted form, or the plaintext unchanged if crypto is unavailable. */
    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            PREFIX + encode(cipher.iv) + ":" + encode(ciphertext)
        } catch (_: Exception) {
            // Keystore unavailable (rare). Storing plaintext beats losing the
            // user's settings entirely; the migration will encrypt it later.
            plain
        }
    }

    /**
     * Decrypts a stored value. Returns null only when the value *was* encrypted
     * but can no longer be read (key invalidated by an OS upgrade or app-data
     * reset) — callers should treat that as "not configured" and re-prompt.
     */
    fun decrypt(stored: String): String? {
        if (stored.isEmpty()) return ""
        if (!isEncrypted(stored)) return stored  // legacy plaintext
        return try {
            val parts = stored.removePrefix(PREFIX).split(":")
            if (parts.size != 2) return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(TAG_BITS, decode(parts[0])),
            )
            String(cipher.doFinal(decode(parts[1])), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return generateKey()
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        // Prefer StrongBox (secure element); not every device has it.
        return try {
            generator.init(keySpec(strongBox = true))
            generator.generateKey()
        } catch (_: Exception) {
            generator.init(keySpec(strongBox = false))
            generator.generateKey()
        }
    }

    private fun keySpec(strongBox: Boolean): KeyGenParameterSpec =
        KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            // No setUserAuthenticationRequired: the app must read settings while
            // locked (NFC taps work with the screen blacked out).
            .apply { if (strongBox) setIsStrongBoxBacked(true) }
            .build()

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
}
