package com.offpost.mesh.ui

enum class ConnectionState {
    OFFLINE,      // mesh not running
    CONNECTING,   // handshake in progress (unicast peer selected, no session yet)
    READY         // can send messages
}
