package com.toongod.mobile.data.util

import java.net.URI

/**
 * Pure URL normalization and domain-swap helpers so Favorites and History keep working
 * even if the user updates the ToonGod domain extension in Settings.
 */
object UrlHelper {

    fun resolveUrl(rawUrl: String?, baseUrl: String): String {
        val cleaned = rawUrl?.trim().orEmpty()
        if (cleaned.isEmpty()) return ""
        if (cleaned.startsWith("data:", ignoreCase = true)) return ""
        val normalizedBase = baseUrl.trimEnd('/')
        return when {
            cleaned.startsWith("http://", ignoreCase = true) ||
                cleaned.startsWith("https://", ignoreCase = true) -> cleaned
            cleaned.startsWith("//") -> {
                val scheme = if (normalizedBase.startsWith("http://", ignoreCase = true)) "http:" else "https:"
                "$scheme$cleaned"
            }
            cleaned.startsWith("/") -> "$normalizedBase$cleaned"
            else -> "$normalizedBase/$cleaned"
        }
    }

    fun pathKey(urlOrPath: String): String {
        val trimmed = urlOrPath.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            val path = uri.rawPath.orEmpty().ifEmpty { "/" }
            val query = uri.rawQuery
            if (query.isNullOrEmpty()) path else "$path?$query"
        } catch (_: Exception) {
            trimmed
        }
    }

    fun reanchorToBase(urlOrPath: String, baseUrl: String): String {
        val cleaned = urlOrPath.trim()
        if (cleaned.isEmpty()) return baseUrl.trimEnd('/')
        val key = pathKey(cleaned)
        return resolveUrl(key, baseUrl)
    }

    fun resolveCoverForDisplay(coverUrl: String, seriesUrl: String, activeBaseUrl: String): String {
        if (coverUrl.isBlank()) return ""
        return try {
            val coverHost = URI(coverUrl).host?.lowercase().orEmpty()
            val seriesHost = URI(seriesUrl).host?.lowercase().orEmpty()
            if (coverHost.isEmpty() || coverHost == seriesHost) {
                reanchorToBase(coverUrl, activeBaseUrl)
            } else {
                coverUrl
            }
        } catch (_: Exception) {
            resolveUrl(coverUrl, activeBaseUrl)
        }
    }
}
