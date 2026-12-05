package com.example.security

data class LedgerTransactionInput(
    val blockIndex: Long,
    val previousHash: String,
    val senderFingerprint: String,
    val conversationId: String,
    val payloadSha256: String,
    val transportChannel: String,
    val hopPath: List<String>,
    val allowRecipientSave: Boolean,
    val autoDeleteSeconds: Long,
    val timestampMs: Long
)

data class ComputedLedgerBlock(
    val blockIndex: Long,
    val previousHash: String,
    val txHash: String,
    val merkleRoot: String,
    val payloadSha256: String,
    val timestampMs: Long
)

data class ChainVerificationResult(
    val isValid: Boolean,
    val totalBlocks: Int,
    val verifiedBlocks: Int,
    val brokenAtIndex: Long? = null,
    val reason: String
)

object BlockchainLedger {
    val GENESIS_HASH: String = "0".repeat(64)

    fun createBlock(input: LedgerTransactionInput): ComputedLedgerBlock {
        val canonicalPayload = buildString {
            append(input.blockIndex).append('|')
            append(input.previousHash).append('|')
            append(input.senderFingerprint).append('|')
            append(input.conversationId).append('|')
            append(input.payloadSha256).append('|')
            append(input.transportChannel).append('|')
            append(input.hopPath.joinToString(">")).append('|')
            append(input.allowRecipientSave).append('|')
            append(input.autoDeleteSeconds).append('|')
            append(input.timestampMs)
        }
        val txHash = CryptoEngine.sha256Hex(canonicalPayload)
        val merkleRoot = CryptoEngine.sha256Hex("$txHash:${input.payloadSha256}:${input.previousHash}")
        return ComputedLedgerBlock(
            blockIndex = input.blockIndex,
            previousHash = input.previousHash,
            txHash = txHash,
            merkleRoot = merkleRoot,
            payloadSha256 = input.payloadSha256,
            timestampMs = input.timestampMs
        )
    }

    fun verifyChain(blocks: List<LedgerVerificationNode>): ChainVerificationResult {
        if (blocks.isEmpty()) {
            return ChainVerificationResult(
                isValid = true,
                totalBlocks = 0,
                verifiedBlocks = 0,
                reason = "Genesis state ready — no transactions committed yet."
            )
        }
        val ordered = blocks.sortedBy { it.blockIndex }
        var expectedPrev = GENESIS_HASH
        var verified = 0

        for (node in ordered) {
            if (node.previousHash != expectedPrev) {
                return ChainVerificationResult(
                    isValid = false,
                    totalBlocks = ordered.size,
                    verifiedBlocks = verified,
                    brokenAtIndex = node.blockIndex,
                    reason = "Previous hash mismatch at block #${node.blockIndex}"
                )
            }
            val recomputed = createBlock(
                LedgerTransactionInput(
                    blockIndex = node.blockIndex,
                    previousHash = node.previousHash,
                    senderFingerprint = node.senderFingerprint,
                    conversationId = node.conversationId,
                    payloadSha256 = node.payloadSha256,
                    transportChannel = node.transportChannel,
                    hopPath = node.hopPath,
                    allowRecipientSave = node.allowRecipientSave,
                    autoDeleteSeconds = node.autoDeleteSeconds,
                    timestampMs = node.timestampMs
                )
            )
            if (recomputed.txHash != node.txHash) {
                return ChainVerificationResult(
                    isValid = false,
                    totalBlocks = ordered.size,
                    verifiedBlocks = verified,
                    brokenAtIndex = node.blockIndex,
                    reason = "Tampered transaction digest at block #${node.blockIndex}"
                )
            }
            expectedPrev = node.txHash
            verified++
        }

        return ChainVerificationResult(
            isValid = true,
            totalBlocks = ordered.size,
            verifiedBlocks = verified,
            reason = "All $verified private ledger blocks cryptographically verified."
        )
    }
}

data class LedgerVerificationNode(
    val blockIndex: Long,
    val previousHash: String,
    val txHash: String,
    val senderFingerprint: String,
    val conversationId: String,
    val payloadSha256: String,
    val transportChannel: String,
    val hopPath: List<String>,
    val allowRecipientSave: Boolean,
    val autoDeleteSeconds: Long,
    val timestampMs: Long
)
