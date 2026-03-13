package com.offpost.mesh.protocol.layer3

import com.offpost.mesh.protocol.Constants
import com.offpost.mesh.protocol.WireFormats

/**
 * Layer 3 reassembly. Collects fragments keyed by (srcId, msgId) and returns
 * the complete payload when all fragments arrive.
 *
 * Capacity: REASSEMBLY_MAX (8) sessions.
 * Timeout: REASSEMBLY_TTL_S (5 s) from session creation.
 */
class Reassembler {

    private data class Session(
        val srcNode: Long,
        val msgId: Int,
        val totalFrag: Int,
        val received: Array<ByteArray?> = arrayOfNulls(256),
        var bitset: Long = 0L,         // supports up to 63 fragments; use BigInteger for more
        val createdAt: Long = System.currentTimeMillis() / 1000L
    ) {
        // Use a boolean array for full 256-fragment support
        val received256: Array<ByteArray?> = arrayOfNulls(256)
        val receivedBits = BooleanArray(256)
    }

    private val sessions = LinkedHashMap<String, Session>()

    private fun sessionKey(srcId: Long, msgId: Int) = "${srcId.toULong()}-$msgId"

    /**
     * Ingest a fragment. Returns the complete reassembled payload when all fragments
     * have been received, or null if reassembly is still in progress.
     */
    @Synchronized
    fun ingest(srcId: Long, fragHeader: WireFormats.FragmentHeader, payload: ByteArray): ByteArray? {
        evictExpired()
        val key = sessionKey(srcId, fragHeader.msgId)

        val session = sessions.getOrPut(key) {
            if (sessions.size >= Constants.REASSEMBLY_MAX) {
                val oldest = sessions.values.minByOrNull { it.createdAt }
                if (oldest != null) sessions.remove(sessionKey(oldest.srcNode, oldest.msgId))
            }
            Session(srcNode = srcId, msgId = fragHeader.msgId, totalFrag = fragHeader.totalFrag)
        }

        if (fragHeader.fragIdx >= session.totalFrag) return null
        if (session.receivedBits[fragHeader.fragIdx]) return null

        session.received256[fragHeader.fragIdx] = payload
        session.receivedBits[fragHeader.fragIdx] = true

        // Check if all fragments received
        if ((0 until session.totalFrag).all { session.receivedBits[it] }) {
            sessions.remove(key)
            return (0 until session.totalFrag)
                .map { session.received256[it] ?: ByteArray(0) }
                .fold(ByteArray(0)) { acc, bytes -> acc + bytes }
        }
        return null
    }

    private fun evictExpired() {
        val now = System.currentTimeMillis() / 1000L
        val expired = sessions.values.filter { now - it.createdAt > Constants.REASSEMBLY_TTL_S }
        expired.forEach { sessions.remove(sessionKey(it.srcNode, it.msgId)) }
    }
}
