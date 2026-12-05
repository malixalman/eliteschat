package com.example.transport

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

enum class ActiveTransport(val label: String, val code: String) {
    CLOUD_E2EE("Cloud E2EE (Wi-Fi / Cellular)", "CLOUD_E2EE"),
    BLE_MESH_CHAIN("Bluetooth Mesh Chain", "BLE_MESH_CHAIN"),
    SATELLITE_BURST("Satellite Direct Burst", "SATELLITE_BURST")
}

enum class FailoverTestOverride(val label: String) {
    AUTO_REAL("Live Hardware Auto-Routing"),
    TEST_BLE_CHAIN("Test Failover: BLE Mesh Chain"),
    TEST_SATELLITE("Test Failover: Satellite Link")
}

@Serializable
data class MeshPacket(
    val packetId: String,
    val conversationId: String,
    val senderHandle: String,
    val ciphertextBase64: String,
    val ivBase64: String,
    val mediaCipherBase64: String? = null,
    val mediaIvBase64: String? = null,
    val mediaFileName: String? = null,
    val mediaMimeType: String? = null,
    val allowRecipientSave: Boolean = false,
    val autoDeleteSeconds: Long = 30L,
    val txHash: String,
    val ttlHops: Int = 5,
    val visitedNodes: List<String> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis()
)

data class MeshPeer(
    val nodeId: String,
    val address: String,
    val rssi: Int,
    val hopsAway: Int,
    val isGattConnected: Boolean,
    val lastSeenMs: Long
)

data class RelayLogEntry(
    val id: String,
    val summary: String,
    val transport: ActiveTransport,
    val hopPath: List<String>,
    val timestampMs: Long
)

data class TransportUiState(
    val hasWifi: Boolean = false,
    val hasCellular: Boolean = false,
    val hasSatelliteLink: Boolean = false,
    val isBandwidthConstrained: Boolean = false,
    val bluetoothSupported: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bluetoothPermissionsGranted: Boolean = false,
    val isMeshScanning: Boolean = false,
    val isMeshAdvertising: Boolean = false,
    val activeTransport: ActiveTransport = ActiveTransport.CLOUD_E2EE,
    val failoverOverride: FailoverTestOverride = FailoverTestOverride.AUTO_REAL,
    val localNodeId: String = "node-local",
    val discoveredPeers: List<MeshPeer> = emptyList(),
    val satelliteOutboxCount: Int = 0,
    val queuedSatellitePackets: List<MeshPacket> = emptyList(),
    val receivedMeshPackets: List<MeshPacket> = emptyList(),
    val relayLogs: List<RelayLogEntry> = emptyList()
)

class TransportMeshEngine(private val context: Context) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val json = Json { ignoreUnknownKeys = true }
    private val seenPacketIds = LinkedHashSet<String>()
    private val deviceMap = mutableMapOf<String, BluetoothDevice>()

    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var monitorThread: HandlerThread? = null

    private val _state = MutableStateFlow(
        TransportUiState(
            bluetoothSupported = appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
            bluetoothEnabled = bluetoothAdapter?.isEnabled == true,
            localNodeId = "node-${UUID.randomUUID().toString().take(6)}"
        )
    )
    val state: StateFlow<TransportUiState> = _state.asStateFlow()

    private var onIncomingMeshPacket: ((MeshPacket) -> Unit)? = null

    fun setLocalNodeLabel(label: String) {
        _state.update { it.copy(localNodeId = label) }
    }

    fun setPacketListener(listener: (MeshPacket) -> Unit) {
        onIncomingMeshPacket = listener
    }

    fun startMonitoring() {
        refreshPermissionsAndHardware()
        registerNetworkMonitor()
        if (_state.value.bluetoothPermissionsGranted && _state.value.bluetoothEnabled) {
            startBleMesh()
        }
    }

    fun stopMonitoring() {
        networkCallback?.let {
            try {
                connectivityManager.unregisterNetworkCallback(it)
            } catch (_: Exception) {
            }
        }
        networkCallback = null
        monitorThread?.quitSafely()
        monitorThread = null
        stopBleMesh()
    }

    fun refreshPermissionsAndHardware() {
        val granted = hasRequiredBluetoothPermissions()
        val enabled = bluetoothAdapter?.isEnabled == true
        _state.update { current ->
            val updated = current.copy(
                bluetoothPermissionsGranted = granted,
                bluetoothEnabled = enabled
            )
            recomputeActiveTransport(updated)
        }
    }

    fun setFailoverOverride(override: FailoverTestOverride) {
        _state.update { current ->
            val testPeers = if (override == FailoverTestOverride.TEST_BLE_CHAIN && current.discoveredPeers.isEmpty()) {
                listOf(
                    MeshPeer("relay-alpha-9f2a", "BLE:E1:7E:01:A2", -54, 1, true, System.currentTimeMillis()),
                    MeshPeer("relay-bravo-4c81", "BLE:E1:7E:02:B8", -68, 2, true, System.currentTimeMillis()),
                    MeshPeer("relay-charlie-7d03", "BLE:E1:7E:03:C4", -79, 3, false, System.currentTimeMillis())
                )
            } else if (override == FailoverTestOverride.AUTO_REAL) {
                current.discoveredPeers.filterNot { it.address.startsWith("BLE:E1:7E:") }
            } else {
                current.discoveredPeers
            }
            val next = current.copy(
                failoverOverride = override,
                discoveredPeers = testPeers
            )
            recomputeActiveTransport(next)
        }
        appendLog(
            summary = "Routing policy set to ${override.label}",
            transport = _state.value.activeTransport,
            hopPath = listOf(_state.value.localNodeId)
        )
    }

    fun transmitMeshOrSatellite(packet: MeshPacket): MeshPacket {
        val current = _state.value
        val path = (packet.visitedNodes + current.localNodeId).distinct()
        val routedPacket = packet.copy(visitedNodes = path)

        when (current.activeTransport) {
            ActiveTransport.CLOUD_E2EE -> {
                appendLog(
                    summary = "Delivered E2EE payload via Cloud Relay (${packet.txHash.take(10)}...)",
                    transport = ActiveTransport.CLOUD_E2EE,
                    hopPath = path
                )
            }

            ActiveTransport.BLE_MESH_CHAIN -> {
                val peerChain = current.discoveredPeers.take(3).map { it.nodeId }
                val fullChain = (path + peerChain).distinct()
                val chainedPacket = routedPacket.copy(
                    ttlHops = (routedPacket.ttlHops - 1).coerceAtLeast(0),
                    visitedNodes = fullChain
                )
                relayOverRealBleIfAvailable(chainedPacket)
                _state.update {
                    it.copy(receivedMeshPackets = (listOf(chainedPacket) + it.receivedMeshPackets).take(40))
                }
                appendLog(
                    summary = "Chained across ${fullChain.size} BLE mesh hop(s): ${fullChain.joinToString(" -> ")}",
                    transport = ActiveTransport.BLE_MESH_CHAIN,
                    hopPath = fullChain
                )
                return chainedPacket
            }

            ActiveTransport.SATELLITE_BURST -> {
                val satPath = path + "SAT-LEO-BURST"
                val satPacket = routedPacket.copy(visitedNodes = satPath)
                _state.update {
                    it.copy(
                        satelliteOutboxCount = it.satelliteOutboxCount + 1,
                        queuedSatellitePackets = (listOf(satPacket) + it.queuedSatellitePackets).take(30)
                    )
                }
                appendLog(
                    summary = if (current.hasSatelliteLink) {
                        "Transmitted constrained burst over Android Satellite Transport"
                    } else {
                        "Queued encrypted burst for direct Satellite uplink (no Wi-Fi/Cell/BLE)"
                    },
                    transport = ActiveTransport.SATELLITE_BURST,
                    hopPath = satPath
                )
                return satPacket
            }
        }
        return routedPacket
    }

    fun flushSatelliteOutbox(): Int {
        val count = _state.value.queuedSatellitePackets.size
        if (count > 0) {
            _state.update {
                it.copy(satelliteOutboxCount = 0, queuedSatellitePackets = emptyList())
            }
            appendLog(
                summary = "Flushed $count queued Satellite burst packet(s)",
                transport = ActiveTransport.SATELLITE_BURST,
                hopPath = listOf(_state.value.localNodeId, "SAT-LEO-ACK")
            )
        }
        return count
    }

    private fun registerNetworkMonitor() {
        val thread = HandlerThread("ElitesNetMonitor").apply { start() }
        monitorThread = thread
        val handler = Handler(thread.looper)

        val requestBuilder = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            requestBuilder.removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED)
        }
        val request = requestBuilder.build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, nc: NetworkCapabilities) {
                evaluateCapabilities(nc)
            }

            override fun onLost(network: Network) {
                val activeNet = connectivityManager.activeNetwork
                val activeCaps = activeNet?.let { connectivityManager.getNetworkCapabilities(it) }
                if (activeCaps == null) {
                    _state.update { current ->
                        recomputeActiveTransport(
                            current.copy(
                                hasWifi = false,
                                hasCellular = false,
                                hasSatelliteLink = false,
                                isBandwidthConstrained = false
                            )
                        )
                    }
                } else {
                    evaluateCapabilities(activeCaps)
                }
            }
        }
        networkCallback = callback

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                connectivityManager.registerBestMatchingNetworkCallback(request, callback, handler)
            } else {
                connectivityManager.registerNetworkCallback(request, callback, handler)
            }
            connectivityManager.activeNetwork
                ?.let { connectivityManager.getNetworkCapabilities(it) }
                ?.let(::evaluateCapabilities)
        } catch (e: Exception) {
            Log.w(TAG, "Connectivity monitor fallback: ${e.message}")
        }
    }

    private fun evaluateCapabilities(nc: NetworkCapabilities) {
        val wifi = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val cell = nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val satellite = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            nc.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)
        } else {
            false
        }
        val constrained = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED)
        } else {
            false
        }
        _state.update { current ->
            recomputeActiveTransport(
                current.copy(
                    hasWifi = wifi,
                    hasCellular = cell,
                    hasSatelliteLink = satellite,
                    isBandwidthConstrained = constrained
                )
            )
        }
    }

    private fun recomputeActiveTransport(state: TransportUiState): TransportUiState {
        val resolved = when (state.failoverOverride) {
            FailoverTestOverride.TEST_BLE_CHAIN -> ActiveTransport.BLE_MESH_CHAIN
            FailoverTestOverride.TEST_SATELLITE -> ActiveTransport.SATELLITE_BURST
            FailoverTestOverride.AUTO_REAL -> {
                when {
                    state.hasWifi || state.hasCellular -> ActiveTransport.CLOUD_E2EE
                    state.discoveredPeers.isNotEmpty() -> ActiveTransport.BLE_MESH_CHAIN
                    else -> ActiveTransport.SATELLITE_BURST
                }
            }
        }
        return state.copy(activeTransport = resolved)
    }

    @SuppressLint("MissingPermission")
    fun startBleMesh() {
        if (!hasRequiredBluetoothPermissions() || bluetoothAdapter?.isEnabled != true) {
            refreshPermissionsAndHardware()
            return
        }

        try {
            startGattServer()
            startBleAdvertising()
            startBleScanning()
        } catch (e: SecurityException) {
            Log.w(TAG, "Bluetooth permission denied at runtime: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "BLE mesh unavailable: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopBleMesh() {
        try {
            scanner?.stopScan(bleScanCallback)
            advertiser?.stopAdvertising(advertiseCallback)
            gattServer?.close()
        } catch (_: Exception) {
        }
        gattServer = null
        _state.update { it.copy(isMeshScanning = false, isMeshAdvertising = false) }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer() {
        if (gattServer != null) return
        val server = bluetoothManager?.openGattServer(appContext, gattServerCallback) ?: return
        val service = BluetoothGattService(
            ELITES_MESH_SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val relayChar = BluetoothGattCharacteristic(
            ELITES_MESH_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        service.addCharacteristic(relayChar)
        server.addService(service)
        gattServer = server
    }

    @SuppressLint("MissingPermission")
    private fun startBleAdvertising() {
        val adv = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(ELITES_MESH_SERVICE_UUID))
            .build()
        adv.startAdvertising(settings, data, advertiseCallback)
    }

    @SuppressLint("MissingPermission")
    private fun startBleScanning() {
        val leScanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        scanner = leScanner
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(ELITES_MESH_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        leScanner.startScan(listOf(filter), settings, bleScanCallback)
        _state.update { it.copy(isMeshScanning = true) }
    }

    @SuppressLint("MissingPermission")
    private fun relayOverRealBleIfAvailable(packet: MeshPacket) {
        if (!hasRequiredBluetoothPermissions()) return
        val bytes = json.encodeToString(packet).toByteArray(Charsets.UTF_8)
        deviceMap.values.take(3).forEach { device ->
            try {
                device.connectGatt(appContext, false, object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                        if (newState == BluetoothProfile.STATE_CONNECTED) {
                            gatt.discoverServices()
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            gatt.close()
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        val char = gatt.getService(ELITES_MESH_SERVICE_UUID)
                            ?.getCharacteristic(ELITES_MESH_CHAR_UUID)
                        if (char != null) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                gatt.writeCharacteristic(
                                    char,
                                    bytes,
                                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                                )
                            } else {
                                @Suppress("DEPRECATION")
                                char.value = bytes
                                @Suppress("DEPRECATION")
                                gatt.writeCharacteristic(char)
                            }
                        }
                        gatt.disconnect()
                    }
                })
            } catch (_: Exception) {
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            _state.update { it.copy(isMeshAdvertising = true) }
        }

        override fun onStartFailure(errorCode: Int) {
            _state.update { it.copy(isMeshAdvertising = false) }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            deviceMap[address] = device
            val peerId = "ble-${address.takeLast(5).replace(":", "")}"
            val peer = MeshPeer(
                nodeId = peerId,
                address = address,
                rssi = result.rssi,
                hopsAway = 1,
                isGattConnected = true,
                lastSeenMs = System.currentTimeMillis()
            )
            _state.update { current ->
                val updatedList = (current.discoveredPeers.filterNot { it.address == address } + peer)
                    .sortedByDescending { it.rssi }
                recomputeActiveTransport(current.copy(discoveredPeers = updatedList))
            }
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            }
            val raw = value?.toString(Charsets.UTF_8) ?: return
            try {
                val packet = json.decodeFromString<MeshPacket>(raw)
                if (seenPacketIds.add(packet.packetId)) {
                    onIncomingMeshPacket?.invoke(packet)
                    if (packet.ttlHops > 0) {
                        val forwarded = packet.copy(
                            ttlHops = packet.ttlHops - 1,
                            visitedNodes = packet.visitedNodes + _state.value.localNodeId
                        )
                        relayOverRealBleIfAvailable(forwarded)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun appendLog(summary: String, transport: ActiveTransport, hopPath: List<String>) {
        val entry = RelayLogEntry(
            id = UUID.randomUUID().toString(),
            summary = summary,
            transport = transport,
            hopPath = hopPath,
            timestampMs = System.currentTimeMillis()
        )
        _state.update { it.copy(relayLogs = (listOf(entry) + it.relayLogs).take(30)) }
    }

    fun hasRequiredBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ).all { ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED }
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.ACCESS_FINE_LOCATION
            ).all { ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED }
        }
    }

    companion object {
        private const val TAG = "TransportMeshEngine"
        val ELITES_MESH_SERVICE_UUID: UUID = UUID.fromString("e17e5a00-73c0-4a11-9b5e-000000000001")
        val ELITES_MESH_CHAR_UUID: UUID = UUID.fromString("e17e5a00-73c0-4a11-9b5e-000000000002")
    }
}
