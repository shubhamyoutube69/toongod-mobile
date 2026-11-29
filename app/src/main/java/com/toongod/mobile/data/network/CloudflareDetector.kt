package com.toongod.mobile.data.network

/**
 * Pure detector for Cloudflare or interactive anti-bot gate pages.
 */
object CloudflareDetector {

    private val CHALLENGE_MARKERS = listOf(
        "<title>Just a moment...</title>",
        "cf-turnstile",
        "challenges.cloudflare.com",
        "_cf_chl_opt",
        "Attention Required! | Cloudflare",
        "Enable JavaScript and cookies to continue"
    )

    fun isChallengeResponse(
        statusCode: Int,
        cfMitigatedHeader: String?,
        bodySnippet: String
    ): Boolean {
        if (cfMitigatedHeader.equals("challenge", ignoreCase = true)) {
            return true
        }
        if (statusCode == 403 || statusCode == 503 || statusCode == 429) {
            if (CHALLENGE_MARKERS.any { bodySnippet.contains(it, ignoreCase = true) }) {
                return true
            }
            if (statusCode == 403 && bodySnippet.contains("cloudflare", ignoreCase = true)) {
                return true
            }
        }
        return false
    }
}
