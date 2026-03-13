package com.offpost.mesh.protocol

import java.nio.ByteBuffer

/**
 * Encode/decode helpers for all wire formats.
 * All multi-byte integers are big-endian unless noted.
 */
object WireFormats {

    // ──────────────────────────────────────────────
    // BEACON (18 bytes)
    // ──────────────────────────────────────────────

    data class Beacon(
        val nodeId: Long,
        val seqNo: Int,   // u16
        val epoch: Long,  // u32
        val hopCount: Int,
        val ttl: Int
    )

    fun encodeBeacon(b: Beacon): ByteArray {
        val buf = ByteBuffer.allocate(Constants.BEACON_SIZE)
        buf.put(Constants.FRAME_TYPE_BEACON)
        buf.putLong(b.nodeId)
        buf.putShort(b.seqNo.toShort())
        buf.putInt(b.epoch.toInt())
        buf.put(b.hopCount.toByte())
        buf.put(b.ttl.toByte())
        buf.put(0x00)
        return buf.array()
    }

    fun decodeBeacon(data: ByteArray): Beacon? {
        if (data.size < Constants.BEACON_SIZE) return null
        if (data[0] != Constants.FRAME_TYPE_BEACON) return null
        val buf = ByteBuffer.wrap(data)
        buf.get() // type
        val nodeId = buf.long
        val seqNo = buf.short.toInt() and 0xFFFF
        val epoch = buf.int.toLong() and 0xFFFFFFFFL
        val hopCount = buf.get().toInt() and 0xFF
        val ttl = buf.get().toInt() and 0xFF
        return Beacon(nodeId, seqNo, epoch, hopCount, ttl)
    }

    // ──────────────────────────────────────────────
    // TOPOLOGY HEADER (19 bytes)
    // ──────────────────────────────────────────────

    data class TopologyHeader(
        val srcId: Long,
        val dstId: Long,
        val ttl: Int,
        val type: Byte,
        val seqNo: Int  // u8
    )

    fun encodeTopologyHeader(h: TopologyHeader): ByteArray {
        val buf = ByteBuffer.allocate(Constants.TOPOLOGY_HEADER_SIZE)
        buf.putLong(h.srcId)
        buf.putLong(h.dstId)
        buf.put(h.ttl.toByte())
        buf.put(h.type)
        buf.put(h.seqNo.toByte())
        return buf.array()
    }

    fun decodeTopologyHeader(data: ByteArray, offset: Int = 0): TopologyHeader? {
        if (data.size - offset < Constants.TOPOLOGY_HEADER_SIZE) return null
        val buf = ByteBuffer.wrap(data, offset, Constants.TOPOLOGY_HEADER_SIZE)
        val srcId = buf.long
        val dstId = buf.long
        val ttl = buf.get().toInt() and 0xFF
        val type = buf.get()
        val seqNo = buf.get().toInt() and 0xFF
        return TopologyHeader(srcId, dstId, ttl, type, seqNo)
    }

    // ──────────────────────────────────────────────
    // FRAGMENT HEADER (4 bytes)
    // ──────────────────────────────────────────────

    data class FragmentHeader(
        val msgId: Int,     // u8
        val fragIdx: Int,   // u8
        val totalFrag: Int, // u8
        val flags: Int      // u8; bit0 = MORE_FRAGMENTS
    ) {
        val moreFragments: Boolean get() = (flags and 0x01) != 0
    }

    fun encodeFragmentHeader(h: FragmentHeader): ByteArray {
        return byteArrayOf(
            h.msgId.toByte(),
            h.fragIdx.toByte(),
            h.totalFrag.toByte(),
            h.flags.toByte()
        )
    }

    fun decodeFragmentHeader(data: ByteArray, offset: Int = 0): FragmentHeader? {
        if (data.size - offset < Constants.FRAG_HEADER_SIZE) return null
        return FragmentHeader(
            msgId = data[offset].toInt() and 0xFF,
            fragIdx = data[offset + 1].toInt() and 0xFF,
            totalFrag = data[offset + 2].toInt() and 0xFF,
            flags = data[offset + 3].toInt() and 0xFF
        )
    }

    // ──────────────────────────────────────────────
    // Full FLOOD frame
    // ──────────────────────────────────────────────

    data class FloodFrame(
        val topology: TopologyHeader,
        val fragment: FragmentHeader,
        val payload: ByteArray
    )

    fun encodeFloodFrame(f: FloodFrame): ByteArray {
        val topBytes = encodeTopologyHeader(f.topology)
        val fragBytes = encodeFragmentHeader(f.fragment)
        return topBytes + fragBytes + f.payload
    }

    fun decodeFloodFrame(data: ByteArray): FloodFrame? {
        val topology = decodeTopologyHeader(data, 0) ?: return null
        val fragOffset = Constants.TOPOLOGY_HEADER_SIZE
        val fragment = decodeFragmentHeader(data, fragOffset) ?: return null
        val payloadOffset = fragOffset + Constants.FRAG_HEADER_SIZE
        if (payloadOffset > data.size) return null
        val payload = data.copyOfRange(payloadOffset, data.size)
        return FloodFrame(topology, fragment, payload)
    }

    // ──────────────────────────────────────────────
    // Frame dispatch
    // ──────────────────────────────────────────────

    enum class FrameType { BEACON, FLOOD, FLOOD_ACK, UNKNOWN }

    fun dispatchFrameType(data: ByteArray): FrameType {
        if (data.isEmpty()) return FrameType.UNKNOWN
        if (data[0] == Constants.FRAME_TYPE_BEACON && data.size <= Constants.BEACON_SIZE) {
            return FrameType.BEACON
        }
        if (data.size >= Constants.TOPOLOGY_HEADER_SIZE) {
            return when (data[17]) {
                Constants.FRAME_TYPE_FLOOD -> FrameType.FLOOD
                Constants.FRAME_TYPE_FLOOD_ACK -> FrameType.FLOOD_ACK
                else -> FrameType.UNKNOWN
            }
        }
        return FrameType.UNKNOWN
    }
}
