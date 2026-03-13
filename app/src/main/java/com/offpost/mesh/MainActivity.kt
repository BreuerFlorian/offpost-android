package com.offpost.mesh

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.offpost.mesh.databinding.ActivityMainBinding
import com.offpost.mesh.ui.ChatAdapter
import com.offpost.mesh.ui.ConnectionState
import com.offpost.mesh.ui.Peer
import com.offpost.mesh.ui.PeerAdapter
import com.offpost.mesh.ui.VerifyDialog
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var viewModel: MainViewModel
    private lateinit var chatAdapter: ChatAdapter
    private lateinit var peerAdapter: PeerAdapter
    private lateinit var verifyDialog: VerifyDialog

    private val requiredPermissions: Array<String>
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            viewModel.start(this)
        } else {
            Toast.makeText(this, "BLE permissions required", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        viewModel = ViewModelProvider(this)[MainViewModel::class.java]

        // Register the QR scanner once — must happen before onStart()
        verifyDialog = VerifyDialog(this, viewModel).also { it.registerScanner() }

        // Drawer toggle (hamburger icon)
        val toggle = ActionBarDrawerToggle(
            this, binding.drawerLayout, binding.toolbar,
            R.string.nav_drawer_open, R.string.nav_drawer_close
        )
        binding.drawerLayout.addDrawerListener(toggle)
        toggle.syncState()

        // Chat RecyclerView
        chatAdapter = ChatAdapter()
        binding.rvMessages.apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply { stackFromEnd = true }
            adapter = chatAdapter
        }

        // Peer list in drawer — tapping a peer selects it and initiates handshake
        peerAdapter = PeerAdapter { peer ->
            viewModel.selectPeer(peer)
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        }
        binding.rvPeers.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = peerAdapter
        }

        // Send
        binding.btnSend.setOnClickListener { sendCurrentMessage() }
        binding.etMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendCurrentMessage(); true } else false
        }

        // Messages
        lifecycleScope.launch {
            viewModel.messages.collect { msgs ->
                chatAdapter.submitList(msgs) {
                    if (msgs.isNotEmpty()) binding.rvMessages.scrollToPosition(msgs.size - 1)
                }
            }
        }

        // Peer items → drawer
        lifecycleScope.launch {
            viewModel.peerItems.collect { peerAdapter.submitList(it) }
        }

        // Selected peer → toolbar title
        lifecycleScope.launch {
            viewModel.selectedPeer.collect { peer ->
                binding.toolbar.title = if (peer == Peer.BROADCAST) "Everyone" else peer.shortId
            }
        }

        // Status text → toolbar subtitle
        lifecycleScope.launch {
            viewModel.statusText.collect { binding.toolbar.subtitle = it }
        }

        // Own node ID → drawer header
        lifecycleScope.launch {
            viewModel.ownNodeIdText.collect { binding.tvOwnNodeId.text = it }
        }

        // Connection state → banner + input blocked + menu refresh
        lifecycleScope.launch {
            viewModel.connectionState.collect { state ->
                when (state) {
                    ConnectionState.OFFLINE -> {
                        showBanner("Mesh offline", Color.parseColor("#B71C1C"))
                        setInputEnabled(false)
                    }
                    ConnectionState.CONNECTING -> {
                        val name = viewModel.selectedPeer.value.shortId
                        showBanner("Connecting to $name…", Color.parseColor("#E65100"))
                        setInputEnabled(false)
                    }
                    ConnectionState.READY -> {
                        binding.tvConnectionStatus.visibility = View.GONE
                        setInputEnabled(true)
                    }
                }
                invalidateOptionsMenu()
            }
        }

        // Auto-start
        if (hasPermissions()) {
            viewModel.start(this)
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    private fun showBanner(text: String, bgColor: Int) {
        binding.tvConnectionStatus.apply {
            this.text = text
            setBackgroundColor(bgColor)
            visibility = View.VISIBLE
        }
    }

    private fun setInputEnabled(enabled: Boolean) {
        binding.etMessage.isEnabled = enabled
        binding.btnSend.isEnabled = enabled
        binding.inputPanel.alpha = if (enabled) 1f else 0.5f
    }

    private fun sendCurrentMessage() {
        val text = binding.etMessage.text.toString().trim()
        if (text.isEmpty()) return
        viewModel.sendMessage(text, viewModel.selectedPeer.value.nodeId)
        binding.etMessage.setText("")
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // Only show verify when a unicast peer with a session is selected
        val peer = viewModel.selectedPeer.value
        val hasSession = viewModel.connectionState.value == ConnectionState.READY
            && peer != Peer.BROADCAST
        menu.findItem(R.id.action_verify)?.isVisible = hasSession
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_verify) {
            val peer = viewModel.selectedPeer.value
            if (peer != Peer.BROADCAST) {
                verifyDialog.show(peer.nodeId, peer.shortId)
            }
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun hasPermissions(): Boolean = requiredPermissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }
}
