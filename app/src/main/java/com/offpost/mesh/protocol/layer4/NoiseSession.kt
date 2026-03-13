package com.offpost.mesh.protocol.layer4

import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Noise transport session after handshake completion.
 *
 * Wire format per encrypted fragment payload (spec §9.5):
 *   [ Nonce (8 B, u64 BE) ][ ChaCha20-Poly1305 ciphertext + tag ]
 *
 * AEAD additional data is empty in transport phase.
 */
class NoiseSession(
    private val sendCs: NoiseTransportCipher,
    private val recvCs: NoiseTransportCipher,
    val remoteStaticKey: ByteArray
) {
    private var sendNonce: Long = 0L
    private var recvNonce: Long = 0L

    private val emptyAd = ByteArray(0)

    /** Encrypt [plaintext] → [nonce (8 B)] || [ciphertext + tag] */
    fun encrypt(plaintext: ByteArray): ByteArray {
        val nonceBuf = ByteBuffer.allocate(8).putLong(sendNonce).array()
        sendNonce++
        val ciphertext = sendCs.encryptWithAd(emptyAd, plaintext)
        return nonceBuf + ciphertext
    }

    companion object {
        /**
         * Compute an 8-byte safety number from both static public keys.
         * Keys are sorted before hashing so the result is identical on both sides.
         * Returns 4 groups of 4 uppercase hex chars: "A1B2 C3D4 E5F6 0A1B"
         */
        fun computeSafetyNumber(keyA: ByteArray, keyB: ByteArray): String {
            val cmp = keyA.zip(keyB).firstOrNull { (a, b) -> a != b }
            val (first, second) = if (cmp == null ||
                (cmp.first.toInt() and 0xFF) <= (cmp.second.toInt() and 0xFF))
                Pair(keyA, keyB) else Pair(keyB, keyA)
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(first)
            val hash = digest.digest(second)
            return (0 until 4).joinToString(" ") { i ->
                hash.slice(i * 2 until i * 2 + 2).joinToString("") { "%02X".format(it) }
            }
        }
    }

    /** Decrypt a transport frame. Throws on replay or authentication failure. */
    fun decrypt(frame: ByteArray): ByteArray {
        require(frame.size >= 8) { "Frame too short" }
        val nonce = ByteBuffer.wrap(frame, 0, 8).long
        val ciphertext = frame.copyOfRange(8, frame.size)

        if (nonce < recvNonce) throw SecurityException("Replay: nonce out of order ($nonce < $recvNonce)")
        recvNonce = nonce + 1

        return recvCs.decryptWithAd(emptyAd, ciphertext)
    }
}
