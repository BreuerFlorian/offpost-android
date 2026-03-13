package com.offpost.mesh.protocol.layer2

/**
 * Layer 2 flood routing decision engine.
 */
class FloodRouter(private val seenSet: SeenSet = SeenSet()) {

    data class Decision(
        val forward: Boolean,
        val alreadySeen: Boolean,
        val reason: String
    )

    fun decide(srcId: Long, seqNo: Int, ttl: Int): Decision {
        if (ttl <= 0) {
            return Decision(forward = false, alreadySeen = false, reason = "ttl-expired")
        }
        val seen = seenSet.checkAndRecord(srcId, seqNo)
        if (seen) {
            return Decision(forward = false, alreadySeen = true, reason = "duplicate")
        }
        return Decision(forward = true, alreadySeen = false, reason = "first-seen")
    }
}
