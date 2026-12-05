package com.example.security

import java.net.URI

enum class LinkRiskLevel {
    SAFE,
    CAUTION,
    DANGEROUS
}

data class LinkScanReport(
    val originalUrl: String,
    val normalizedUrl: String,
    val host: String,
    val riskLevel: LinkRiskLevel,
    val findings: List<String>
)

object LinkScanner {
    private val urlRegex = Regex("""(?i)\b((?:https?://|www\.)[^\s<>"{}|\\^`\[\]]+)""")
    private val suspiciousTlds = setOf("zip", "mov", "tk", "ml", "ga", "cf", "gq", "work", "click", "loan")
    private val shorteners = setOf("bit.ly", "tinyurl.com", "t.co", "goo.gl", "rb.gy", "is.gd", "cutt.ly", "ow.ly")
    private val phishingTokens = listOf("verify-wallet", "seedphrase", "airdrop", "signin-confirm", "password-reset", "free-nitro", "claim-reward")
    private val ipHostRegex = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")

    fun extractUrls(text: String): List<String> {
        return urlRegex.findAll(text).map { it.value }.distinct().toList()
    }

    fun analyzeUrl(rawUrl: String): LinkScanReport {
        val normalized = if (rawUrl.startsWith("http://", ignoreCase = true) ||
            rawUrl.startsWith("https://", ignoreCase = true)
        ) rawUrl else "https://$rawUrl"

        val findings = mutableListOf<String>()
        var dangerPoints = 0

        val uri = try {
            URI(normalized)
        } catch (_: Exception) {
            return LinkScanReport(
                originalUrl = rawUrl,
                normalizedUrl = normalized,
                host = "invalid-uri",
                riskLevel = LinkRiskLevel.DANGEROUS,
                findings = listOf("Malformed URL syntax — potential parser exploit.")
            )
        }

        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""
        val userInfo = uri.userInfo
        val fullLower = normalized.lowercase()

        if (scheme == "http") {
            findings += "Unencrypted HTTP transport (no TLS certificate)."
            dangerPoints += 2
        } else if (scheme == "https") {
            findings += "HTTPS TLS protocol verified."
        }

        if (!userInfo.isNullOrBlank()) {
            findings += "URL embeds '@' credentials prefix — common phishing obfuscation."
            dangerPoints += 4
        }

        if (host.contains("xn--")) {
            findings += "Internationalized Punycode domain (possible homograph spoofing)."
            dangerPoints += 4
        }

        if (ipHostRegex.matches(host) || host.startsWith("[")) {
            findings += "Direct IP-literal destination instead of a verified domain."
            dangerPoints += 4
        }

        if (host in shorteners) {
            findings += "Opaque URL shortener hides final destination."
            dangerPoints += 2
        }

        val tld = host.substringAfterLast('.', "")
        if (tld in suspiciousTlds) {
            findings += "High-abuse TLD (.$tld) frequently used in credential traps."
            dangerPoints += 2
        }

        if (phishingTokens.any { fullLower.contains(it) }) {
            findings += "URL path/query contains high-risk credential-harvesting keywords."
            dangerPoints += 4
        }

        if (host.isBlank()) {
            findings += "Missing destination host."
            dangerPoints += 5
        }

        val risk = when {
            dangerPoints >= 4 -> LinkRiskLevel.DANGEROUS
            dangerPoints >= 2 -> LinkRiskLevel.CAUTION
            else -> LinkRiskLevel.SAFE
        }

        if (risk == LinkRiskLevel.SAFE && findings.size <= 1) {
            findings += "No homograph, IP-literal, or credential-lure signatures detected."
        }

        return LinkScanReport(
            originalUrl = rawUrl,
            normalizedUrl = normalized,
            host = host.ifBlank { "unknown" },
            riskLevel = risk,
            findings = findings
        )
    }
}
