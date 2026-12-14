package au.tenon.booth.core.flow

import java.security.SecureRandom

/**
 * Session ids go in the gallery QR, so they must be short (small QR), unguessable (guests can't
 * browse each other's photos) and easy to read out to staff. 10 Crockford base32 characters = 50 bits.
 */
object SessionIds {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()

    fun new(length: Int = 10): String = buildString { repeat(length) { append(ALPHABET[random.nextInt(32)]) } }

    fun isValid(id: String) = id.length in 8..16 && id.all { it in ALPHABET }
}
