package com.darkflix.tv.core

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256/GCM encryption of short secrets (API tokens), with the key injected so it is testable on the JVM.
 *
 * The payload is `<iv>:<ciphertext>`, both in hex. The IV (12 random bytes) is drawn by the cipher for
 * every call, so encrypting the same text twice never gives the same payload. GCM authenticates the data:
 * a modified payload fails with [javax.crypto.AEADBadTagException] instead of yielding garbage.
 */
object SecretCipher {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BITS = 128
    private const val IV_LENGTH_BYTES = 12

    /** Encrypts [plain] with [key]. Throws [GeneralSecurityException] if the key is unusable. */
    fun encrypt(plain: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        if (iv.size != IV_LENGTH_BYTES) throw GeneralSecurityException("Unexpected AES-GCM IV size")
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return "${iv.toHex()}:${encrypted.toHex()}"
    }

    /**
     * Decrypts a payload made by [encrypt].
     * Throws [IllegalArgumentException] for a malformed payload and [GeneralSecurityException]
     * (including [javax.crypto.AEADBadTagException]) for a wrong key or a tampered payload.
     */
    fun decrypt(payload: String, key: SecretKey): String {
        val parts = payload.split(':')
        require(parts.size == 2) { "Invalid encrypted payload" }
        val iv = parts[0].fromHex()
        require(iv.size == IV_LENGTH_BYTES) { "Invalid encrypted payload" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        return cipher.doFinal(parts[1].fromHex()).toString(Charsets.UTF_8)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun String.fromHex(): ByteArray {
        require(length % 2 == 0 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Invalid encrypted payload"
        }
        return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
