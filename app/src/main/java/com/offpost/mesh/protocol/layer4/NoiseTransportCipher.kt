package com.offpost.mesh.protocol.layer4

import com.southernstorm.noise.protocol.CipherState

/**
 * Wrapper around noise-java's CipherState for use in the transport phase.
 * Provides encryptWithAd / decryptWithAd matching the Noise spec interface.
 */
class NoiseTransportCipher(private val cs: CipherState) {

    val macLength: Int get() = cs.macLength

    /**
     * Encrypt [plaintext] with empty or provided [ad].
     * Returns ciphertext || tag (plaintext.size + macLength bytes).
     */
    fun encryptWithAd(ad: ByteArray, plaintext: ByteArray): ByteArray {
        val output = ByteArray(plaintext.size + cs.macLength)
        cs.encryptWithAd(ad, plaintext, 0, output, 0, plaintext.size)
        return output
    }

    /**
     * Decrypt [ciphertext] (including tag). Throws on authentication failure.
     * Returns plaintext (ciphertext.size - macLength bytes).
     */
    fun decryptWithAd(ad: ByteArray, ciphertext: ByteArray): ByteArray {
        require(ciphertext.size >= cs.macLength) { "Ciphertext too short" }
        val output = ByteArray(ciphertext.size - cs.macLength)
        cs.decryptWithAd(ad, ciphertext, 0, output, 0, ciphertext.size)
        return output
    }
}
