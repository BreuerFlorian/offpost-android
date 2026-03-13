package com.offpost.mesh.ui

data class PeerItem(
    val peer: Peer,
    val isSelected: Boolean,
    val hasSession: Boolean,
    val isVerified: Boolean = false
)
