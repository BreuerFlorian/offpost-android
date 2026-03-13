package com.offpost.mesh.protocol

object Constants {
    const val TTL_MAX: Int = 30
    const val NEIGHBOR_EXPIRY_S: Long = 30L
    const val MAX_NEIGHBORS: Int = 32
    const val SEEN_SET_MAX: Int = 256
    const val SEEN_SET_TTL_S: Long = 60L
    const val REASSEMBLY_MAX: Int = 8
    const val REASSEMBLY_TTL_S: Long = 5L
    const val BEACON_INTERVAL_S: Long = 10L
    const val BEACON_JITTER_S: Long = 2L
    const val BLE_MTU: Int = 251
    const val BEACON_SIZE: Int = 18
    const val TOPOLOGY_HEADER_SIZE: Int = 19
    const val FRAG_HEADER_SIZE: Int = 4
    const val NOISE_NONCE_SIZE: Int = 8
    const val NOISE_TAG_SIZE: Int = 16
    const val NOISE_OVERHEAD: Int = 24
    const val MIN_FRAGMENT_OVERHEAD: Int = 47
    const val MAX_FRAGMENT_PAYLOAD: Int = 204

    const val BROADCAST_ADDRESS: Long = -1L // 0xFFFFFFFFFFFFFFFF

    const val FRAME_TYPE_BEACON: Byte = 0x01
    const val FRAME_TYPE_FLOOD: Byte = 0x02
    const val FRAME_TYPE_FLOOD_ACK: Byte = 0x03

    const val MORE_FRAGMENTS_FLAG: Byte = 0x01

    // BLE UUIDs for the mesh service
    // BA5EF001 = TX / notify  (matches desktop: peers subscribe here to receive frames from us)
    // BA5EF002 = RX / write   (matches desktop: peers write frames to us here)
    const val MESH_SERVICE_UUID = "BA5EF000-F393-BABE-DEAD-BEEFCAFEAFFE"
    const val MESH_DATA_CHAR_UUID = "BA5EF002-F393-BABE-DEAD-BEEFCAFEAFFE"
    const val MESH_NOTIFY_CHAR_UUID = "BA5EF001-F393-BABE-DEAD-BEEFCAFEAFFE"
    const val CLIENT_CHARACTERISTIC_CONFIG_UUID = "00002902-0000-1000-8000-00805F9B34FB"
}
