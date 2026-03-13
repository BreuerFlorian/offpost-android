package com.offpost.mesh.protocol

import android.util.Log
import com.offpost.mesh.protocol.layer1.BeaconManager
import com.offpost.mesh.protocol.layer1.NeighborTable
import com.offpost.mesh.protocol.layer2.FloodRouter
import com.offpost.mesh.protocol.layer3.Fragmenter
import com.offpost.mesh.protocol.layer3.Reassembler
import com.offpost.mesh.protocol.layer4.NoiseHandshake
import com.offpost.mesh.protocol.layer4.NoiseSession
import kotlinx.coroutines.CoroutineScope

private const val TAG = "MeshNode"

/**
 * Top-level protocol orchestrator. Wires together all four layers.
 *
 * [onSendFrame] — physically transmit a BLE frame to all neighbors
 * [onMessage]   — decrypted application message arrived
 * [onBeacon]    — beacon received from a nearby node
 */
class MeshNode(
    private val onSendFrame: (ByteArray) -> Unit,
    private val onMessage: (srcId: Long, plaintext: ByteArray) -> Unit,
    private val onBeacon: (nodeId: Long, rssi: Int) -> Unit = { _, _ -> },
    private val onSessionEstablished: (nodeId: Long) -> Unit = { _ -> }
) {
    val identity = NodeIdentity()
    val neighborTable = NeighborTable()

    private val floodRouter = FloodRouter()
    private val reassembler = Reassembler()

    private var floodSeqNo: Int = 0   // u8, wraps mod 256
    private var msgIdCounter: Int = 0 // u8, wraps mod 256

    private val sessions = HashMap<Long, NoiseSession>()
    private val pendingHandshakes = HashMap<Long, NoiseHandshake>()

    val staticKeyPair: NoiseHandshake.KeyPair = NoiseHandshake.generateKeyPair()

    val beaconManager = BeaconManager(
        identity = identity,
        neighborTable = neighborTable,
        onSendBeacon = { onSendFrame(it) },
        onBeaconReceived = { nodeId, rssi -> onBeacon(nodeId, rssi) }
    )

    fun start(scope: CoroutineScope) = beaconManager.start(scope)
    fun stop() = beaconManager.stop()

    // ─────────────────────────────────────────────────────────
    // SEND PATH
    // ─────────────────────────────────────────────────────────

    fun sendMessage(dstId: Long, plaintext: ByteArray) {
        val session = sessions[dstId]
        if (session == null && dstId != Constants.BROADCAST_ADDRESS) {
            val msg1 = initiateHandshake(dstId)
            floodRaw(dstId, msg1)
            Log.d(TAG, "Initiated handshake with ${dstId.toULong().toString(16)}")
            return // caller must retry after session is established
        }
        val payload = session?.encrypt(plaintext) ?: plaintext
        floodPayload(dstId, payload)
    }

    private fun floodPayload(dstId: Long, data: ByteArray) {
        val msgId = nextMsgId()
        for (frag in Fragmenter.fragment(data, msgId)) {
            val topo = WireFormats.TopologyHeader(
                srcId = identity.nodeId, dstId = dstId,
                ttl = Constants.TTL_MAX, type = Constants.FRAME_TYPE_FLOOD,
                seqNo = nextSeqNo()
            )
            onSendFrame(WireFormats.encodeFloodFrame(WireFormats.FloodFrame(topo, frag.header, frag.payload)))
        }
    }

    /** Flood raw (unencrypted) bytes — used for handshake relay. */
    private fun floodRaw(dstId: Long, data: ByteArray) = floodPayload(dstId, data)

    // ─────────────────────────────────────────────────────────
    // RECEIVE PATH
    // ─────────────────────────────────────────────────────────

    fun onFrame(data: ByteArray, rssi: Int = 0) {
        try {
            when (WireFormats.dispatchFrameType(data)) {
                WireFormats.FrameType.BEACON -> beaconManager.onReceive(data, rssi)
                WireFormats.FrameType.FLOOD, WireFormats.FrameType.FLOOD_ACK -> onFloodFrame(data)
                WireFormats.FrameType.UNKNOWN -> { /* discard */ }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Frame error: ${e.message}")
        }
    }

    private fun onFloodFrame(data: ByteArray) {
        val frame = WireFormats.decodeFloodFrame(data) ?: return
        val topo = frame.topology

        if (topo.srcId == identity.nodeId) return

        val decision = floodRouter.decide(topo.srcId, topo.seqNo, topo.ttl)

        if (!decision.alreadySeen) {
            val isForUs = topo.dstId == identity.nodeId || topo.dstId == Constants.BROADCAST_ADDRESS
            if (isForUs) {
                val complete = reassembler.ingest(topo.srcId, frame.fragment, frame.payload)
                if (complete != null) deliverPayload(topo.srcId, complete)
            }
        }

        if (decision.forward && topo.ttl > 1) {
            val forwarded = WireFormats.encodeFloodFrame(frame.copy(topology = topo.copy(ttl = topo.ttl - 1)))
            onSendFrame(forwarded)
        }
    }

    private fun deliverPayload(srcId: Long, payload: ByteArray) {
        val srcHex = srcId.toULong().toString(16)
        val session = sessions[srcId]
        if (session != null) {
            try {
                onMessage(srcId, session.decrypt(payload))
            } catch (e: SecurityException) {
                Log.e(TAG, "Decrypt failed from $srcHex: ${e.message}")
            }
        } else {
            Log.d(TAG, "Handshake data from $srcHex: ${payload.size}B")
            val reply = handleHandshakeMessage(srcId, payload)
            if (reply != null) {
                Log.d(TAG, "Sending handshake reply to $srcHex: ${reply.size}B")
                floodRaw(srcId, reply)
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // HANDSHAKE
    // ─────────────────────────────────────────────────────────

    private fun initiateHandshake(remoteNodeId: Long): ByteArray {
        val hs = NoiseHandshake(NoiseHandshake.Role.INITIATOR, staticKeyPair)
        val msg1 = hs.writeMessage()
        pendingHandshakes[remoteNodeId] = hs
        return msg1
    }

    private fun handleHandshakeMessage(remoteNodeId: Long, message: ByteArray): ByteArray? {
        val pending = pendingHandshakes[remoteNodeId]

        // Responder restart detection: pending responder waiting for msg3 (64 B) but got 32 B → reset
        if (pending != null && pending.role == NoiseHandshake.Role.RESPONDER
            && pending.needsRead() && message.size == 32) {
            pending.destroy()
            pendingHandshakes.remove(remoteNodeId)
            return handleHandshakeMessage(remoteNodeId, message) // recurse as new responder
        }

        val hs = if (pending == null) {
            // We are responder — this is msg1
            NoiseHandshake(NoiseHandshake.Role.RESPONDER, staticKeyPair)
                .also { pendingHandshakes[remoteNodeId] = it }
        } else {
            pending
        }

        hs.readMessage(message)

        if (hs.isComplete()) {
            val result = hs.finalize()
            sessions[remoteNodeId] = NoiseSession(result.sendCs, result.recvCs, result.remoteStaticKey)
            pendingHandshakes.remove(remoteNodeId)
            Log.i(TAG, "Session established with ${remoteNodeId.toULong().toString(16)}")
            onSessionEstablished(remoteNodeId)
            return null
        }

        if (hs.needsWrite()) {
            val reply = hs.writeMessage()
            if (hs.isComplete()) {
                val result = hs.finalize()
                sessions[remoteNodeId] = NoiseSession(result.sendCs, result.recvCs, result.remoteStaticKey)
                pendingHandshakes.remove(remoteNodeId)
                Log.i(TAG, "Session established with ${remoteNodeId.toULong().toString(16)}")
                onSessionEstablished(remoteNodeId)
            }
            return reply
        }

        return null
    }

    // ─────────────────────────────────────────────────────────
    // HELPERS
    // ─────────────────────────────────────────────────────────

    private fun nextSeqNo(): Int = floodSeqNo.also { floodSeqNo = (floodSeqNo + 1) and 0xFF }
    private fun nextMsgId(): Int = msgIdCounter.also { msgIdCounter = (msgIdCounter + 1) and 0xFF }

    fun hasSession(nodeId: Long): Boolean = sessions.containsKey(nodeId)
    fun sessionCount(): Int = sessions.size

    /** Remote static key from the Noise handshake, or null if no session. */
    fun getSessionRemoteKey(nodeId: Long): ByteArray? = sessions[nodeId]?.remoteStaticKey

    /** Proactively initiate a handshake with [remoteNodeId] if none is pending or active. */
    fun connect(remoteNodeId: Long) {
        if (sessions.containsKey(remoteNodeId) || pendingHandshakes.containsKey(remoteNodeId)) return
        Log.d(TAG, "Connecting to ${remoteNodeId.toULong().toString(16)}")
        val msg1 = initiateHandshake(remoteNodeId)
        floodRaw(remoteNodeId, msg1)
    }
}

/** Extension to check if a NoiseHandshake is waiting for a read (non-public library API workaround). */
private fun NoiseHandshake.needsRead(): Boolean = !needsWrite() && !isComplete()
