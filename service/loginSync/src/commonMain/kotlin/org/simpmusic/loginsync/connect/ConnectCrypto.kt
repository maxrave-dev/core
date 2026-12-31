package org.simpmusic.loginsync.connect

import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.simpmusic.loginsync.LoginSyncCipher
import org.simpmusic.loginsync.secureRandomBytes

/**
 * Keys for SimpMusic Connect.
 *
 * The user's devices share one *connect code* — 16 characters of Crockford base32 (80 random bits),
 * shown on the first device and typed on the others. Everything else is derived from it:
 *
 * - the **group key** (PBKDF2-HMAC-SHA256), which seals every message end to end, so the relay only
 *   ever forwards ciphertext;
 * - the **group id** (a SHA-256 of the key), which is all the relay sees and which cannot be turned
 *   back into the key.
 *
 * The code is typed rather than derived from the YouTube account on purpose: an account's channel id
 * is public, so a key derived from it alone would let anyone who knows the channel drive the player.
 */
object ConnectCrypto {
    const val KEY_BYTES = 32
    const val CODE_LENGTH = 16

    /** Crockford base32: no I, L, O or U, so a code read aloud or copied by hand survives. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val PBKDF2_ITERATIONS = 50_000
    private val SALT = "simpmusic-connect-v1".encodeUtf8()
    private val AAD = "simpmusic-connect-msg-v1".encodeToByteArray()

    /** A fresh random code, grouped for reading: `ABCD-EFGH-JKMN-PQRS`. */
    fun newCode(): String {
        val random = secureRandomBytes(CODE_LENGTH)
        val raw = CharArray(CODE_LENGTH) { ALPHABET[(random[it].toInt() and 0xFF) % ALPHABET.length] }
        return format(raw.concatToString())
    }

    /**
     * The canonical 16-character form of whatever the user typed, or null when it is not a code.
     *
     * Forgiving the way Crockford intends: case, spaces and dashes are ignored, and the letters a hand
     * confuses with digits are read as those digits.
     */
    fun normalizeCode(input: String): String? {
        val cleaned =
            input
                .uppercase()
                .filter { it.isLetterOrDigit() }
                .map {
                    when (it) {
                        'O' -> '0'
                        'I', 'L' -> '1'
                        else -> it
                    }
                }.joinToString("")
        if (cleaned.length != CODE_LENGTH || cleaned.any { it !in ALPHABET }) return null
        return cleaned
    }

    fun format(code: String): String = code.chunked(4).joinToString("-")

    /** PBKDF2-HMAC-SHA256 with one output block, which is exactly [KEY_BYTES] long. */
    fun deriveKey(normalizedCode: String): ByteArray {
        val password = normalizedCode.encodeUtf8()
        var u = (SALT.toByteArray() + byteArrayOf(0, 0, 0, 1)).toByteString().hmacSha256(password)
        val result = u.toByteArray()
        repeat(PBKDF2_ITERATIONS - 1) {
            u = u.hmacSha256(password)
            val bytes = u.toByteArray()
            for (i in result.indices) result[i] = (result[i].toInt() xor bytes[i].toInt()).toByte()
        }
        return result
    }

    /** What the relay knows the group by: 64 hex characters that say nothing about the key. */
    fun groupId(key: ByteArray): String = (key.toByteString() + "group-id".encodeUtf8()).sha256().hex()

    fun seal(
        key: ByteArray,
        plain: ByteArray,
    ): ByteArray = LoginSyncCipher.seal(key, AAD, plain)

    /** Null for anything not sealed with [key]: another group, a corrupted frame, or a forgery. */
    fun open(
        key: ByteArray,
        sealed: ByteArray,
    ): ByteArray? = LoginSyncCipher.open(key, AAD, sealed)

    /** A random id for this install, safe for the relay's `[A-Za-z0-9_-]{1,64}`. */
    fun newDeviceId(): String = secureRandomBytes(12).toByteString().hex()

    private operator fun ByteString.plus(other: ByteString): ByteString = (toByteArray() + other.toByteArray()).toByteString()
}
