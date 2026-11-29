package com.toongod.mobile.data.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Shares session cookies between Android WebView and OkHttp so user-completed
 * browser verifications apply seamlessly to HTML scraping and image fetching.
 */
class WebViewCookieJar : CookieJar {

    private val cookieManager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance() }.getOrNull()?.apply {
            setAcceptCookie(true)
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val manager = cookieManager ?: return
        val urlString = url.toString()
        for (cookie in cookies) {
            manager.setCookie(urlString, cookie.toString())
        }
        runCatching { manager.flush() }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val manager = cookieManager ?: return emptyList()
        val rawCookieHeader = manager.getCookie(url.toString()).orEmpty()
        if (rawCookieHeader.isBlank()) return emptyList()

        return rawCookieHeader.split(";")
            .mapNotNull { part ->
                val trimmed = part.trim()
                if (trimmed.isEmpty()) null else Cookie.parse(url, trimmed)
            }
    }
}
