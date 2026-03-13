package com.offpost.mesh.protocol

/**
 * Minimal BLAKE3 implementation for NodeID derivation (inputs ≤ 64 bytes).
 * Implements the single-chunk, single-block case as described in the BLAKE3 spec.
 */
object Blake3 {
    private val IV = intArrayOf(
        0x6A09E667.toInt(), 0xBB67AE85.toInt(), 0x3C6EF372.toInt(), 0xA54FF53A.toInt(),
        0x510E527F.toInt(), 0x9B05688C.toInt(), 0x1F83D9AB.toInt(), 0x5BE0CD19.toInt()
    )

    private val MSG_PERMUTATION = intArrayOf(2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8)

    private const val CHUNK_START = 1
    private const val CHUNK_END = 2
    private const val ROOT = 8

    private fun g(state: IntArray, a: Int, b: Int, c: Int, d: Int, mx: Int, my: Int) {
        state[a] = state[a] + state[b] + mx
        state[d] = Integer.rotateRight(state[d] xor state[a], 16)
        state[c] = state[c] + state[d]
        state[b] = Integer.rotateRight(state[b] xor state[c], 12)
        state[a] = state[a] + state[b] + my
        state[d] = Integer.rotateRight(state[d] xor state[a], 8)
        state[c] = state[c] + state[d]
        state[b] = Integer.rotateRight(state[b] xor state[c], 7)
    }

    private fun round(state: IntArray, m: IntArray) {
        g(state, 0, 4, 8, 12, m[0], m[1])
        g(state, 1, 5, 9, 13, m[2], m[3])
        g(state, 2, 6, 10, 14, m[4], m[5])
        g(state, 3, 7, 11, 15, m[6], m[7])
        g(state, 0, 5, 10, 15, m[8], m[9])
        g(state, 1, 6, 11, 12, m[10], m[11])
        g(state, 2, 7, 8, 13, m[12], m[13])
        g(state, 3, 4, 9, 14, m[14], m[15])
    }

    private fun compress(
        chainingValue: IntArray,
        blockWords: IntArray,
        counter: Long,
        blockLen: Int,
        flags: Int
    ): IntArray {
        val state = IntArray(16)
        chainingValue.copyInto(state, 0, 0, 8)
        IV.copyInto(state, 8, 0, 4)
        state[12] = (counter and 0xFFFFFFFFL).toInt()
        state[13] = (counter ushr 32).toInt()
        state[14] = blockLen
        state[15] = flags

        val m = blockWords.copyOf()
        for (r in 0 until 7) {
            round(state, m)
            if (r < 6) {
                val permuted = IntArray(16) { m[MSG_PERMUTATION[it]] }
                permuted.copyInto(m)
            }
        }

        for (i in 0..7) {
            state[i] = state[i] xor state[i + 8]
            state[i + 8] = state[i + 8] xor chainingValue[i]
        }
        return state
    }

    /** Hash [input] (must be ≤ 64 bytes) and return 32-byte digest. */
    fun hash(input: ByteArray): ByteArray {
        require(input.size <= 64) { "Minimal BLAKE3 supports ≤64 byte inputs only" }

        val block = ByteArray(64)
        input.copyInto(block)

        // Decode as little-endian u32 words
        val blockWords = IntArray(16) { i ->
            (block[i * 4].toInt() and 0xFF) or
                ((block[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((block[i * 4 + 2].toInt() and 0xFF) shl 16) or
                ((block[i * 4 + 3].toInt() and 0xFF) shl 24)
        }

        val flags = CHUNK_START or CHUNK_END or ROOT
        val outputState = compress(IV.copyOf(), blockWords, 0L, input.size, flags)

        // Encode output as little-endian bytes
        return ByteArray(32) { i ->
            val word = outputState[i / 4]
            ((word ushr ((i % 4) * 8)) and 0xFF).toByte()
        }
    }
}
