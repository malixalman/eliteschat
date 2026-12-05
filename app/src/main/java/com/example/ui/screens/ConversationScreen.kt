package com.example.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Conversation
import com.example.data.UiState
import com.example.security.LinkRiskLevel
import com.example.security.LinkScanReport
import com.example.security.LinkScanner
import com.example.transport.FailoverTestOverride
import com.example.transport.TransportUiState
import com.example.ui.DecryptedChatMessage
import com.example.ui.PendingAttachment
import com.example.ui.components.TransportStatusPill
import com.example.ui.formatTtlLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConversationScreen(
    conversation: Conversation,
    messagesState: UiState<List<DecryptedChatMessage>>,
    pendingAttachment: PendingAttachment?,
    transportState: TransportUiState,
    isBusy: Boolean,
    onBack: () -> Unit,
    onSend: (plaintext: String, allowRecipientSave: Boolean) -> Unit,
    onAttachUri: (Uri, forceType: String?) -> Unit,
    onClearAttachment: () -> Unit,
    onToggleMediaPermission: (messageId: String, allow: Boolean) -> Unit,
    onShredMessage: (messageId: String) -> Unit,
    onUpdateAutoDelete: (Long) -> Unit,
    showBackButton: Boolean = true
) {
    BackHandler(enabled = showBackButton, onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var messageInput by remember { mutableStateOf("") }
    var allowRecipientSave by remember { mutableStateOf(false) }
    var showTimerMenu by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var pendingLinkReport by remember { mutableStateOf<LinkScanReport?>(null) }
    var bytesPendingExport by remember { mutableStateOf<ByteArray?>(null) }
    var exportNotice by remember { mutableStateOf<String?>(null) }

    val listState = rememberLazyListState()

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachUri(uri, "IMAGE")
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAttachUri(uri, "VIDEO")
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onAttachUri(uri, "FILE")
    }

    val createDocumentExporter = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val bytes = bytesPendingExport
        bytesPendingExport = null
        if (destUri != null && bytes != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { it.write(bytes) }
                    }.isSuccess
                }
                exportNotice = if (ok) "Media saved with sender permission." else "Failed to export file."
            }
        }
    }

    val messageCount = (messagesState as? UiState.Success)?.data?.size ?: 0
    LaunchedEffect(messageCount) {
        if (messageCount > 0) {
            listState.animateScrollToItem(messageCount - 1)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack, modifier = Modifier.testTag("chat_back_button")) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = "E2EE",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = conversation.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = conversation.memberHandles.joinToString(", ") { "@$it" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                },
                actions = {
                    Box {
                        FilterChip(
                            selected = true,
                            onClick = { showTimerMenu = true },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.AutoDelete,
                                    contentDescription = "Auto-delete",
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(formatTtlLabel(conversation.autoDeleteSeconds)) },
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .testTag("chat_timer_chip")
                        )
                        DropdownMenu(
                            expanded = showTimerMenu,
                            onDismissRequest = { showTimerMenu = false }
                        ) {
                            listOf(10L, 30L, 60L, 300L, 3600L, 86400L).forEach { sec ->
                                DropdownMenuItem(
                                    text = { Text("Self-destruct: ${formatTtlLabel(sec)}") },
                                    onClick = {
                                        showTimerMenu = false
                                        onUpdateAutoDelete(sec)
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            // Transport & Anti-Screenshot bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TransportStatusPill(
                        transport = transportState.activeTransport,
                        isTestOverride = transportState.failoverOverride != FailoverTestOverride.AUTO_REAL
                    )
                    Text(
                        text = "Screenshots Blocked",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (!exportNotice.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(exportNotice!!, style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = { exportNotice = null }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                when (messagesState) {
                    is UiState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    is UiState.Error -> {
                        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = messagesState.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    is UiState.Success -> {
                        if (messagesState.data.isEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    Icons.Default.Security,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "E2EE Ephemeral Channel Ready",
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "All messages auto-destruct in ${formatTtlLabel(conversation.autoDeleteSeconds)} and are committed to the SHA-256 private ledger.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(messagesState.data, key = { it.raw.id }) { msg ->
                                    EncryptedMessageBubble(
                                        msg = msg,
                                        onScanAndOpenLink = { url ->
                                            pendingLinkReport = LinkScanner.analyzeUrl(url)
                                        },
                                        onToggleSavePermission = { allow ->
                                            onToggleMediaPermission(msg.raw.id, allow)
                                        },
                                        onSavePermittedMedia = { bytes, fileName ->
                                            bytesPendingExport = bytes
                                            createDocumentExporter.launch(fileName)
                                        },
                                        onShredNow = { onShredMessage(msg.raw.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Pending media attachment preview + explicit permission toggle
            if (pendingAttachment != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${pendingAttachment.messageType}: ${pendingAttachment.fileName}",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                Text(
                                    text = "${pendingAttachment.bytes.size / 1024} KB · AES-256-GCM Encrypted",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(onClick = onClearAttachment) {
                                Icon(Icons.Default.Close, contentDescription = "Remove attachment")
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (allowRecipientSave) {
                                    "Recipient permitted to save/share"
                                } else {
                                    "Protected: Recipient save/share blocked"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (allowRecipientSave) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                            )
                            Switch(
                                checked = allowRecipientSave,
                                onCheckedChange = { allowRecipientSave = it },
                                modifier = Modifier.testTag("media_permission_switch")
                            )
                        }
                    }
                }
            }

            // Composer row
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        IconButton(
                            onClick = { showAttachMenu = true },
                            modifier = Modifier.testTag("attach_media_button")
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = "Attach encrypted media")
                        }
                        DropdownMenu(
                            expanded = showAttachMenu,
                            onDismissRequest = { showAttachMenu = false }
                        ) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) },
                                text = { Text("Encrypted Photo") },
                                onClick = {
                                    showAttachMenu = false
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Default.Videocam, contentDescription = null) },
                                text = { Text("Encrypted Video") },
                                onClick = {
                                    showAttachMenu = false
                                    videoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                    )
                                }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Default.AttachFile, contentDescription = null) },
                                text = { Text("Encrypted File") },
                                onClick = {
                                    showAttachMenu = false
                                    filePicker.launch(arrayOf("*/*"))
                                }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = messageInput,
                        onValueChange = { messageInput = it },
                        placeholder = { Text("Encrypted message (Enter to send)...") },
                        maxLines = 4,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .weight(1f)
                            .onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown &&
                                    keyEvent.key == Key.Enter &&
                                    !keyEvent.isShiftPressed &&
                                    !isBusy &&
                                    (messageInput.isNotBlank() || pendingAttachment != null)
                                ) {
                                    val textToSend = messageInput
                                    messageInput = ""
                                    onSend(textToSend, allowRecipientSave)
                                    true
                                } else {
                                    false
                                }
                            }
                            .testTag("message_composer_input")
                    )

                    Spacer(modifier = Modifier.width(6.dp))

                    IconButton(
                        onClick = {
                            val textToSend = messageInput
                            messageInput = ""
                            onSend(textToSend, allowRecipientSave)
                        },
                        enabled = !isBusy && (messageInput.isNotBlank() || pendingAttachment != null),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.primary)
                            .testTag("send_message_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send encrypted message",
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
    }

    pendingLinkReport?.let { report ->
        LinkSecurityDialog(
            report = report,
            onDismiss = { pendingLinkReport = null },
            onOpenConfirmed = { url ->
                pendingLinkReport = null
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EncryptedMessageBubble(
    msg: DecryptedChatMessage,
    onScanAndOpenLink: (String) -> Unit,
    onToggleSavePermission: (Boolean) -> Unit,
    onSavePermittedMedia: (ByteArray, String) -> Unit,
    onShredNow: () -> Unit
) {
    val alignEnd = msg.isFromSelf
    val bubbleColor = if (alignEnd) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val urgentColor = if (msg.remainingSeconds <= 10L) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start
    ) {
        Surface(
            color = bubbleColor,
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (alignEnd) 18.dp else 4.dp,
                bottomEnd = if (alignEnd) 4.dp else 18.dp
            ),
            modifier = Modifier
                .widthIn(max = 320.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "@${msg.raw.senderHandle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.AutoDelete,
                            contentDescription = "Self-destruct countdown",
                            tint = urgentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "${msg.remainingSeconds}s",
                            style = MaterialTheme.typography.labelSmall,
                            color = urgentColor
                        )
                    }
                }

                // Decrypted media attachment section
                if (msg.decryptedMediaBytes != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    if (msg.raw.messageType == "IMAGE") {
                        val bmp = remember(msg.raw.id) {
                            BitmapFactory.decodeByteArray(msg.decryptedMediaBytes, 0, msg.decryptedMediaBytes.size)
                        }
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = msg.raw.mediaFileName ?: "Encrypted photo",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (msg.raw.messageType == "VIDEO") Icons.Default.Videocam else Icons.Default.AttachFile,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = msg.raw.mediaFileName ?: "Encrypted File",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = "${msg.decryptedMediaBytes.size / 1024} KB · ${msg.raw.mediaMimeType ?: "binary"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    if (msg.isFromSelf) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (msg.raw.allowRecipientSave) "Save/Share: ALLOWED" else "Save/Share: LOCKED",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (msg.raw.allowRecipientSave) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                            )
                            TextButton(
                                onClick = { onToggleSavePermission(!msg.raw.allowRecipientSave) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    if (msg.raw.allowRecipientSave) Icons.Default.LockOpen else Icons.Default.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (msg.raw.allowRecipientSave) "Revoke" else "Grant Save", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else {
                        if (msg.raw.allowRecipientSave) {
                            OutlinedButton(
                                onClick = {
                                    onSavePermittedMedia(
                                        msg.decryptedMediaBytes,
                                        msg.raw.mediaFileName ?: "elites_media"
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.media_permission_granted), style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Lock,
                                    contentDescription = "Locked",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.media_permission_locked),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = msg.plaintext,
                    style = MaterialTheme.typography.bodyLarge
                )

                // Detected URLs with pre-open malicious link scan chips
                if (msg.detectedUrls.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        msg.detectedUrls.forEach { url ->
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .clickable { onScanAndOpenLink(url) }
                                    .testTag("scan_link_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Link,
                                        contentDescription = "Scan link before opening",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Scan URL: ${url.take(28)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Verified,
                            contentDescription = "Ledger verified",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Blk #${msg.raw.blockIndex} · ${msg.raw.ledgerHash.take(8)} · ${msg.raw.transportChannel.take(5)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onShredNow,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.DeleteForever,
                            contentDescription = "Shred message immediately",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkSecurityDialog(
    report: LinkScanReport,
    onDismiss: () -> Unit,
    onOpenConfirmed: (String) -> Unit
) {
    val (icon, color, title) = when (report.riskLevel) {
        LinkRiskLevel.SAFE -> Triple(Icons.Default.CheckCircle, MaterialTheme.colorScheme.primary, "Link Scan: Safe")
        LinkRiskLevel.CAUTION -> Triple(Icons.Default.Warning, MaterialTheme.colorScheme.tertiary, "Link Scan: Caution")
        LinkRiskLevel.DANGEROUS -> Triple(Icons.Default.Dangerous, MaterialTheme.colorScheme.error, "Malicious Threat Detected")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(icon, contentDescription = title, tint = color, modifier = Modifier.size(32.dp)) },
        title = { Text(title, color = color) },
        text = {
            Column {
                Text(
                    text = "Host: ${report.host}",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = report.normalizedUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                report.findings.forEach { finding ->
                    Text(
                        text = "• $finding",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onOpenConfirmed(report.normalizedUrl) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (report.riskLevel == LinkRiskLevel.DANGEROUS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            ) {
                Text(if (report.riskLevel == LinkRiskLevel.DANGEROUS) "Open Anyway" else "Open Verified Link")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Block & Close") }
        }
    )
}
