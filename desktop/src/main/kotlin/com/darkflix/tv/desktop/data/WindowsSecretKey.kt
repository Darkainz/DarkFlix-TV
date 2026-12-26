package com.darkflix.tv.desktop.data

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The key that encrypts the TMDB token and the other secrets. It is stored in [file] protected by
 * Windows (DPAPI), so only this Windows account on this PC can read it back. If it cannot be read, a new
 * key is made: the old values are then treated as absent and typed again.
 */
class WindowsSecretKey(
    private val file: File,
    private val protect: (ByteArray) -> ByteArray = Crypt32Util::cryptProtectData,
    private val unprotect: (ByteArray) -> ByteArray = Crypt32Util::cryptUnprotectData,
) {
    private var cached: SecretKey? = null

    @Synchronized
    fun get(): SecretKey = cached ?: SecretKeySpec(load() ?: create(), "AES").also { cached = it }

    private fun load(): ByteArray? =
        if (file.isFile) runCatching { unprotect(file.readBytes()) }.getOrNull()?.takeIf { it.size == KEY_BYTES } else null

    private fun create(): ByteArray {
        val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        file.parentFile.mkdirs()
        file.writeBytes(protect(bytes))
        return bytes
    }

    private companion object {
        const val KEY_BYTES = 32
    }
}
