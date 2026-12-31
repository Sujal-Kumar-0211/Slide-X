package com.slidex.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed encrypted local storage using Android Keystore (AES-256-GCM).
 * Stores ONLY Base64(IV || ciphertext) inside MODE_PRIVATE SharedPreferences.
 * Caches decrypted values and SecretKey in process memory so UI threads never stall on Keystore IPC.
 */
class VaultStorage(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyLock = Any()
    @Volatile
    private var keyStore: KeyStore? = null
    @Volatile
    private var cachedKey: SecretKey? = null
    private val secretCache = ConcurrentHashMap<String, String>()

    fun putSecret(key: String, value: String) {
        if (value.isEmpty()) {
            secretCache[key] = ""
            prefs.edit().remove(key).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
        secretCache[key] = value
        prefs.edit().putString(key, encoded).apply()
    }

    fun getSecret(key: String): String {
        secretCache[key]?.let { return it }
        val encoded = prefs.getString(key, null)
        if (encoded == null) {
            return secretCache.putIfAbsent(key, "") ?: ""
        }
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val decrypted = if (combined.size <= IV_LENGTH) "" else {
                val iv = combined.copyOfRange(0, IV_LENGTH)
                val ciphertext = combined.copyOfRange(IV_LENGTH, combined.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            }
            secretCache.putIfAbsent(key, decrypted) ?: decrypted
        } catch (_: Exception) {
            // Do not permanently cache "" on transient Keystore errors so the next read can recover.
            ""
        }
    }

    fun removeSecret(key: String) {
        secretCache[key] = ""
        prefs.edit().remove(key).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        cachedKey?.let { return it }
        synchronized(keyLock) {
            cachedKey?.let { return it }
            val ks = keyStore ?: KeyStore.getInstance(KEYSTORE_PROVIDER).apply {
                load(null)
                keyStore = this
            }
            val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            val key = if (existing != null) {
                existing.secretKey
            } else {
                val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
            cachedKey = key
            return key
        }
    }

    private companion object {
        const val PREFS_NAME = "slidex_secure_vault"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "slidex_master_aes256_gcm"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
    }
}
