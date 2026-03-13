package com.offpost.mesh.ui

data class ChatMessage(
    val id: Long = System.nanoTime(),
    val text: String,
    val isSent: Boolean,
    val peerShortId: String,
    val timestamp: String
)
