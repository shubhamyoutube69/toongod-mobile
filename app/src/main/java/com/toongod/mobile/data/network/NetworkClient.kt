package com.toongod.mobile.data.network

import android.content.Context
import android.webkit.WebSettings
import com.toongod.mobile.data.model.VerificationRequiredException
import com.toongod.mobile.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client matching WebView User-Agent, cookies, and dynamic site Referer headers.
 */
class NetworkClient(
    context: Context,
    private val prefs: AppPrefs
) {

    val userAgent: String = runCatching {
        WebSettings.getDefaultUserAgent(context.applicationContext)
    }.getOrDefault(FALLBACK_USER_AGENT)

    val cookieJar = WebViewCookieJar()

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en-US,en;q=0.9")

            if (original.header("Referer") == null) {
                builder.header("Referer", "${prefs.baseUrl}/")
            }
            if (original.header("Accept") == null) {
                builder.header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,image/apng,*/*;q=0.8"
                )
            }
            chain.proceed(builder.build())
        }
        .build()

    suspend fun getHtml(url: String, referer: String? = null): String = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder().url(url).get()
        if (!referer.isNullOrBlank()) {
            reqBuilder.header("Referer", referer)
        }
        executeHtmlRequest(reqBuilder.build(), url)
    }

    suspend fun postAjaxHtml(
        url: String,
        referer: String,
        formParams: Map<String, String> = emptyMap()
    ): String = withContext(Dispatchers.IO) {
        val formBody = FormBody.Builder().apply {
            formParams.forEach { (k, v) -> add(k, v) }
        }.build()

        val request = Request.Builder()
            .url(url)
            .post(formBody)
            .header("Referer", referer)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "*/*")
            .build()

        executeHtmlRequest(request, referer)
    }

    private fun executeHtmlRequest(request: Request, targetUrlForVerify: String): String {
        okHttpClient.newCall(request).execute().use { response ->
            val bodyText = response.body?.string().orEmpty()
            val cfMitigated = response.header("cf-mitigated")
            if (CloudflareDetector.isChallengeResponse(response.code, cfMitigated, bodyText)) {
                throw VerificationRequiredException(targetUrlForVerify)
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} for ${request.url}")
            }
            return bodyText
        }
    }

    fun openImageStream(url: String, referer: String): Response {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Referer", referer)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .build()

        val response = okHttpClient.newCall(request).execute()
        if (!response.isSuccessful) {
            val code = response.code
            val cfMitigated = response.header("cf-mitigated")
            val snippet = runCatching { response.peekBody(2048).string() }.getOrDefault("")
            response.close()
            if (CloudflareDetector.isChallengeResponse(code, cfMitigated, snippet)) {
                throw VerificationRequiredException(referer)
            }
            throw IOException("HTTP $code downloading image $url")
        }
        return response
    }

    companion object {
        private const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}
