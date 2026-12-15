package com.darkflix.tv.core

import javax.crypto.SecretKey

/**
 * Seals a secret into a self-describing string for storage and opens it again.
 * The sealed form starts with [PREFIX], so a stored value can be told apart from legacy plaintext.
 */
interface SecretBox {
    /** Encrypts [plain]. Throws if the key is unavailable: callers must never fall back to plaintext. */
    fun seal(plain: String): String

    /** Decrypts a value made by [seal]. Throws if the value is malformed, tampered with or the key is lost. */
    fun open(sealed: String): String

    companion object {
        /** Marks an encrypted value and its format version: `enc:v1:<iv>:<ciphertext>`. */
        const val PREFIX = "enc:v1:"

        fun isSealed(value: String): Boolean = value.startsWith(PREFIX)
    }
}

/** [SecretBox] over [SecretCipher]; the key comes from [keyProvider] on every call (Keystore handle or test key). */
class KeySecretBox(private val keyProvider: () -> SecretKey) : SecretBox {
    override fun seal(plain: String): String = SecretBox.PREFIX + SecretCipher.encrypt(plain, keyProvider())

    override fun open(sealed: String): String {
        require(SecretBox.isSealed(sealed)) { "Not an encrypted value" }
        return SecretCipher.decrypt(sealed.removePrefix(SecretBox.PREFIX), keyProvider())
    }
}
