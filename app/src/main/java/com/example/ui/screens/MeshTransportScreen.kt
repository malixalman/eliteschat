package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.transport.ActiveTransport
import com.example.transport.FailoverTestOverride
import com.example.transport.TransportUiState
import com.example.ui.components.TransportStatusPill

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MeshTransportScreen(
    transportState: TransportUiState,
    onRefreshHardware: () -> Unit,
    onSetFailoverOverride: (FailoverTestOverride) -> Unit,
    onFlushSatelliteOutbox: () -> Unit
) {
    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshHardware()
    }

    val requiredBlePermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE
        )
    } else {
        arrayOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text("Mesh & Satellite Router", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "Auto Failover: Cloud -> BLE Chain -> Satellite",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefreshHardware, modifier = Modifier.testTag("refresh_mesh_button")) {
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan BLE Mesh")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Active Route", style = MaterialTheme.typography.titleMedium)
                            TransportStatusPill(
                                transport = transportState.activeTransport,
                                isTestOverride = transportState.failoverOverride != FailoverTestOverride.AUTO_REAL
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        MeshChainCanvas(transportState = transportState)
                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RadioMetricBadge(
                                icon = Icons.Default.Wifi,
                                label = "Wi-Fi",
                                active = transportState.hasWifi,
                                modifier = Modifier.weight(1f)
                            )
                            RadioMetricBadge(
                                icon = Icons.Default.CellTower,
                                label = "Cellular",
                                active = transportState.hasCellular,
                                modifier = Modifier.weight(1f)
                            )
                            RadioMetricBadge(
                                icon = Icons.Default.BluetoothConnected,
                                label = "BLE Mesh",
                                active = transportState.discoveredPeers.isNotEmpty(),
                                modifier = Modifier.weight(1f)
                            )
                            RadioMetricBadge(
                                icon = Icons.Default.SatelliteAlt,
                                label = "Satellite",
                                active = transportState.hasSatelliteLink || transportState.activeTransport == ActiveTransport.SATELLITE_BURST,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (!transportState.bluetoothPermissionsGranted) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Enable Bluetooth Mesh Relay",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Grant Nearby Bluetooth permissions so ElitesChat can discover and chain-relay encrypted messages when Wi-Fi and cellular are down.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { blePermissionLauncher.launch(requiredBlePermissions) },
                                modifier = Modifier.testTag("grant_ble_permission_button")
                            ) {
                                Text("Allow Bluetooth Mesh")
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("Failover Routing Policy", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Use Live Hardware Auto-Routing on physical devices, or verify BLE Chain & Satellite fallback behavior below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FailoverTestOverride.entries.forEach { mode ->
                                FilterChip(
                                    selected = transportState.failoverOverride == mode,
                                    onClick = { onSetFailoverOverride(mode) },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.testTag("failover_chip_${mode.name}")
                                )
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Satellite Burst Outbox", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "${transportState.satelliteOutboxCount} compressed E2EE packet(s) queued for LEO uplink",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = onFlushSatelliteOutbox,
                            enabled = transportState.satelliteOutboxCount > 0,
                            modifier = Modifier.testTag("flush_satellite_button")
                        ) {
                            Text("Flush Burst")
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Bluetooth Mesh Chain Nodes (${transportState.discoveredPeers.size})",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (transportState.discoveredPeers.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No nearby BLE Mesh peers detected yet. When offline with zero BLE peers, ElitesChat automatically switches to Direct Satellite Burst.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            } else {
                items(transportState.discoveredPeers, key = { it.address }) { peer ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.BluetoothConnected,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(peer.nodeId, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "${peer.address} · Hop ${peer.hopsAway} · GATT Relay Ready",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = "${peer.rssi} dBm",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            if (transportState.relayLogs.isNotEmpty()) {
                item {
                    Text("Live Relay Telemetry", style = MaterialTheme.typography.titleMedium)
                }
                items(transportState.relayLogs, key = { it.id }) { log ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = log.summary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Path: ${log.hopPath.joinToString(" -> ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MeshChainCanvas(transportState: TransportUiState) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val outline = MaterialTheme.colorScheme.outline

    val activeColor = when (transportState.activeTransport) {
        ActiveTransport.CLOUD_E2EE -> primary
        ActiveTransport.BLE_MESH_CHAIN -> secondary
        ActiveTransport.SATELLITE_BURST -> tertiary
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val y = size.height * 0.52f
            val nodeCount = when (transportState.activeTransport) {
                ActiveTransport.CLOUD_E2EE -> 2
                ActiveTransport.BLE_MESH_CHAIN -> (transportState.discoveredPeers.size + 1).coerceIn(2, 4)
                ActiveTransport.SATELLITE_BURST -> 2
            }
            val spacing = if (nodeCount > 1) (size.width - 48f) / (nodeCount - 1) else 0f
            val points = (0 until nodeCount).map { idx -> Offset(24f + idx * spacing, y) }

            for (i in 0 until points.lastIndex) {
                drawLine(
                    color = activeColor,
                    start = points[i],
                    end = points[i + 1],
                    strokeWidth = 5f,
                    pathEffect = if (transportState.activeTransport == ActiveTransport.SATELLITE_BURST) {
                        PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                    } else null
                )
            }
            points.forEachIndexed { idx, pt ->
                drawCircle(
                    color = outline,
                    radius = 20f,
                    center = pt
                )
                drawCircle(
                    color = if (idx == 0) primary else activeColor,
                    radius = 13f,
                    center = pt
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(transportState.localNodeId, style = MaterialTheme.typography.labelSmall)
            Text(
                text = when (transportState.activeTransport) {
                    ActiveTransport.CLOUD_E2EE -> "Encrypted Cloud Relay"
                    ActiveTransport.BLE_MESH_CHAIN -> "Multi-Hop BLE Chain"
                    ActiveTransport.SATELLITE_BURST -> "Direct Satellite Uplink"
                },
                style = MaterialTheme.typography.labelSmall,
                color = activeColor
            )
        }
    }
}

@Composable
private fun RadioMetricBadge(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = bg,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.height(3.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = fg)
        }
    }
}
