package com.darkflix.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec

class SecretCipherTest {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val otherKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")

    @Test
    fun `encrypts and decrypts without keeping the plaintext`() {
        val token = "tmdb-read-token-example"

        val encrypted = SecretCipher.encrypt(token, key)

        assertFalse(encrypted.contains(token))
        assertEquals(token, SecretCipher.decrypt(encrypted, key))
    }

    @Test
    fun `round trips non ascii text`() {
        val text = "clé d’API — été ✓"
        assertEquals(text, SecretCipher.decrypt(SecretCipher.encrypt(text, key), key))
    }

    @Test
    fun `uses a fresh iv every time and rejects a tampered ciphertext`() {
        val first = SecretCipher.encrypt("same-token", key)
        val second = SecretCipher.encrypt("same-token", key)

        assertNotEquals(first, second)
        assertNotEquals(first.substringBefore(':'), second.substringBefore(':'))
        assertEquals(24, first.substringBefore(':').length)
        val tampered = first.dropLast(1) + if (first.last() == '0') "1" else "0"
        assertThrows(AEADBadTagException::class.java) { SecretCipher.decrypt(tampered, key) }
    }

    @Test
    fun `rejects the wrong key`() {
        val encrypted = SecretCipher.encrypt("token", key)
        assertThrows(AEADBadTagException::class.java) { SecretCipher.decrypt(encrypted, otherKey) }
    }

    @Test
    fun `rejects malformed payloads`() {
        listOf("", "nocolon", "zz:00", "00:11:22", "0011:zz", "abc:def").forEach { payload ->
            assertThrows(payload, IllegalArgumentException::class.java) { SecretCipher.decrypt(payload, key) }
        }
    }

    @Test
    fun `secret box adds a version prefix and opens its own values only`() {
        val box = KeySecretBox { key }
        val sealed = box.seal("abc")

        assertTrue(SecretBox.isSealed(sealed))
        assertTrue(sealed.startsWith("enc:v1:"))
        assertEquals("abc", box.open(sealed))
        assertThrows(IllegalArgumentException::class.java) { box.open("abc") }
        assertThrows(AEADBadTagException::class.java) { KeySecretBox { otherKey }.open(sealed) }
    }
}
