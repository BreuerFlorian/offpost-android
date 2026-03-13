package com.offpost.mesh.protocol.layer1

import com.offpost.mesh.protocol.Constants

/**
 * Layer 1 neighbor table. Capacity MAX_NEIGHBORS (32), entries expire after NEIGHBOR_EXPIRY_S.
 */
class NeighborTable {

    data class Entry(
        val nodeId: Long,
        var lastRssi: Int,
        var lastSeen: Long,   // unix seconds
        var epoch: Long
    )

    private val entries = LinkedHashMap<Long, Entry>()

    @Synchronized
    fun update(nodeId: Long, rssi: Int, epoch: Long) {
        evictStale()
        val existing = entries[nodeId]
        if (existing != null && existing.epoch != epoch) {
            // Remote node restarted
            entries.remove(nodeId)
        }
        if (!entries.containsKey(nodeId) && entries.size >= Constants.MAX_NEIGHBORS) {
            // Evict oldest by lastSeen
            val oldest = entries.values.minByOrNull { it.lastSeen }
            if (oldest != null) entries.remove(oldest.nodeId)
        }
        val now = System.currentTimeMillis() / 1000L
        entries[nodeId] = Entry(nodeId, rssi, now, epoch)
    }

    @Synchronized
    fun getAll(): List<Entry> {
        evictStale()
        return entries.values.toList()
    }

    @Synchronized
    fun contains(nodeId: Long): Boolean {
        evictStale()
        return entries.containsKey(nodeId)
    }

    @Synchronized
    fun size(): Int {
        evictStale()
        return entries.size
    }

    private fun evictStale() {
        val now = System.currentTimeMillis() / 1000L
        val stale = entries.values.filter { now - it.lastSeen > Constants.NEIGHBOR_EXPIRY_S }
        stale.forEach { entries.remove(it.nodeId) }
    }
}
