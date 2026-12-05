package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.example.data.UiState
import com.example.data.UserVault
import com.example.data.VaultPreferences
import com.example.data.WebSession
import com.example.security.BiometricAuthHelper
import com.example.ui.components.AvatarBadge
import com.example.ui.components.SecurityShieldBanner
import com.example.ui.formatTtlLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VaultSettingsScreen(
    vault: UserVault,
    preferences: VaultPreferences,
    webSessionsState: UiState<List<WebSession>>,
    isBusy: Boolean,
    onSaveProfile: (handle: String, displayName: String, bio: String, avatarIndex: Long, defaultTtl: Long) -> Unit,
    onSetDefaultAutoDelete: (Long) -> Unit,
    onToggleBiometricLock: (Boolean) -> Unit,
    onToggleDarkTheme: (Boolean) -> Unit,
    onUpdateNotifications: (stealth: Boolean, sound: Boolean, vibration: Boolean, destructAlerts: Boolean, meshRelays: Boolean) -> Unit,
    onCreateWebSession: (String) -> Unit,
    onRevokeWebSession: (String) -> Unit,
    onSignOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var displayName by remember(vault.displayName) { mutableStateOf(vault.displayName) }
    var bio by remember(vault.bio) { mutableStateOf(vault.bio) }
    var avatarIndex by remember(vault.avatarIndex) { mutableLongStateOf(vault.avatarIndex) }
    var selectedCompanionPlatform by remember { mutableStateOf("Windows Desktop") }
    var webDeviceLabel by remember { mutableStateOf("Windows Desktop (Edge/Chrome)") }
    var bioNotice by remember { mutableStateOf<String?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    val exportWebCompanionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/html")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.assets.open("eliteschat_web/index.html").use { input ->
                            context.contentResolver.openOutputStream(uri)?.use { output ->
                                input.copyTo(output)
                            } ?: error("Unable to open destination file.")
                        }
                    }
                }
                exportNotice = result.fold(
                    onSuccess = {
                        "Exported ElitesChat Web & Windows app. Open in Edge or Chrome on Windows to install."
                    },
                    onFailure = { err ->
                        "Export failed: ${err.localizedMessage ?: "unknown error"}"
                    }
                )
            }
        }
    }

    val ttlOptions = listOf(10L, 30L, 60L, 300L, 3600L, 86400L)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text("Vault, Identity & Web", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "@${vault.handle} · ${vault.keyFingerprint.take(17)}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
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
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { SecurityShieldBanner() }

            // Profile card
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AvatarBadge(avatarIndex = avatarIndex, label = vault.handle, size = 54.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text("@${vault.handle}", style = MaterialTheme.typography.titleLarge)
                                Text(
                                    text = "Key Fingerprint: ${vault.keyFingerprint}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            (0L..7L).forEach { idx ->
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .border(
                                            width = if (avatarIndex == idx) 2.dp else 0.dp,
                                            color = if (avatarIndex == idx) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                            shape = CircleShape
                                        )
                                        .clickable { avatarIndex = idx }
                                        .padding(2.dp)
                                ) {
                                    AvatarBadge(avatarIndex = idx, label = vault.handle, size = 36.dp)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it.take(50) },
                            label = { Text("Display Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = bio,
                            onValueChange = { bio = it.take(180) },
                            label = { Text("Bio") },
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = {
                                onSaveProfile(
                                    vault.handle,
                                    displayName,
                                    bio,
                                    avatarIndex,
                                    preferences.defaultAutoDeleteSeconds
                                )
                            },
                            enabled = !isBusy && displayName.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("save_profile_button")
                        ) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save Identity Profile")
                        }
                    }
                }
            }

            // Default Auto-Delete & Biometric Lock
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Global Auto-Delete Default", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Applied automatically to every conversation without manual intervention.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ttlOptions.forEach { sec ->
                                FilterChip(
                                    selected = preferences.defaultAutoDeleteSeconds == sec,
                                    onClick = { onSetDefaultAutoDelete(sec) },
                                    label = { Text(formatTtlLabel(sec)) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.Fingerprint,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text("Biometric Vault Lock", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "Require fingerprint/face or PIN on unlock",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = preferences.biometricLockEnabled,
                                onCheckedChange = { wantEnable ->
                                    if (!wantEnable) {
                                        onToggleBiometricLock(false)
                                    } else {
                                        val act = context as? FragmentActivity
                                        if (act != null && BiometricAuthHelper.canAuthenticate(context)) {
                                            BiometricAuthHelper.authenticate(
                                                activity = act,
                                                title = "Enable Biometric Vault Lock",
                                                subtitle = "Verify credential to arm biometric protection",
                                                onSuccess = {
                                                    bioNotice = null
                                                    onToggleBiometricLock(true)
                                                },
                                                onError = { msg -> bioNotice = msg }
                                            )
                                        } else {
                                            onToggleBiometricLock(true)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("biometric_lock_switch")
                            )
                        }
                        if (!bioNotice.isNullOrBlank()) {
                            Text(bioNotice!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Obsidian Dark Mode", style = MaterialTheme.typography.titleMedium)
                            Switch(
                                checked = preferences.darkThemeEnabled,
                                onCheckedChange = onToggleDarkTheme
                            )
                        }
                    }
                }
            }

            // Notification personalization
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Notification Privacy", style = MaterialTheme.typography.titleMedium)
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                OutlinedButton(
                                    onClick = {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                ) {
                                    Text("Allow Alerts", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        ToggleRow("Stealth Mode (Hide Sender & Preview)", preferences.notifyStealthMode) {
                            onUpdateNotifications(
                                it,
                                preferences.notifySoundEnabled,
                                preferences.notifyVibrationEnabled,
                                preferences.notifySelfDestructAlerts,
                                preferences.notifyMeshRelays
                            )
                        }
                        ToggleRow("Encrypted Chime Sound", preferences.notifySoundEnabled) {
                            onUpdateNotifications(
                                preferences.notifyStealthMode,
                                it,
                                preferences.notifyVibrationEnabled,
                                preferences.notifySelfDestructAlerts,
                                preferences.notifyMeshRelays
                            )
                        }
                        ToggleRow("Haptic Vibration", preferences.notifyVibrationEnabled) {
                            onUpdateNotifications(
                                preferences.notifyStealthMode,
                                preferences.notifySoundEnabled,
                                it,
                                preferences.notifySelfDestructAlerts,
                                preferences.notifyMeshRelays
                            )
                        }
                        ToggleRow("BLE Mesh Relay Alerts", preferences.notifyMeshRelays) {
                            onUpdateNotifications(
                                preferences.notifyStealthMode,
                                preferences.notifySoundEnabled,
                                preferences.notifyVibrationEnabled,
                                preferences.notifySelfDestructAlerts,
                                it
                            )
                        }
                    }
                }
            }

            // Web & Windows Companion pairing
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("ElitesChat Web & Windows Sync", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Pair an encrypted Web Browser or Windows Desktop PWA session using ephemeral E2EE session keys. Export the standalone HTML/PWA client below for Windows or Web.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "Windows Desktop" to "Windows Desktop (Edge/Chrome)",
                                "Web Browser" to "ElitesChat Web Browser"
                            ).forEach { (platform, defaultLabel) ->
                                FilterChip(
                                    selected = selectedCompanionPlatform == platform,
                                    onClick = {
                                        selectedCompanionPlatform = platform
                                        webDeviceLabel = defaultLabel
                                    },
                                    label = { Text(platform) },
                                    modifier = Modifier.testTag("platform_chip_${platform.lowercase().replace(' ', '_')}")
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = webDeviceLabel,
                            onValueChange = { webDeviceLabel = it.take(60) },
                            label = { Text("Web / Windows Device Label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { onCreateWebSession(webDeviceLabel) },
                            enabled = !isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pair_web_session_button")
                        ) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Generate Web & Windows Pairing Token")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { exportWebCompanionLauncher.launch("eliteschat-web.html") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("export_web_windows_button")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export Web & Windows App (.html)")
                        }
                        if (!exportNotice.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = exportNotice!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        val sessions = (webSessionsState as? UiState.Success)?.data.orEmpty()
                        if (sessions.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            sessions.forEach { session ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(session.deviceLabel, style = MaterialTheme.typography.labelLarge)
                                            Text(
                                                text = "Code: ${session.pairingCode} · Key: ${session.sessionKeyDigest.take(12)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        IconButton(onClick = { onRevokeWebSession(session.id) }) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Revoke Web Session",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                OutlinedButton(
                    onClick = onSignOut,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Disconnect Encrypted Relay")
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
