package com.offpost.mesh.protocol.layer3

import com.offpost.mesh.protocol.Constants
import com.offpost.mesh.protocol.WireFormats

/**
 * Layer 3 fragmentation. Splits a payload into chunks of ≤ MAX_FRAGMENT_PAYLOAD bytes.
 */
object Fragmenter {

    data class Fragment(
        val header: WireFormats.FragmentHeader,
        val payload: ByteArray
    )

    /**
     * Split [data] into fragments tagged with [msgId].
     * Returns list of (FragmentHeader, chunk) pairs.
     * Throws if data is too large (> 255 × 204 bytes).
     */
    fun fragment(data: ByteArray, msgId: Int): List<Fragment> {
        val maxPayload = Constants.MAX_FRAGMENT_PAYLOAD
        val chunks = if (data.isEmpty()) {
            listOf(ByteArray(0))
        } else {
            (0 until data.size step maxPayload).map { start ->
                data.copyOfRange(start, minOf(start + maxPayload, data.size))
            }
        }

        require(chunks.size <= 255) {
            "Payload too large: ${chunks.size} fragments exceed 255 limit"
        }

        val totalFrag = chunks.size
        return chunks.mapIndexed { i, chunk ->
            val flags = if (i < totalFrag - 1) Constants.MORE_FRAGMENTS_FLAG.toInt() else 0
            Fragment(
                header = WireFormats.FragmentHeader(
                    msgId = msgId and 0xFF,
                    fragIdx = i,
                    totalFrag = totalFrag,
                    flags = flags
                ),
                payload = chunk
            )
        }
    }
}
