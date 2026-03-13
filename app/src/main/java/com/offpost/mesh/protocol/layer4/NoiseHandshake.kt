package com.offpost.mesh.protocol.layer4

import com.southernstorm.noise.protocol.HandshakeState

/**
 * Thin wrapper around noise-java's HandshakeState for Noise_XX_25519_ChaChaPoly_BLAKE2s.
 *
 * Pattern:
 *   -> e
 *   <- e, ee, s, es
 *   -> s, se
 *
 * Usage:
 *  - Initiator: writeMessage() → msg1; readMessage(msg2); writeMessage() → msg3; finalize()
 *  - Responder: readMessage(msg1); writeMessage() → msg2; readMessage(msg3); finalize()
 */
class NoiseHandshake(val role: Role, private val staticKeyPair: KeyPair) {

    enum class Role { INITIATOR, RESPONDER }

    data class KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)

    data class HandshakeResult(
        val sendCs: NoiseTransportCipher,
        val recvCs: NoiseTransportCipher,
        val remoteStaticKey: ByteArray
    )

    companion object {
        const val PROTOCOL_NAME = "Noise_XX_25519_ChaChaPoly_BLAKE2s"

        fun generateKeyPair(): KeyPair {
            val hs = HandshakeState(PROTOCOL_NAME, HandshakeState.INITIATOR)
            hs.localKeyPair.generateKeyPair()
            val priv = ByteArray(hs.localKeyPair.privateKeyLength)
            val pub = ByteArray(hs.localKeyPair.publicKeyLength)
            hs.localKeyPair.getPrivateKey(priv, 0)
            hs.localKeyPair.getPublicKey(pub, 0)
            hs.destroy()
            return KeyPair(priv, pub)
        }
    }

    private val hs: HandshakeState = run {
        val roleConst = if (role == Role.INITIATOR) HandshakeState.INITIATOR else HandshakeState.RESPONDER
        val h = HandshakeState(PROTOCOL_NAME, roleConst)
        // For Curve25519, setPrivateKey() automatically derives the public key and sets
        // hasPublicKey = true. Calling setPublicKey() afterwards clears hasPrivateKey,
        // which causes noise-java to throw "Local static key required" when the handshake
        // tries to use the static key in DH operations.
        h.localKeyPair.setPrivateKey(staticKeyPair.privateKey, 0)
        h.start()
        h
    }

    /** Write the next handshake message (no payload). */
    fun writeMessage(): ByteArray {
        val buf = ByteArray(512)
        val len = hs.writeMessage(buf, 0, null, 0, 0)
        return buf.copyOf(len)
    }

    /** Read an incoming handshake message. */
    fun readMessage(msg: ByteArray) {
        val payload = ByteArray(maxOf(msg.size, 1))
        hs.readMessage(msg, 0, msg.size, payload, 0)
    }

    /** True if the library wants us to write the next message. */
    fun needsWrite(): Boolean = hs.action == HandshakeState.WRITE_MESSAGE

    /** True when handshake is complete and finalize() can be called. */
    fun isComplete(): Boolean = hs.action == HandshakeState.SPLIT

    /**
     * Finalize after SPLIT state. Returns asymmetric send/receive CipherStates.
     * c0 = initiator→responder, c1 = responder→initiator (Noise spec §7.3).
     */
    fun finalize(): HandshakeResult {
        check(isComplete()) { "Handshake not complete (action=${hs.action})" }
        // split() returns CipherStatePair; noise-java assigns sender/receiver per role internally
        val pair = hs.split()

        val remoteStatic = ByteArray(hs.remotePublicKey.publicKeyLength)
        hs.remotePublicKey.getPublicKey(remoteStatic, 0)

        return HandshakeResult(
            sendCs = NoiseTransportCipher(pair.sender),
            recvCs = NoiseTransportCipher(pair.receiver),
            remoteStaticKey = remoteStatic
        )
    }

    fun destroy() = hs.destroy()
}
