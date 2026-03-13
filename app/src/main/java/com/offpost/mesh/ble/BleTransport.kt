package com.offpost.mesh.ble

import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.offpost.mesh.protocol.Constants
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "BleTransport"

/**
 * BLE transport layer.
 *
 * - Advertises with a manufacturer data beacon payload (18 bytes).
 * - Scans for peers advertising the mesh service.
 * - Acts as GATT server: peers write frames to [MESH_DATA_CHAR_UUID], we notify back.
 * - Acts as GATT client: we connect to discovered peers, write to their characteristic.
 *
 * All received frames (beacon bytes OR flood frames) are delivered via [onFrame].
 * All frames to send are submitted via [broadcastFrame] (sent to all connected peers).
 */
class BleTransport(
    private val context: Context,
    private val onFrame: (data: ByteArray, rssi: Int) -> Unit
) {
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter get() = bluetoothManager.adapter

    private val serviceUuid = UUID.fromString(Constants.MESH_SERVICE_UUID)
    private val dataCharUuid = UUID.fromString(Constants.MESH_DATA_CHAR_UUID)
    private val notifyCharUuid = UUID.fromString(Constants.MESH_NOTIFY_CHAR_UUID)
    private val cccdUuid = UUID.fromString(Constants.CLIENT_CHARACTERISTIC_CONFIG_UUID)

    // GATT server resources
    private var gattServer: BluetoothGattServer? = null
    private var dataCharacteristic: BluetoothGattCharacteristic? = null
    private var notifyCharacteristic: BluetoothGattCharacteristic? = null

    // Connected devices: address → device
    private val serverConnectedDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val clientConnections = ConcurrentHashMap<String, BluetoothGatt>()
    private val clientWriteChars = ConcurrentHashMap<String, BluetoothGattCharacteristic>()

    // Advertiser / Scanner
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var advertisingCallback: AdvertiseCallback? = null
    private var scanCallback: ScanCallback? = null


    fun isBluetoothEnabled(): Boolean = bluetoothAdapter.isEnabled

    // ─────────────────────────────────────────────────────────
    // START / STOP
    // ─────────────────────────────────────────────────────────

    fun start() {
        startGattServer()
        startAdvertising()
        startScanning()
    }

    fun stop() {
        stopScanning()
        stopAdvertising()
        stopGattServer()
        clientConnections.values.forEach { it.disconnect(); it.close() }
        clientConnections.clear()
        clientWriteChars.clear()
    }

    // ─────────────────────────────────────────────────────────
    // GATT SERVER
    // ─────────────────────────────────────────────────────────

    private fun startGattServer() {
        gattServer = bluetoothManager.openGattServer(context, gattServerCallback)

        val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)

        // Write (without response) characteristic: peers write frames to us
        val writeChar = BluetoothGattCharacteristic(
            dataCharUuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        dataCharacteristic = writeChar

        // Notify characteristic: we push frames to subscribed peers
        val notifyChar = BluetoothGattCharacteristic(
            notifyCharUuid,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val cccd = BluetoothGattDescriptor(
            cccdUuid,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        notifyChar.addDescriptor(cccd)
        notifyCharacteristic = notifyChar

        service.addCharacteristic(writeChar)
        service.addCharacteristic(notifyChar)
        gattServer?.addService(service)
        Log.d(TAG, "GATT server started")
    }

    private fun stopGattServer() {
        gattServer?.close()
        gattServer = null
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "Server: device connected ${device.address}")
                    serverConnectedDevices[device.address] = device
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "Server: device disconnected ${device.address}")
                    serverConnectedDevices.remove(device.address)
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (characteristic.uuid == dataCharUuid) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                }
                Log.d(TAG, "Server: rx write from ${device.address}: ${value.size}B type=0x${value.firstOrNull()?.toString(16)}")
                onFrame(value, 0)
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // GATT CLIENT
    // ─────────────────────────────────────────────────────────

    private fun connectToDevice(device: BluetoothDevice) {
        val address = device.address
        if (clientConnections.containsKey(address)) return
        Log.d(TAG, "Connecting to $address")
        val gatt = device.connectGatt(context, false, gattClientCallback, BluetoothDevice.TRANSPORT_LE)
        clientConnections[address] = gatt
    }

    private val gattClientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "Client: connected to ${gatt.device.address}, refreshing cache + requesting MTU")
                    // Clear any stale GATT service cache from previous sessions so that
                    // service discovery always returns the current characteristic list,
                    // including the CCCD descriptor needed for notify subscription.
                    try {
                        val refresh = gatt.javaClass.getMethod("refresh")
                        refresh.invoke(gatt)
                    } catch (e: Exception) {
                        Log.w(TAG, "GATT cache refresh unavailable: ${e.message}")
                    }
                    // Request a high MTU before service discovery so large frames fit in a
                    // single BLE packet. onMtuChanged will kick off discoverServices().
                    gatt.requestMtu(517)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "Client: disconnected from ${gatt.device.address}")
                    clientConnections.remove(gatt.device.address)
                    clientWriteChars.remove(gatt.device.address)
                    gatt.close()
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(TAG, "MTU negotiated: $mtu for ${gatt.device.address} (status=$status)")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "Service discovery failed on ${gatt.device.address}: status=$status")
                return
            }
            val addr = gatt.device.address
            val service = gatt.getService(serviceUuid) ?: run {
                Log.w(TAG, "Mesh service not found on $addr")
                gatt.disconnect()
                return
            }
            Log.d(TAG, "Service found on $addr — chars: ${service.characteristics.map { it.uuid }}")

            val writeChar = service.getCharacteristic(dataCharUuid)
            if (writeChar == null) {
                Log.e(TAG, "Write char $dataCharUuid not found on $addr")
                return
            }
            clientWriteChars[addr] = writeChar
            Log.d(TAG, "Write char ready on $addr")

            // Subscribe to notifications
            val notifyChar = service.getCharacteristic(notifyCharUuid)
            if (notifyChar == null) {
                Log.e(TAG, "Notify char $notifyCharUuid not found on $addr — cannot receive frames")
                return
            }
            gatt.setCharacteristicNotification(notifyChar, true)
            val cccd = notifyChar.getDescriptor(cccdUuid)
            if (cccd == null) {
                Log.e(TAG, "CCCD descriptor not found on notify char for $addr — subscription impossible")
                return
            }
            Log.d(TAG, "Writing CCCD to enable notifications on $addr")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
            Log.d(TAG, "Ready on $addr")
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == cccdUuid) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    Log.i(TAG, "Subscribed to notifications on ${gatt.device.address} ✓")
                } else {
                    Log.e(TAG, "CCCD write failed on ${gatt.device.address}: status=$status")
                }
            }
        }

        // Legacy callback (API < 33)
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == notifyCharUuid) {
                val value = characteristic.value
                Log.d(TAG, "Notification from ${gatt.device.address}: ${value.size}B type=0x${value.firstOrNull()?.toString(16)}")
                onFrame(value, 0)
            }
        }

        // Modern callback (API 33+)
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == notifyCharUuid) {
                Log.d(TAG, "Notification from ${gatt.device.address}: ${value.size}B type=0x${value.firstOrNull()?.toString(16)}")
                onFrame(value, 0)
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // ADVERTISING
    // ─────────────────────────────────────────────────────────

    private fun startAdvertising() {
        advertiser = bluetoothAdapter.bluetoothLeAdvertiser ?: run {
            Log.e(TAG, "LE Advertiser not available")
            return
        }

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                Log.d(TAG, "Advertising started")
            }
            override fun onStartFailure(errorCode: Int) {
                // 1=DATA_TOO_LARGE, 2=TOO_MANY_ADVERTISERS, 3=ALREADY_STARTED, 4=INTERNAL_ERROR
                Log.e(TAG, "Advertising failed: $errorCode")
            }
        }
        advertisingCallback = cb
        // Advertise service UUID only — no manufacturer data / scan response.
        // Beacons are exchanged over GATT after connecting, so there is no need to embed
        // them in advertising. Advertising manufacturer data caused the BLE address to rotate
        // on every beacon interval (stop/start advertising), which made CoreBluetooth on macOS
        // treat each interval as a brand-new unknown device.
        val advertiseData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(serviceUuid))
            .build()
        advertiser?.startAdvertising(settings, advertiseData, cb)
    }

    private fun stopAdvertising() {
        advertisingCallback?.let { advertiser?.stopAdvertising(it) }
        advertisingCallback = null
    }

    // ─────────────────────────────────────────────────────────
    // SCANNING
    // ─────────────────────────────────────────────────────────

    private fun startScanning() {
        scanner = bluetoothAdapter.bluetoothLeScanner ?: run {
            Log.e(TAG, "LE Scanner not available")
            return
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(serviceUuid))
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }
            override fun onBatchScanResults(results: List<ScanResult>) {
                results.forEach { handleScanResult(it) }
            }
            override fun onScanFailed(errorCode: Int) {
                Log.e(TAG, "Scan failed: $errorCode")
            }
        }
        scanCallback = cb
        scanner?.startScan(listOf(filter), settings, cb)
        Log.d(TAG, "Scanning started")
    }

    private fun handleScanResult(result: ScanResult) {
        // Connect if not already connected; beacons are exchanged via GATT after connection
        connectToDevice(result.device)
    }

    private fun stopScanning() {
        scanCallback?.let { scanner?.stopScan(it) }
        scanCallback = null
    }

    // ─────────────────────────────────────────────────────────
    // BROADCAST FRAME
    // ─────────────────────────────────────────────────────────

    /**
     * Send a frame to ALL connected peers (both server-side and client-side connections).
     * Used for both FLOOD frame forwarding and beacon transmission.
     */
    fun broadcastFrame(data: ByteArray) {
        // Send via GATT notifications to server-side connected devices
        val notifyChar = notifyCharacteristic
        if (notifyChar != null) {
            serverConnectedDevices.values.forEach { device ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gattServer?.notifyCharacteristicChanged(device, notifyChar, false, data)
                } else {
                    @Suppress("DEPRECATION")
                    notifyChar.value = data
                    @Suppress("DEPRECATION")
                    gattServer?.notifyCharacteristicChanged(device, notifyChar, false)
                }
            }
        }

        // Send via GATT write to client-side connections
        clientConnections.forEach { (address, gatt) ->
            val writeChar = clientWriteChars[address] ?: return@forEach
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(writeChar, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
            } else {
                @Suppress("DEPRECATION")
                writeChar.value = data
                writeChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(writeChar)
            }
        }
    }

    fun connectedPeerCount(): Int = serverConnectedDevices.size + clientConnections.size
}
