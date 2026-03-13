package com.offpost.mesh.ui

data class Peer(val nodeId: Long, val shortId: String) {
    companion object {
        val BROADCAST = Peer(-1L, "broadcast")
    }
}
