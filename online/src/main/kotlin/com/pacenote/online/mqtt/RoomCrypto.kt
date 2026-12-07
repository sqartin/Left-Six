package com.pacenote.online.mqtt

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * What the room's code turns into, so that the code itself never goes over a public broker:
 * the topic prefix ([roomId], a hash) and an AES-256-GCM key (PBKDF2 of the code), with which
 * every payload is sealed. The topic a payload is published on is its associated data, so a
 * message cannot be replayed onto another topic.
 *
 * A five-letter code is not a password: someone set on it could try every code. This keeps the
 * game's traffic from being read or forged by anyone who merely sees it go by on the broker.
 */
class RoomCrypto(code: String) {
    val code: String = code.trim().uppercase()

    /** Hex, 24 characters: the room's part of every topic. */
    val roomId: String = roomIdOf(this.code)

    private val key = SecretKeySpec(deriveKey(this.code), "AES")

    private val ciphers = ThreadLocal.withInitial { Cipher.getInstance(TRANSFORMATION) }

    /** Version byte, 12-byte random nonce, then the ciphertext with its 16-byte tag. */
    fun seal(plain: ByteArray, topic: String): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val cipher = ciphers.get()
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(topic.toByteArray(Charsets.UTF_8))
        val sealed = cipher.doFinal(plain)
        val out = ByteArray(1 + NONCE_BYTES + sealed.size)
        out[0] = VERSION
        nonce.copyInto(out, 1)
        sealed.copyInto(out, 1 + NONCE_BYTES)
        return out
    }

    /** The plaintext, or null if [data] was not sealed with this room's key for [topic], or was changed. */
    fun open(data: ByteArray, topic: String): ByteArray? {
        if (data.size < 1 + NONCE_BYTES + TAG_BITS / 8 || data[0] != VERSION) return null
        return try {
            val cipher = ciphers.get()
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, data, 1, NONCE_BYTES))
            cipher.updateAAD(topic.toByteArray(Charsets.UTF_8))
            cipher.doFinal(data, 1 + NONCE_BYTES, data.size - 1 - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION: Byte = 1
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val ITERATIONS = 10_000
        private val random = SecureRandom()

        /** Fixed per app and protocol; makes the room's hashes and keys this game's own. */
        private const val SALT = "pacenote-rally/room/v1"

        fun roomIdOf(code: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest("$SALT|topic|${code.trim().uppercase()}".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.substring(0, 24)
        }

        private fun deriveKey(code: String): ByteArray {
            val spec = PBEKeySpec(code.toCharArray(), "$SALT|key".toByteArray(Charsets.UTF_8), ITERATIONS, 256)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }
    }
}
