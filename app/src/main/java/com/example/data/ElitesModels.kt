package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserVault(
    @DocumentId val id: String = "",
    val userId: String = "",
    val handle: String = "",
    val displayName: String = "",
    val bio: String = "",
    val avatarIndex: Long = 0L,
    val publicKeyBase64: String = "",
    val keyFingerprint: String = "",
    val defaultAutoDeleteSeconds: Long = 30L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class DirectoryProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val handle: String = "",
    val displayName: String = "",
    val bio: String = "",
    val avatarIndex: Long = 0L,
    val publicKeyBase64: String = "",
    val keyFingerprint: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SavedContact(
    @DocumentId val id: String = "",
    val contactUid: String = "",
    val handle: String = "",
    val displayName: String = "",
    val bio: String = "",
    val avatarIndex: Long = 0L,
    val publicKeyBase64: String = "",
    val keyFingerprint: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val title: String = "",
    val groupChat: Boolean = false,
    val ownerId: String = "",
    val memberUids: List<String> = emptyList(),
    val memberPublicKeys: List<String> = emptyList(),
    val memberHandles: List<String> = emptyList(),
    val autoDeleteSeconds: Long = 30L,
    val lastMessagePreview: String = "",
    val lastTransportChannel: String = "CLOUD_E2EE",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val conversationId: String = "",
    val senderId: String = "",
    val senderHandle: String = "",
    val memberUids: List<String> = emptyList(),
    val ciphertext: String = "",
    val iv: String = "",
    val messageType: String = "TEXT",
    val mediaMimeType: String? = null,
    val mediaFileName: String? = null,
    val mediaCiphertext: String? = null,
    val mediaIv: String? = null,
    val allowRecipientSave: Boolean = false,
    val autoDeleteSeconds: Long = 30L,
    val expiresAtEpochMs: Long = 0L,
    val transportChannel: String = "CLOUD_E2EE",
    val ledgerHash: String = "",
    val previousLedgerHash: String = "",
    val blockIndex: Long = 0L,
    val hopPath: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class LedgerBlock(
    @DocumentId val id: String = "",
    val blockIndex: Long = 0L,
    val previousHash: String = "",
    val txHash: String = "",
    val merkleRoot: String = "",
    val payloadSha256: String = "",
    val senderFingerprint: String = "",
    val conversationId: String = "",
    val transportChannel: String = "CLOUD_E2EE",
    val hopPath: List<String> = emptyList(),
    val allowRecipientSave: Boolean = false,
    val autoDeleteSeconds: Long = 30L,
    val timestampMs: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WebSession(
    @DocumentId val id: String = "",
    val deviceLabel: String = "",
    val pairingCode: String = "",
    val sessionKeyDigest: String = "",
    val sessionActive: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
