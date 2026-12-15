package com.darkflix.tv.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The [SecretBox] used by the app: an AES-256/GCM key that lives in the Android Keystore under
 * [alias], so it never leaves the device and is not part of any backup. A value sealed on another
 * device, or after the key was lost, cannot be opened and is treated as absent by the settings store.
 */
class KeystoreSecretBox(
    alias: String = DEFAULT_ALIAS,
) : SecretBox by KeySecretBox(KeystoreKey(alias)::get) {

    companion object {
        const val DEFAULT_ALIAS = "darkflix.provider-secrets"
    }
}

/** Gets or creates the Keystore key [alias]; the handle is cached after the first use. */
internal class KeystoreKey(private val alias: String) {
    @Volatile
    private var cached: SecretKey? = null

    fun get(): SecretKey = cached ?: synchronized(this) {
        cached ?: loadOrCreate().also { cached = it }
    }

    private fun loadOrCreate(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = try {
            keyStore.getKey(alias, null) as? SecretKey
        } catch (_: UnrecoverableKeyException) {
            // The key can no longer be used (lock screen reset, restored image): old values are lost anyway.
            keyStore.deleteEntry(alias)
            null
        }
        return existing ?: generate()
    }

    private fun generate(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(KEY_SIZE_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_SIZE_BITS = 256
    }
}
