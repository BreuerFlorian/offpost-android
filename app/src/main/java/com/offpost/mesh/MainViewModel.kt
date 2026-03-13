package com.offpost.mesh

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.offpost.mesh.ble.BleTransport
import com.offpost.mesh.protocol.Constants
import com.offpost.mesh.protocol.MeshNode
import com.offpost.mesh.ui.ChatMessage
import com.offpost.mesh.ui.ConnectionState
import com.offpost.mesh.ui.Peer
import com.offpost.mesh.ui.PeerItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _peers = MutableStateFlow<List<Peer>>(listOf(Peer.BROADCAST))

    private val _selectedPeer = MutableStateFlow(Peer.BROADCAST)
    val selectedPeer: StateFlow<Peer> = _selectedPeer.asStateFlow()

    private val _connectedNodeIds = MutableStateFlow<Set<Long>>(emptySet())

    private val _verifiedNodeIds = MutableStateFlow<Set<Long>>(emptySet())
    val verifiedNodeIds: StateFlow<Set<Long>> = _verifiedNodeIds.asStateFlow()

    private val _connectionState = MutableStateFlow(ConnectionState.OFFLINE)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _peerItems = MutableStateFlow<List<PeerItem>>(
        listOf(PeerItem(Peer.BROADCAST, isSelected = true, hasSession = false))
    )
    val peerItems: StateFlow<List<PeerItem>> = _peerItems.asStateFlow()

    private val _statusText = MutableStateFlow("")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _ownNodeIdText = MutableStateFlow("—")
    val ownNodeIdText: StateFlow<String> = _ownNodeIdText.asStateFlow()

    private var bleTransport: BleTransport? = null
    private var meshNode: MeshNode? = null

    private val sdf = SimpleDateFormat("HH:mm", Locale.US)

    fun start(context: Context) {
        if (_isRunning.value) return

        val node = MeshNode(
            onSendFrame = { frame -> bleTransport?.broadcastFrame(frame) },
            onMessage = { srcId, plaintext ->
                val text = String(plaintext, Charsets.UTF_8)
                addMessage(ChatMessage(
                    text = text,
                    isSent = false,
                    peerShortId = srcId.toULong().toString(16).take(8),
                    timestamp = sdf.format(Date())
                ))
            },
            onBeacon = { nodeId, _ ->
                val shortId = nodeId.toULong().toString(16).take(8)
                viewModelScope.launch {
                    val existing = _peers.value.map { it.nodeId }.toSet()
                    if (nodeId !in existing) {
                        _peers.value = _peers.value + Peer(nodeId, shortId)
                    }
                    val peerCount = _peers.value.size - 1
                    val myShort = meshNode?.identity?.nodeIdHex?.take(8) ?: ""
                    _statusText.value = "$peerCount peer${if (peerCount == 1) "" else "s"} · $myShort"
                    updatePeerItems()
                }
            },
            onSessionEstablished = { nodeId ->
                viewModelScope.launch {
                    _connectedNodeIds.value = _connectedNodeIds.value + nodeId
                    updatePeerItems()
                    updateConnectionState()
                }
            }
        )
        meshNode = node

        val transport = BleTransport(context.applicationContext) { data, rssi ->
            node.onFrame(data, rssi)
        }
        bleTransport = transport

        node.start(viewModelScope)
        transport.start()

        val shortId = node.identity.nodeIdHex.take(8)
        _ownNodeIdText.value = node.identity.nodeIdHex
        _statusText.value = "0 peers · $shortId"
        _isRunning.value = true
        updateConnectionState()
        updatePeerItems()
    }

    fun stop() {
        meshNode?.stop()
        bleTransport?.stop()
        meshNode = null
        bleTransport = null
        _isRunning.value = false
        _peers.value = listOf(Peer.BROADCAST)
        _connectedNodeIds.value = emptySet()
        _ownNodeIdText.value = "—"
        _statusText.value = ""
        updateConnectionState()
        updatePeerItems()
    }

    /**
     * Called when the user taps a peer in the drawer.
     * Selecting a unicast peer initiates the Noise handshake immediately.
     */
    fun selectPeer(peer: Peer) {
        _selectedPeer.value = peer
        if (peer != Peer.BROADCAST && _isRunning.value) {
            meshNode?.connect(peer.nodeId)
        }
        updatePeerItems()
        updateConnectionState()
    }

    fun sendMessage(text: String, dstId: Long) {
        val node = meshNode ?: return
        node.sendMessage(dstId, text.toByteArray(Charsets.UTF_8))
        addMessage(ChatMessage(
            text = text,
            isSent = true,
            peerShortId = if (dstId == Constants.BROADCAST_ADDRESS) "broadcast"
                          else dstId.toULong().toString(16).take(8),
            timestamp = sdf.format(Date())
        ))
    }

    /**
     * Returns the safety number and own QR content for the current session with [nodeId].
     * Returns null if no active session.
     */
    fun getVerifyInfo(nodeId: Long): Triple<String, String, Boolean>? {
        val node = meshNode ?: return null
        val remoteKey = node.getSessionRemoteKey(nodeId) ?: return null
        val myKey = node.staticKeyPair.publicKey
        val safetyNumber = com.offpost.mesh.protocol.layer4.NoiseSession.computeSafetyNumber(myKey, remoteKey)
        val qrContent = "offpost://id?k=" + android.util.Base64.encodeToString(myKey, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP)
        val isVerified = nodeId in _verifiedNodeIds.value
        return Triple(safetyNumber, qrContent, isVerified)
    }

    /**
     * Verify a peer by their scanned public key (base64url from QR).
     * Returns true if the key matches the one from the Noise handshake.
     */
    fun verifyScan(nodeId: Long, scannedKeyB64: String): Boolean {
        val node = meshNode ?: return false
        val remoteKey = node.getSessionRemoteKey(nodeId) ?: return false
        val scanned = android.util.Base64.decode(scannedKeyB64, android.util.Base64.URL_SAFE)
        val match = remoteKey.contentEquals(scanned)
        if (match) markVerified(nodeId)
        return match
    }

    fun markVerified(nodeId: Long) {
        _verifiedNodeIds.value = _verifiedNodeIds.value + nodeId
        viewModelScope.launch { updatePeerItems() }
    }

    private fun updateConnectionState() {
        _connectionState.value = when {
            !_isRunning.value -> ConnectionState.OFFLINE
            _selectedPeer.value == Peer.BROADCAST -> ConnectionState.READY
            _selectedPeer.value.nodeId in _connectedNodeIds.value -> ConnectionState.READY
            else -> ConnectionState.CONNECTING
        }
    }

    private fun updatePeerItems() {
        val selected = _selectedPeer.value
        val connected = _connectedNodeIds.value
        val verifiedIds = _verifiedNodeIds.value
        val running = _isRunning.value
        _peerItems.value = _peers.value.map { peer ->
            PeerItem(
                peer = peer,
                isSelected = peer == selected,
                hasSession = if (peer == Peer.BROADCAST) running else peer.nodeId in connected,
                isVerified = peer.nodeId in verifiedIds
            )
        }
    }

    private fun addMessage(msg: ChatMessage) {
        viewModelScope.launch {
            _messages.value = _messages.value + msg
        }
    }

    override fun onCleared() {
        super.onCleared()
        stop()
    }
}
