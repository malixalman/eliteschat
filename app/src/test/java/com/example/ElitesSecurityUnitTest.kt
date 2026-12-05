package com.example

import com.example.security.BlockchainLedger
import com.example.security.CryptoEngine
import com.example.security.LedgerTransactionInput
import com.example.security.LedgerVerificationNode
import com.example.security.LinkRiskLevel
import com.example.security.LinkScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ElitesSecurityUnitTest {

    @Test
    fun aesGcmEncryptionAndDecryptionRoundTrip() {
        val key = CryptoEngine.deriveConversationKey(
            conversationId = "conv_test_1",
            memberPublicKeys = listOf("pubA", "pubB")
        )
        val secret = "Zero-PII encrypted payload with https://example.org"
        val enc = CryptoEngine.encryptText(secret, key)

        assertNotEquals(secret, enc.ciphertextBase64)
        val dec = CryptoEngine.decryptText(enc.ciphertextBase64, enc.ivBase64, key)
        assertEquals(secret, dec)
    }

    @Test
    fun blockchainLedgerDetectsSingleByteTamper() {
        val block0 = BlockchainLedger.createBlock(
            LedgerTransactionInput(
                blockIndex = 0L,
                previousHash = BlockchainLedger.GENESIS_HASH,
                senderFingerprint = "AA:BB:CC:DD",
                conversationId = "conv_1",
                payloadSha256 = "f".repeat(64),
                transportChannel = "BLE_MESH_CHAIN",
                hopPath = listOf("node-1", "relay-2"),
                allowRecipientSave = false,
                autoDeleteSeconds = 30L,
                timestampMs = 1_700_000_000_000L
            )
        )
        val block1 = BlockchainLedger.createBlock(
            LedgerTransactionInput(
                blockIndex = 1L,
                previousHash = block0.txHash,
                senderFingerprint = "AA:BB:CC:DD",
                conversationId = "conv_1",
                payloadSha256 = "e".repeat(64),
                transportChannel = "SATELLITE_BURST",
                hopPath = listOf("node-1", "SAT-LEO"),
                allowRecipientSave = true,
                autoDeleteSeconds = 60L,
                timestampMs = 1_700_000_010_000L
            )
        )

        val validNodes = listOf(
            LedgerVerificationNode(0L, block0.previousHash, block0.txHash, "AA:BB:CC:DD", "conv_1", block0.payloadSha256, "BLE_MESH_CHAIN", listOf("node-1", "relay-2"), false, 30L, 1_700_000_000_000L),
            LedgerVerificationNode(1L, block1.previousHash, block1.txHash, "AA:BB:CC:DD", "conv_1", block1.payloadSha256, "SATELLITE_BURST", listOf("node-1", "SAT-LEO"), true, 60L, 1_700_000_010_000L)
        )
        assertTrue(BlockchainLedger.verifyChain(validNodes).isValid)

        val tamperedNodes = listOf(
            validNodes[0].copy(autoDeleteSeconds = 31L),
            validNodes[1]
        )
        val tamperedResult = BlockchainLedger.verifyChain(tamperedNodes)
        assertFalse(tamperedResult.isValid)
        assertEquals(0L, tamperedResult.brokenAtIndex)
    }

    @Test
    fun linkScannerFlagsPhishingAndAcceptsHttps() {
        val safe = LinkScanner.analyzeUrl("https://developer.android.com/privacy")
        assertEquals(LinkRiskLevel.SAFE, safe.riskLevel)

        val dangerous = LinkScanner.analyzeUrl("http://xn--pple-43d.tk/verify-wallet?user=1")
        assertEquals(LinkRiskLevel.DANGEROUS, dangerous.riskLevel)
    }
}
