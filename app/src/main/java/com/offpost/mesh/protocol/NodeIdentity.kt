package com.offpost.mesh.protocol

import java.nio.ByteBuffer
import java.util.UUID

/**
 * Holds the node's ephemeral identity for one boot session.
 * NodeID = BigEndian_u64(BLAKE3(UUIDv4_bytes)[0..8])
 */
class NodeIdentity {
    val nodeId: Long
    val bootTimeMs: Long = System.currentTimeMillis()

    init {
        val uuid = UUID.randomUUID()
        val uuidBytes = ByteBuffer.allocate(16).apply {
            putLong(uuid.mostSignificantBits)
            putLong(uuid.leastSignificantBits)
        }.array()

        val hashBytes = Blake3.hash(uuidBytes)
        nodeId = ByteBuffer.wrap(hashBytes, 0, 8).long // big-endian
    }

    val epoch: Long
        get() = (System.currentTimeMillis() - bootTimeMs) / 1000L

    val nodeIdHex: String
        get() = nodeId.toULong().toString(16).padStart(16, '0')

    override fun toString(): String = "Node(${nodeIdHex.take(8)}…)"
}
