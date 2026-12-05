package com.example.data

import android.content.Context
import com.example.R
import com.example.security.BlockchainLedger
import com.example.security.CryptoEngine
import com.example.security.IdentityKeys
import com.example.security.LedgerTransactionInput
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class ElitesRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be connected before accessing the encrypted relay.")
    }

    fun observeUserVault(userId: String): Flow<UserVault?> = flow {
        val uid = requireUserId()
        check(uid == userId) { "User mismatch" }
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(UserVault::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .catch { error -> handleStreamError(error, OperationType.GET, path, uid) }
        )
    }

    fun observeContacts(userId: String): Flow<List<SavedContact>> = flow {
        val uid = requireUserId()
        check(uid == userId)
        val path = "users/$uid/contacts"
        emitAll(
            db.collection("users").document(uid).collection("contacts")
                .snapshots()
                .map { snap ->
                    snap.toObjects(SavedContact::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.handle }
                }
                .catch { error -> handleStreamError(error, OperationType.LIST, path, uid) }
        )
    }

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val uid = requireUserId()
        check(uid == userId)
        val path = "conversations"
        emitAll(
            db.collection("conversations")
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(Conversation::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error -> handleStreamError(error, OperationType.LIST, path, uid) }
        )
    }

    fun observeMessages(conversationId: String, userId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId()
        check(uid == userId)
        val path = "conversations/$conversationId/messages"
        emitAll(
            db.collection("conversations").document(conversationId).collection("messages")
                .whereArrayContains("memberUids", uid)
                .snapshots()
                .map { snap ->
                    snap.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                }
                .catch { error -> handleStreamError(error, OperationType.LIST, path, uid) }
        )
    }

    fun observeLedgerBlocks(userId: String): Flow<List<LedgerBlock>> = flow {
        val uid = requireUserId()
        check(uid == userId)
        val path = "users/$uid/ledger_blocks"
        emitAll(
            db.collection("users").document(uid).collection("ledger_blocks")
                .snapshots()
                .map { snap ->
                    snap.toObjects(LedgerBlock::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.blockIndex }
                }
                .catch { error -> handleStreamError(error, OperationType.LIST, path, uid) }
        )
    }

    fun observeWebSessions(userId: String): Flow<List<WebSession>> = flow {
        val uid = requireUserId()
        check(uid == userId)
        val path = "users/$uid/web_sessions"
        emitAll(
            db.collection("users").document(uid).collection("web_sessions")
                .snapshots()
                .map { snap ->
                    snap.toObjects(WebSession::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error -> handleStreamError(error, OperationType.LIST, path, uid) }
        )
    }

    suspend fun registerOrUpdateProfile(
        handleInput: String,
        displayName: String,
        bio: String,
        avatarIndex: Long,
        keys: IdentityKeys,
        defaultAutoDeleteSeconds: Long,
        previousHandle: String? = null
    ): Result<UserVault> {
        val normalizedHandle = handleInput.trim().lowercase().removePrefix("@")
        val cleanName = displayName.trim().take(50)
        val cleanBio = bio.trim().take(180)
        val safeTtl = defaultAutoDeleteSeconds.coerceIn(5L, 604800L)
        val safeAvatar = avatarIndex.coerceIn(0L, 11L)

        var path = "users"
        return try {
            val uid = requireUserId()
            require(normalizedHandle.matches(Regex("^[a-z0-9_]{3,24}$"))) {
                "Handle must be 3-24 lowercase letters, digits, or underscores."
            }
            require(cleanName.isNotEmpty()) { "Display name cannot be empty." }

            // Check handle availability
            path = "handles/$normalizedHandle"
            val handleDoc = db.collection("handles").document(normalizedHandle).get().await()
            if (handleDoc.exists() && handleDoc.getString("userId") != uid) {
                return Result.failure(IllegalStateException("@$normalizedHandle is already claimed."))
            }

            // Remove old handle index if handle changed
            if (!previousHandle.isNullOrBlank() && previousHandle != normalizedHandle) {
                runCatching {
                    db.collection("handles").document(previousHandle).delete().await()
                }
            }

            val userRef = db.collection("users").document(uid)
            val dirRef = db.collection("directory").document(uid)
            val handleRef = db.collection("handles").document(normalizedHandle)
            val existingVault = userRef.get().await()

            if (!existingVault.exists()) {
                path = userRef.path
                val vaultMap = mapOf(
                    "userId" to uid,
                    "handle" to normalizedHandle,
                    "displayName" to cleanName,
                    "bio" to cleanBio,
                    "avatarIndex" to safeAvatar,
                    "publicKeyBase64" to keys.publicKeyBase64,
                    "keyFingerprint" to keys.fingerprint,
                    "defaultAutoDeleteSeconds" to safeTtl,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                userRef.set(vaultMap).await()
            } else {
                path = userRef.path
                userRef.update(
                    mapOf(
                        "handle" to normalizedHandle,
                        "displayName" to cleanName,
                        "bio" to cleanBio,
                        "avatarIndex" to safeAvatar,
                        "publicKeyBase64" to keys.publicKeyBase64,
                        "keyFingerprint" to keys.fingerprint,
                        "defaultAutoDeleteSeconds" to safeTtl,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val existingDir = dirRef.get().await()
            path = dirRef.path
            if (!existingDir.exists()) {
                dirRef.set(
                    mapOf(
                        "userId" to uid,
                        "handle" to normalizedHandle,
                        "displayName" to cleanName,
                        "bio" to cleanBio,
                        "avatarIndex" to safeAvatar,
                        "publicKeyBase64" to keys.publicKeyBase64,
                        "keyFingerprint" to keys.fingerprint,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                dirRef.update(
                    mapOf(
                        "handle" to normalizedHandle,
                        "displayName" to cleanName,
                        "bio" to cleanBio,
                        "avatarIndex" to safeAvatar,
                        "publicKeyBase64" to keys.publicKeyBase64,
                        "keyFingerprint" to keys.fingerprint,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            path = handleRef.path
            if (!handleDoc.exists()) {
                handleRef.set(
                    mapOf(
                        "handle" to normalizedHandle,
                        "userId" to uid,
                        "displayName" to cleanName,
                        "publicKeyBase64" to keys.publicKeyBase64,
                        "keyFingerprint" to keys.fingerprint,
                        "avatarIndex" to safeAvatar,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                handleRef.update(
                    mapOf(
                        "displayName" to cleanName,
                        "publicKeyBase64" to keys.publicKeyBase64,
                        "keyFingerprint" to keys.fingerprint,
                        "avatarIndex" to safeAvatar,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val refreshed = userRef.get().await()
                .toObject(UserVault::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: UserVault(
                    id = uid,
                    userId = uid,
                    handle = normalizedHandle,
                    displayName = cleanName,
                    bio = cleanBio,
                    avatarIndex = safeAvatar,
                    publicKeyBase64 = keys.publicKeyBase64,
                    keyFingerprint = keys.fingerprint,
                    defaultAutoDeleteSeconds = safeTtl
                )
            Result.success(refreshed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun findAndSaveContactByHandle(handleQuery: String): Result<SavedContact> {
        val cleanHandle = handleQuery.trim().lowercase().removePrefix("@")
        var path = "handles/$cleanHandle"
        return try {
            val uid = requireUserId()
            require(cleanHandle.matches(Regex("^[a-z0-9_]{3,24}$"))) {
                "Enter a valid @handle (3-24 lowercase letters, digits, or underscores)."
            }

            val handleSnap = db.collection("handles").document(cleanHandle).get().await()
            if (!handleSnap.exists()) {
                return Result.failure(NoSuchElementException("No ElitesChat user found for @$cleanHandle."))
            }
            val contactUid = handleSnap.getString("userId")
                ?: return Result.failure(IllegalStateException("Malformed handle record."))

            path = "directory/$contactUid"
            val dirSnap = db.collection("directory").document(contactUid).get().await()
            val displayName = dirSnap.getString("displayName") ?: handleSnap.getString("displayName") ?: cleanHandle
            val bio = dirSnap.getString("bio") ?: ""
            val avatarIndex = (dirSnap.getLong("avatarIndex") ?: handleSnap.getLong("avatarIndex") ?: 0L).coerceIn(0L, 11L)
            val publicKey = dirSnap.getString("publicKeyBase64") ?: handleSnap.getString("publicKeyBase64") ?: ""
            val fingerprint = dirSnap.getString("keyFingerprint") ?: handleSnap.getString("keyFingerprint") ?: ""

            val contactRef = db.collection("users").document(uid).collection("contacts").document(contactUid)
            path = contactRef.path
            val existingContact = contactRef.get().await()
            if (!existingContact.exists()) {
                contactRef.set(
                    mapOf(
                        "contactUid" to contactUid,
                        "handle" to cleanHandle,
                        "displayName" to displayName,
                        "bio" to bio,
                        "avatarIndex" to avatarIndex,
                        "publicKeyBase64" to publicKey,
                        "keyFingerprint" to fingerprint,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                contactRef.update(
                    mapOf(
                        "handle" to cleanHandle,
                        "displayName" to displayName,
                        "bio" to bio,
                        "avatarIndex" to avatarIndex,
                        "publicKeyBase64" to publicKey,
                        "keyFingerprint" to fingerprint,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            Result.success(
                SavedContact(
                    id = contactUid,
                    contactUid = contactUid,
                    handle = cleanHandle,
                    displayName = displayName,
                    bio = bio,
                    avatarIndex = avatarIndex,
                    publicKeyBase64 = publicKey,
                    keyFingerprint = fingerprint
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun createConversation(
        title: String,
        groupChat: Boolean,
        selfVault: UserVault,
        otherContacts: List<SavedContact>,
        autoDeleteSeconds: Long
    ): Result<String> {
        var path = "conversations"
        return try {
            val uid = requireUserId()
            require(selfVault.userId == uid) { "Vault user mismatch." }
            val safeTitle = title.trim().take(80).ifEmpty { "Encrypted Thread" }
            val safeTtl = autoDeleteSeconds.coerceIn(5L, 604800L)

            val memberUids = (listOf(uid) + otherContacts.map { it.contactUid }).distinct().take(50)
            val memberKeys = (listOf(selfVault.publicKeyBase64) + otherContacts.map { it.publicKeyBase64 }).take(50)
            val memberHandles = (listOf(selfVault.handle) + otherContacts.map { it.handle }).distinct().take(50)

            val docId = if (!groupChat && otherContacts.size == 1) {
                val pair = listOf(uid, otherContacts.first().contactUid).sorted()
                "dm_${pair[0].take(16)}_${pair[1].take(16)}"
            } else if (!groupChat && otherContacts.isEmpty()) {
                "vault_${uid.take(24)}"
            } else {
                "grp_${UUID.randomUUID().toString().replace("-", "").take(20)}"
            }

            val docRef = db.collection("conversations").document(docId)
            path = docRef.path
            val existing = docRef.get().await()
            if (existing.exists()) {
                return Result.success(docId)
            }

            docRef.set(
                mapOf(
                    "title" to safeTitle,
                    "groupChat" to groupChat,
                    "ownerId" to uid,
                    "memberUids" to memberUids,
                    "memberPublicKeys" to memberKeys,
                    "memberHandles" to memberHandles,
                    "autoDeleteSeconds" to safeTtl,
                    "lastMessagePreview" to "E2EE AES-256-GCM active",
                    "lastTransportChannel" to "CLOUD_E2EE",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendEncryptedMessage(
        conversation: Conversation,
        senderVault: UserVault,
        identityKeys: IdentityKeys,
        plaintext: String,
        messageType: String,
        mediaBytes: ByteArray? = null,
        mediaMimeType: String? = null,
        mediaFileName: String? = null,
        allowRecipientSave: Boolean = false,
        autoDeleteSeconds: Long,
        transportChannel: String,
        hopPath: List<String>,
        previousLedgerBlock: LedgerBlock?
    ): Result<LedgerBlock> {
        var path = "conversations/${conversation.id}/messages"
        return try {
            val uid = requireUserId()
            require(conversation.id.isNotBlank()) { "Conversation ID missing." }
            val safeTtl = autoDeleteSeconds.coerceIn(5L, 604800L)
            val peerKey = conversation.memberPublicKeys.firstOrNull { it != identityKeys.publicKeyBase64 }
            val sessionKey = CryptoEngine.deriveConversationKey(
                conversationId = conversation.id,
                memberPublicKeys = conversation.memberPublicKeys,
                localPrivateKeyBase64 = identityKeys.privateKeyBase64,
                peerPublicKeyBase64 = peerKey
            )

            val encryptedText = CryptoEngine.encryptText(plaintext.ifBlank { "Encrypted media attachment" }, sessionKey)
            val encryptedMedia = mediaBytes?.let { bytes ->
                require(bytes.size <= 480_000) { "Encrypted media payload must be <= 480 KB for burst relay." }
                CryptoEngine.encryptBytes(bytes, sessionKey)
            }

            val nextIndex = (previousLedgerBlock?.blockIndex ?: -1L) + 1L
            val prevHash = previousLedgerBlock?.txHash ?: BlockchainLedger.GENESIS_HASH
            val nowMs = System.currentTimeMillis()
            val safeHops = hopPath.take(16).map { it.take(40) }
            val block = BlockchainLedger.createBlock(
                LedgerTransactionInput(
                    blockIndex = nextIndex,
                    previousHash = prevHash,
                    senderFingerprint = identityKeys.fingerprint,
                    conversationId = conversation.id,
                    payloadSha256 = encryptedMedia?.payloadSha256 ?: encryptedText.payloadSha256,
                    transportChannel = transportChannel,
                    hopPath = safeHops,
                    allowRecipientSave = allowRecipientSave,
                    autoDeleteSeconds = safeTtl,
                    timestampMs = nowMs
                )
            )

            val messageId = "msg_${UUID.randomUUID().toString().replace("-", "").take(20)}"
            val msgRef = db.collection("conversations").document(conversation.id)
                .collection("messages").document(messageId)
            path = msgRef.path

            val msgPayload = buildMap<String, Any> {
                put("conversationId", conversation.id)
                put("senderId", uid)
                put("senderHandle", senderVault.handle)
                put("memberUids", conversation.memberUids)
                put("ciphertext", encryptedText.ciphertextBase64)
                put("iv", encryptedText.ivBase64)
                put("messageType", messageType)
                mediaMimeType?.take(128)?.let { put("mediaMimeType", it) }
                mediaFileName?.take(160)?.let { put("mediaFileName", it) }
                encryptedMedia?.let {
                    put("mediaCiphertext", it.ciphertextBase64)
                    put("mediaIv", it.ivBase64)
                }
                put("allowRecipientSave", allowRecipientSave)
                put("autoDeleteSeconds", safeTtl)
                put("expiresAtEpochMs", nowMs + safeTtl * 1000L)
                put("transportChannel", transportChannel)
                put("ledgerHash", block.txHash)
                put("previousLedgerHash", block.previousHash)
                put("blockIndex", block.blockIndex)
                put("hopPath", safeHops)
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }

            msgRef.set(msgPayload).await()

            // Update conversation metadata
            val convRef = db.collection("conversations").document(conversation.id)
            path = convRef.path
            val preview = when (messageType) {
                "IMAGE" -> "Encrypted Photo · TTL ${safeTtl}s"
                "VIDEO" -> "Encrypted Video · TTL ${safeTtl}s"
                "FILE" -> "Encrypted File · TTL ${safeTtl}s"
                else -> "E2EE Message · TTL ${safeTtl}s"
            }
            convRef.update(
                mapOf(
                    "lastMessagePreview" to preview.take(120),
                    "lastTransportChannel" to transportChannel,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            // Append immutable ledger block
            val blockId = "blk_${nextIndex}_${block.txHash.take(10)}"
            val blockRef = db.collection("users").document(uid).collection("ledger_blocks").document(blockId)
            path = blockRef.path
            blockRef.set(
                mapOf(
                    "blockIndex" to block.blockIndex,
                    "previousHash" to block.previousHash,
                    "txHash" to block.txHash,
                    "merkleRoot" to block.merkleRoot,
                    "payloadSha256" to block.payloadSha256,
                    "senderFingerprint" to identityKeys.fingerprint,
                    "conversationId" to conversation.id,
                    "transportChannel" to transportChannel,
                    "hopPath" to safeHops,
                    "allowRecipientSave" to allowRecipientSave,
                    "autoDeleteSeconds" to safeTtl,
                    "timestampMs" to block.timestampMs,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(
                LedgerBlock(
                    id = blockId,
                    blockIndex = block.blockIndex,
                    previousHash = block.previousHash,
                    txHash = block.txHash,
                    merkleRoot = block.merkleRoot,
                    payloadSha256 = block.payloadSha256,
                    senderFingerprint = identityKeys.fingerprint,
                    conversationId = conversation.id,
                    transportChannel = transportChannel,
                    hopPath = safeHops,
                    allowRecipientSave = allowRecipientSave,
                    autoDeleteSeconds = safeTtl,
                    timestampMs = block.timestampMs
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleMediaPermission(
        conversationId: String,
        messageId: String,
        allowRecipientSave: Boolean
    ): Result<Unit> {
        val path = "conversations/$conversationId/messages/$messageId"
        return try {
            requireUserId()
            db.document(path).update(
                mapOf(
                    "allowRecipientSave" to allowRecipientSave,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateConversationTimer(conversationId: String, seconds: Long): Result<Unit> {
        val path = "conversations/$conversationId"
        return try {
            requireUserId()
            val safeTtl = seconds.coerceIn(5L, 604800L)
            db.document(path).update(
                mapOf(
                    "autoDeleteSeconds" to safeTtl,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteExpiredOrShreddedMessage(conversationId: String, messageId: String): Result<Unit> {
        val path = "conversations/$conversationId/messages/$messageId"
        return try {
            requireUserId()
            db.document(path).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun createWebCompanionSession(deviceLabel: String, identityKeys: IdentityKeys): Result<WebSession> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val sessionId = "web_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val pairingCode = "ELT-${UUID.randomUUID().toString().uppercase().take(4)}-${UUID.randomUUID().toString().uppercase().take(4)}"
            val digest = CryptoEngine.sha256Hex("${identityKeys.publicKeyBase64}:$pairingCode:${System.currentTimeMillis()}").take(32)
            val safeLabel = deviceLabel.trim().take(60).ifEmpty { "ElitesChat Web/Windows Session" }

            val ref = db.collection("users").document(uid).collection("web_sessions").document(sessionId)
            path = ref.path
            ref.set(
                mapOf(
                    "deviceLabel" to safeLabel,
                    "pairingCode" to pairingCode,
                    "sessionKeyDigest" to digest,
                    "sessionActive" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(
                WebSession(
                    id = sessionId,
                    deviceLabel = safeLabel,
                    pairingCode = pairingCode,
                    sessionKeyDigest = digest,
                    sessionActive = true
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun revokeWebSession(sessionId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("web_sessions").document(sessionId)
            path = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun handleStreamError(error: Throwable, op: OperationType, path: String, expectedUid: String): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, op, path)
        }
        throw error
    }
}
