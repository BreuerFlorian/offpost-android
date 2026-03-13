package com.offpost.mesh.protocol.layer1

import com.offpost.mesh.protocol.Constants
import com.offpost.mesh.protocol.NodeIdentity
import com.offpost.mesh.protocol.WireFormats
import kotlinx.coroutines.*
import kotlin.random.Random

/**
 * Layer 1 beacon manager. Transmits BEACONs at jittered intervals and processes received ones.
 */
class BeaconManager(
    private val identity: NodeIdentity,
    private val neighborTable: NeighborTable,
    private val onSendBeacon: (ByteArray) -> Unit,
    private val onBeaconReceived: (nodeId: Long, rssi: Int) -> Unit
) {
    private var beaconSeqNo: Int = 0
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job = scope.launch {
            while (isActive) {
                sendBeacon()
                val jitterMs = Random.nextLong(-Constants.BEACON_JITTER_S * 1000, Constants.BEACON_JITTER_S * 1000)
                delay(Constants.BEACON_INTERVAL_S * 1000 + jitterMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun sendBeacon() {
        val beacon = WireFormats.Beacon(
            nodeId = identity.nodeId,
            seqNo = beaconSeqNo,
            epoch = identity.epoch,
            hopCount = 0,
            ttl = Constants.TTL_MAX
        )
        beaconSeqNo = (beaconSeqNo + 1) and 0xFFFF
        onSendBeacon(WireFormats.encodeBeacon(beacon))
    }

    fun onReceive(data: ByteArray, rssi: Int) {
        val beacon = WireFormats.decodeBeacon(data) ?: return
        if (beacon.nodeId == identity.nodeId) return // own beacon
        neighborTable.update(beacon.nodeId, rssi, beacon.epoch)
        onBeaconReceived(beacon.nodeId, rssi)
    }
}
