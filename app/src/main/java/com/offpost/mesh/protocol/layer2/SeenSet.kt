package com.offpost.mesh.protocol.layer2

import com.offpost.mesh.protocol.Constants
import java.util.LinkedList

/**
 * Layer 2 seen-set. Tracks (srcId, seqNo) pairs to detect duplicate flood packets.
 * FIFO eviction, TTL-based expiry.
 */
class SeenSet {

    private data class Entry(val key: String, val insertedAt: Long)

    private val map = HashMap<String, Entry>()
    private val queue = LinkedList<Entry>()

    @Synchronized
    fun checkAndRecord(srcId: Long, seqNo: Int): Boolean {
        evictExpired()
        val key = "${srcId.toULong()}-$seqNo"
        if (map.containsKey(key)) return true
        if (map.size >= Constants.SEEN_SET_MAX) {
            val front = queue.poll()
            if (front != null) map.remove(front.key)
        }
        val entry = Entry(key, System.currentTimeMillis() / 1000L)
        map[key] = entry
        queue.add(entry)
        return false
    }

    private fun evictExpired() {
        val now = System.currentTimeMillis() / 1000L
        while (queue.isNotEmpty()) {
            val front = queue.peek() ?: break
            if (now - front.insertedAt > Constants.SEEN_SET_TTL_S) {
                queue.poll()
                map.remove(front.key)
            } else break
        }
    }

    @Synchronized
    fun size(): Int = map.size
}
