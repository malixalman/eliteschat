package com.example.ui

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatMessage
import com.example.data.Conversation
import com.example.data.ElitesRepository
import com.example.data.LedgerBlock
import com.example.data.PreferencesStore
import com.example.data.SavedContact
import com.example.data.UiState
import com.example.data.UserVault
import com.example.data.VaultPreferences
import com.example.data.WebSession
import com.example.data.unwrapFirestoreMessage
import com.example.security.BlockchainLedger
import com.example.security.ChainVerificationResult
import com.example.security.CryptoEngine
import com.example.security.IdentityKeys
import com.example.security.LedgerVerificationNode
import com.example.security.LinkScanner
import com.example.transport.ActiveTransport
import com.example.transport.FailoverTestOverride
import com.example.transport.MeshPacket
import com.example.transport.TransportMeshEngine
import com.example.transport.TransportUiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class DecryptedChatMessage(
    val raw: ChatMessage,
    val plaintext: String,
    val decryptedMediaBytes: ByteArray?,
    val detectedUrls: List<String>,
    val remainingSeconds: Long,
    val isFromSelf: Boolean
)

data class PendingAttachment(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val messageType: String,
    val bytes: ByteArray
)

class ElitesViewModel(
    private val repository: ElitesRepository,
    private val preferencesStore: PreferencesStore,
    private val transportEngine: TransportMeshEngine,
    private val identityKeys: IdentityKeys,
    private val currentUserId: String
) : ViewModel() {

    private val _selectedConversationId = MutableStateFlow<String?>(null)
    val selectedConversationId: StateFlow<String?> = _selectedConversationId.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _pendingAttachment = MutableStateFlow<PendingAttachment?>(null)
    val pendingAttachment: StateFlow<PendingAttachment?> = _pendingAttachment.asStateFlow()

    private val _meshLocalMessages = MutableStateFlow<Map<String, List<DecryptedChatMessage>>>(emptyMap())

    private val _tamperSimulationActive = MutableStateFlow(false)
    val tamperSimulationActive: StateFlow<Boolean> = _tamperSimulationActive.asStateFlow()

    val keys: IdentityKeys = identityKeys

    val preferences: StateFlow<VaultPreferences> = preferencesStore.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), VaultPreferences())

    val transportState: StateFlow<TransportUiState> = transportEngine.state

    val vaultState: StateFlow<UiState<UserVault?>> = repository.observeUserVault(currentUserId)
        .map<UserVault?, UiState<UserVault?>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = extractFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing vault", fsErr ?: error)
            emit(UiState.Error((fsErr ?: error).unwrapFirestoreMessage("Unable to load vault profile")))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val conversationsState: StateFlow<UiState<List<Conversation>>> = repository.observeConversations(currentUserId)
        .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = extractFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing conversations", fsErr ?: error)
            emit(UiState.Error((fsErr ?: error).unwrapFirestoreMessage("Unable to load conversations")))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val contactsState: StateFlow<UiState<List<SavedContact>>> = repository.observeContacts(currentUserId)
        .map<List<SavedContact>, UiState<List<SavedContact>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = extractFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error((fsErr ?: error).unwrapFirestoreMessage("Unable to load contacts")))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val ledgerState: StateFlow<UiState<List<LedgerBlock>>> = repository.observeLedgerBlocks(currentUserId)
        .map<List<LedgerBlock>, UiState<List<LedgerBlock>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = extractFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error((fsErr ?: error).unwrapFirestoreMessage("Unable to load ledger")))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val webSessionsState: StateFlow<UiState<List<WebSession>>> = repository.observeWebSessions(currentUserId)
        .map<List<WebSession>, UiState<List<WebSession>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = extractFirestoreError(error)
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error((fsErr ?: error).unwrapFirestoreMessage("Unable to load web sessions")))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val chainVerification: StateFlow<ChainVerificationResult> = combine(
        ledgerState,
        _tamperSimulationActive
    ) { state, tamper ->
        val blocks = (state as? UiState.Success)?.data.orEmpty()
        val nodes = blocks.mapIndexed { idx, b ->
            val digest = if (tamper && idx == 0) "deadbeef".repeat(8) else b.txHash
            LedgerVerificationNode(
                blockIndex = b.blockIndex,
                previousHash = b.previousHash,
                txHash = digest,
                senderFingerprint = b.senderFingerprint,
                conversationId = b.conversationId,
                payloadSha256 = b.payloadSha256,
                transportChannel = b.transportChannel,
                hopPath = b.hopPath,
                allowRecipientSave = b.allowRecipientSave,
                autoDeleteSeconds = b.autoDeleteSeconds,
                timestampMs = b.timestampMs
            )
        }
        BlockchainLedger.verifyChain(nodes)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000L),
        ChainVerificationResult(true, 0, 0, reason = "Initializing ledger audit...")
    )

    private val tickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000L)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeMessagesState: StateFlow<UiState<List<DecryptedChatMessage>>> = _selectedConversationId
        .flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf(UiState.Success(emptyList()))
            } else {
                combine(
                    repository.observeMessages(convId, currentUserId)
                        .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                        .catch { error ->
                            val fsErr = extractFirestoreError(error)
                            if (fsErr == null && error is CancellationException) throw error
                            emit(UiState.Error((fsErr ?: error).unwrapFirestoreMessage("Unable to decrypt thread")))
                        },
                    conversationsState,
                    _meshLocalMessages,
                    tickerFlow
                ) { msgState, convsState, localMesh, nowMs ->
                    when (msgState) {
                        is UiState.Loading -> UiState.Loading
                        is UiState.Error -> UiState.Error(msgState.message)
                        is UiState.Success -> {
                            val conversation = (convsState as? UiState.Success)?.data
                                ?.firstOrNull { it.id == convId }
                            val memberKeys = conversation?.memberPublicKeys ?: listOf(identityKeys.publicKeyBase64)
                            val peerKey = memberKeys.firstOrNull { it != identityKeys.publicKeyBase64 }
                            val sessionKey = CryptoEngine.deriveConversationKey(
                                conversationId = convId,
                                memberPublicKeys = memberKeys,
                                localPrivateKeyBase64 = identityKeys.privateKeyBase64,
                                peerPublicKeyBase64 = peerKey
                            )

                            val decryptedRemote = msgState.data.mapNotNull { raw ->
                                val remaining = ((raw.expiresAtEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
                                if (raw.expiresAtEpochMs > 0L && nowMs >= raw.expiresAtEpochMs) {
                                    // Trigger self-destruct shred automatically
                                    viewModelScope.launch {
                                        repository.deleteExpiredOrShreddedMessage(convId, raw.id)
                                    }
                                    null
                                } else {
                                    val plain = CryptoEngine.decryptText(raw.ciphertext, raw.iv, sessionKey)
                                        ?: "[Encrypted payload · Key rotated]"
                                    val mediaBytes = if (!raw.mediaCiphertext.isNullOrBlank() && !raw.mediaIv.isNullOrBlank()) {
                                        CryptoEngine.decryptBytes(raw.mediaCiphertext, raw.mediaIv, sessionKey)
                                    } else {
                                        null
                                    }
                                    DecryptedChatMessage(
                                        raw = raw,
                                        plaintext = plain,
                                        decryptedMediaBytes = mediaBytes,
                                        detectedUrls = LinkScanner.extractUrls(plain),
                                        remainingSeconds = remaining,
                                        isFromSelf = raw.senderId == currentUserId
                                    )
                                }
                            }

                            val offlineMsgs = localMesh[convId].orEmpty().mapNotNull { m ->
                                val remaining = ((m.raw.expiresAtEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
                                if (nowMs >= m.raw.expiresAtEpochMs) null else m.copy(remainingSeconds = remaining)
                            }
                            UiState.Success((decryptedRemote + offlineMsgs).distinctBy { it.raw.id })
                        }
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    init {
        transportEngine.setLocalNodeLabel("node-${currentUserId.take(6)}")
        transportEngine.startMonitoring()
        transportEngine.setPacketListener { packet ->
            handleIncomingBlePacket(packet)
        }
    }

    override fun onCleared() {
        super.onCleared()
        transportEngine.stopMonitoring()
    }

    private fun handleIncomingBlePacket(packet: MeshPacket) {
        val convs = (conversationsState.value as? UiState.Success)?.data.orEmpty()
        val conv = convs.firstOrNull { it.id == packet.conversationId } ?: return
        val peerKey = conv.memberPublicKeys.firstOrNull { it != identityKeys.publicKeyBase64 }
        val sessionKey = CryptoEngine.deriveConversationKey(
            conversationId = conv.id,
            memberPublicKeys = conv.memberPublicKeys,
            localPrivateKeyBase64 = identityKeys.privateKeyBase64,
            peerPublicKeyBase64 = peerKey
        )
        val plain = CryptoEngine.decryptText(packet.ciphertextBase64, packet.ivBase64, sessionKey)
            ?: "[BLE Mesh Relay Packet]"
        val mediaBytes = if (!packet.mediaCipherBase64.isNullOrBlank() && !packet.mediaIvBase64.isNullOrBlank()) {
            CryptoEngine.decryptBytes(packet.mediaCipherBase64, packet.mediaIvBase64, sessionKey)
        } else null

        val raw = ChatMessage(
            id = packet.packetId,
            conversationId = packet.conversationId,
            senderId = packet.senderHandle,
            senderHandle = packet.senderHandle,
            memberUids = conv.memberUids,
            ciphertext = packet.ciphertextBase64,
            iv = packet.ivBase64,
            messageType = if (mediaBytes != null) "FILE" else "TEXT",
            mediaMimeType = packet.mediaMimeType,
            mediaFileName = packet.mediaFileName,
            allowRecipientSave = packet.allowRecipientSave,
            autoDeleteSeconds = packet.autoDeleteSeconds,
            expiresAtEpochMs = packet.timestampMs + packet.autoDeleteSeconds * 1000L,
            transportChannel = ActiveTransport.BLE_MESH_CHAIN.code,
            ledgerHash = packet.txHash,
            hopPath = packet.visitedNodes
        )
        val dec = DecryptedChatMessage(
            raw = raw,
            plaintext = plain,
            decryptedMediaBytes = mediaBytes,
            detectedUrls = LinkScanner.extractUrls(plain),
            remainingSeconds = packet.autoDeleteSeconds,
            isFromSelf = false
        )
        _meshLocalMessages.update { existing ->
            val currentList = existing[conv.id].orEmpty()
            existing + (conv.id to (currentList + dec))
        }
    }

    fun selectConversation(conversationId: String?) {
        _selectedConversationId.value = conversationId
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    fun registerProfile(
        handle: String,
        displayName: String,
        bio: String,
        avatarIndex: Long,
        defaultAutoDeleteSeconds: Long
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val existingHandle = (vaultState.value as? UiState.Success)?.data?.handle
            val result = repository.registerOrUpdateProfile(
                handleInput = handle,
                displayName = displayName,
                bio = bio,
                avatarIndex = avatarIndex,
                keys = identityKeys,
                defaultAutoDeleteSeconds = defaultAutoDeleteSeconds,
                previousHandle = existingHandle
            )
            result.onSuccess { vault ->
                preferencesStore.setDefaultAutoDeleteSeconds(vault.defaultAutoDeleteSeconds)
                transportEngine.setLocalNodeLabel("@${vault.handle}")
                // Auto-create Self Vault conversation so user can test E2EE immediately
                repository.createConversation(
                    title = "Self Vault (@${vault.handle})",
                    groupChat = false,
                    selfVault = vault,
                    otherContacts = emptyList(),
                    autoDeleteSeconds = vault.defaultAutoDeleteSeconds
                )
                _statusBanner.value = "Encrypted identity @${vault.handle} active."
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Failed to save profile"
            }
            _isBusy.value = false
        }
    }

    fun addContactAndOpenChat(handleQuery: String, onConversationOpened: (String) -> Unit) {
        val vault = (vaultState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val contactRes = repository.findAndSaveContactByHandle(handleQuery)
            contactRes.onSuccess { contact ->
                val convRes = repository.createConversation(
                    title = "${contact.displayName} (@${contact.handle})",
                    groupChat = false,
                    selfVault = vault,
                    otherContacts = listOf(contact),
                    autoDeleteSeconds = vault.defaultAutoDeleteSeconds
                )
                convRes.onSuccess { convId ->
                    _selectedConversationId.value = convId
                    onConversationOpened(convId)
                }.onFailure { err ->
                    _statusBanner.value = err.message ?: "Unable to start thread"
                }
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Handle lookup failed"
            }
            _isBusy.value = false
        }
    }

    fun createEphemeralGroup(
        title: String,
        selectedContacts: List<SavedContact>,
        autoDeleteSeconds: Long,
        onCreated: (String) -> Unit
    ) {
        val vault = (vaultState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createConversation(
                title = title,
                groupChat = true,
                selfVault = vault,
                otherContacts = selectedContacts,
                autoDeleteSeconds = autoDeleteSeconds
            )
            res.onSuccess { convId ->
                _selectedConversationId.value = convId
                onCreated(convId)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Could not create group"
            }
            _isBusy.value = false
        }
    }

    fun openSelfVault(onOpened: (String) -> Unit) {
        val vault = (vaultState.value as? UiState.Success)?.data ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val res = repository.createConversation(
                title = "Self Vault (@${vault.handle})",
                groupChat = false,
                selfVault = vault,
                otherContacts = emptyList(),
                autoDeleteSeconds = vault.defaultAutoDeleteSeconds
            )
            res.onSuccess { convId ->
                _selectedConversationId.value = convId
                onOpened(convId)
            }.onFailure { err ->
                _statusBanner.value = err.message ?: "Could not open Self Vault"
            }
            _isBusy.value = false
        }
    }

    fun attachMediaUri(context: Context, uri: Uri, forceType: String? = null) {
        viewModelScope.launch {
            val attachment = withContext(Dispatchers.IO) {
                readUriAttachment(context.contentResolver, uri, forceType)
            }
            if (attachment == null) {
                _statusBanner.value = "Attachment exceeds 450 KB encrypted burst limit or could not be read."
            } else {
                _pendingAttachment.value = attachment
            }
        }
    }

    fun clearPendingAttachment() {
        _pendingAttachment.value = null
    }

    private fun readUriAttachment(
        resolver: ContentResolver,
        uri: Uri,
        forceType: String?
    ): PendingAttachment? {
        return try {
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            var name = "encrypted_file"
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    name = cursor.getString(idx) ?: name
                }
            }
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (bytes.size > 460_000) return null
            val msgType = forceType ?: when {
                mime.startsWith("image/") -> "IMAGE"
                mime.startsWith("video/") -> "VIDEO"
                else -> "FILE"
            }
            PendingAttachment(uri, name, mime, msgType, bytes)
        } catch (_: Exception) {
            null
        }
    }

    fun sendMessage(
        conversation: Conversation,
        plaintext: String,
        allowRecipientSave: Boolean
    ) {
        val vault = (vaultState.value as? UiState.Success)?.data ?: return
        val attachment = _pendingAttachment.value
        if (plaintext.isBlank() && attachment == null) return

        viewModelScope.launch {
            _isBusy.value = true
            val transport = transportEngine.state.value.activeTransport
            val latestBlock = (ledgerState.value as? UiState.Success)?.data?.firstOrNull()
            val ttl = conversation.autoDeleteSeconds.coerceAtLeast(5L)

            val peerKey = conversation.memberPublicKeys.firstOrNull { it != identityKeys.publicKeyBase64 }
            val sessionKey = CryptoEngine.deriveConversationKey(
                conversationId = conversation.id,
                memberPublicKeys = conversation.memberPublicKeys,
                localPrivateKeyBase64 = identityKeys.privateKeyBase64,
                peerPublicKeyBase64 = peerKey
            )
            val encText = CryptoEngine.encryptText(plaintext.ifBlank { attachment?.fileName ?: "Encrypted media" }, sessionKey)
            val encMedia = attachment?.let { CryptoEngine.encryptBytes(it.bytes, sessionKey) }

            val meshPacket = transportEngine.transmitMeshOrSatellite(
                MeshPacket(
                    packetId = "mesh_${UUID.randomUUID().toString().take(12)}",
                    conversationId = conversation.id,
                    senderHandle = vault.handle,
                    ciphertextBase64 = encText.ciphertextBase64,
                    ivBase64 = encText.ivBase64,
                    mediaCipherBase64 = encMedia?.ciphertextBase64,
                    mediaIvBase64 = encMedia?.ivBase64,
                    mediaFileName = attachment?.fileName,
                    mediaMimeType = attachment?.mimeType,
                    allowRecipientSave = allowRecipientSave,
                    autoDeleteSeconds = ttl,
                    txHash = CryptoEngine.sha256Hex("${encText.payloadSha256}:${System.currentTimeMillis()}"),
                    visitedNodes = listOf(transportEngine.state.value.localNodeId)
                )
            )

            if (transport == ActiveTransport.CLOUD_E2EE || transportEngine.state.value.hasWifi || transportEngine.state.value.hasCellular) {
                val res = repository.sendEncryptedMessage(
                    conversation = conversation,
                    senderVault = vault,
                    identityKeys = identityKeys,
                    plaintext = plaintext,
                    messageType = attachment?.messageType ?: "TEXT",
                    mediaBytes = attachment?.bytes,
                    mediaMimeType = attachment?.mimeType,
                    mediaFileName = attachment?.fileName,
                    allowRecipientSave = allowRecipientSave,
                    autoDeleteSeconds = ttl,
                    transportChannel = transport.code,
                    hopPath = meshPacket.visitedNodes,
                    previousLedgerBlock = latestBlock
                )
                res.onFailure { err ->
                    _statusBanner.value = err.message ?: "Failed to commit encrypted message"
                }
            } else {
                // Offline BLE Mesh Chain / Satellite Burst local thread reflection
                val nowMs = System.currentTimeMillis()
                val rawMsg = ChatMessage(
                    id = meshPacket.packetId,
                    conversationId = conversation.id,
                    senderId = currentUserId,
                    senderHandle = vault.handle,
                    memberUids = conversation.memberUids,
                    ciphertext = encText.ciphertextBase64,
                    iv = encText.ivBase64,
                    messageType = attachment?.messageType ?: "TEXT",
                    mediaMimeType = attachment?.mimeType,
                    mediaFileName = attachment?.fileName,
                    allowRecipientSave = allowRecipientSave,
                    autoDeleteSeconds = ttl,
                    expiresAtEpochMs = nowMs + ttl * 1000L,
                    transportChannel = transport.code,
                    ledgerHash = meshPacket.txHash,
                    previousLedgerHash = latestBlock?.txHash ?: BlockchainLedger.GENESIS_HASH,
                    blockIndex = (latestBlock?.blockIndex ?: -1L) + 1L,
                    hopPath = meshPacket.visitedNodes
                )
                val dec = DecryptedChatMessage(
                    raw = rawMsg,
                    plaintext = plaintext.ifBlank { attachment?.fileName ?: "Encrypted media" },
                    decryptedMediaBytes = attachment?.bytes,
                    detectedUrls = LinkScanner.extractUrls(plaintext),
                    remainingSeconds = ttl,
                    isFromSelf = true
                )
                _meshLocalMessages.update { map ->
                    map + (conversation.id to (map[conversation.id].orEmpty() + dec))
                }
                _statusBanner.value = "Dispatched via ${transport.label} (${meshPacket.visitedNodes.size} hop)."
            }

            _pendingAttachment.value = null
            _isBusy.value = false
        }
    }

    fun toggleMediaPermission(conversationId: String, messageId: String, allow: Boolean) {
        viewModelScope.launch {
            repository.toggleMediaPermission(conversationId, messageId, allow)
                .onFailure { _statusBanner.value = it.message ?: "Unable to update media permission" }
        }
    }

    fun shredMessageNow(conversationId: String, messageId: String) {
        viewModelScope.launch {
            _meshLocalMessages.update { map ->
                val list = map[conversationId].orEmpty().filterNot { it.raw.id == messageId }
                map + (conversationId to list)
            }
            repository.deleteExpiredOrShreddedMessage(conversationId, messageId)
        }
    }

    fun updateConversationAutoDelete(conversationId: String, seconds: Long) {
        viewModelScope.launch {
            repository.updateConversationTimer(conversationId, seconds)
                .onSuccess { _statusBanner.value = "Auto-delete timer set to ${formatTtlLabel(seconds)}." }
                .onFailure { _statusBanner.value = it.message }
        }
    }

    fun setDefaultAutoDeleteSeconds(seconds: Long) {
        val vault = (vaultState.value as? UiState.Success)?.data
        viewModelScope.launch {
            preferencesStore.setDefaultAutoDeleteSeconds(seconds)
            if (vault != null) {
                repository.registerOrUpdateProfile(
                    handleInput = vault.handle,
                    displayName = vault.displayName,
                    bio = vault.bio,
                    avatarIndex = vault.avatarIndex,
                    keys = identityKeys,
                    defaultAutoDeleteSeconds = seconds,
                    previousHandle = vault.handle
                )
            }
            _statusBanner.value = "Global default auto-delete updated to ${formatTtlLabel(seconds)}."
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setBiometricLockEnabled(enabled) }
    }

    fun setDarkThemeEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesStore.setDarkThemeEnabled(enabled) }
    }

    fun updateNotificationPrefs(
        stealthMode: Boolean,
        soundEnabled: Boolean,
        vibrationEnabled: Boolean,
        selfDestructAlerts: Boolean,
        meshRelays: Boolean
    ) {
        viewModelScope.launch {
            preferencesStore.updateNotificationSettings(
                stealthMode = stealthMode,
                soundEnabled = soundEnabled,
                vibrationEnabled = vibrationEnabled,
                selfDestructAlerts = selfDestructAlerts,
                meshRelays = meshRelays
            )
        }
    }

    fun setFailoverOverride(override: FailoverTestOverride) {
        transportEngine.setFailoverOverride(override)
    }

    fun refreshTransportHardware() {
        transportEngine.refreshPermissionsAndHardware()
        transportEngine.startBleMesh()
    }

    fun flushSatelliteOutbox() {
        val count = transportEngine.flushSatelliteOutbox()
        _statusBanner.value = if (count > 0) {
            "Transmitted $count queued Satellite burst packet(s)."
        } else {
            "Satellite outbox is empty."
        }
    }

    fun toggleTamperSimulation() {
        _tamperSimulationActive.update { !it }
    }

    fun createWebSession(deviceLabel: String) {
        viewModelScope.launch {
            _isBusy.value = true
            repository.createWebCompanionSession(deviceLabel, identityKeys)
                .onSuccess { session ->
                    _statusBanner.value = "Web pairing code ${session.pairingCode} generated."
                }
                .onFailure { _statusBanner.value = it.message ?: "Failed to create web session" }
            _isBusy.value = false
        }
    }

    fun revokeWebSession(sessionId: String) {
        viewModelScope.launch {
            repository.revokeWebSession(sessionId)
                .onSuccess { _statusBanner.value = "Web Companion session revoked." }
        }
    }

    private fun extractFirestoreError(error: Throwable): FirebaseFirestoreException? {
        return generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
    }

    companion object {
        private const val TAG = "ElitesVM"
    }
}

fun formatTtlLabel(seconds: Long): String {
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86400 -> "${seconds / 3600}h"
        else -> "${seconds / 86400}d"
    }
}
