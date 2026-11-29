package com.toongod.mobile.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.toongod.mobile.ToonGodMobileApp
import com.toongod.mobile.databinding.ActivityVerifyBinding

/**
 * Direct-touch visible WebView screen allowing the user to pass any site verification check
 * and share those session cookies back with the app.
 */
class VerifyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVerifyBinding
    private lateinit var app: ToonGodMobileApp
    private var manualMode = false
    private var finished = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVerifyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        app = application as ToonGodMobileApp
        UiHelpers.applyRotationPreference(this, app.prefs)

        val targetUrl = intent.getStringExtra(EXTRA_URL) ?: app.prefs.baseUrl
        manualMode = intent.getBooleanExtra(EXTRA_MANUAL_MODE, false)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(binding.verifyWebView, true)

        binding.verifyWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            userAgentString = app.networkClient.userAgent
        }

        binding.verifyWebView.webChromeClient = WebChromeClient()
        binding.verifyWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                false

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                if (!manualMode && !finished && view != null) {
                    val title = view.title.orEmpty()
                    val isChallengeTitle = title.contains("Just a moment", ignoreCase = true) ||
                        title.contains("Attention Required", ignoreCase = true) ||
                        title.isBlank()
                    if (!isChallengeTitle) {
                        view.evaluateJavascript(
                            "(function(){return !!document.querySelector('.page-item-detail,.c-tabs-item__content,.reading-content,.post-title,#manga-chapters-holder');})()"
                        ) { result ->
                            if (result == "true" && !finished) {
                                finishSuccess()
                            }
                        }
                    }
                }
            }
        }

        binding.btnVerifyDone.setOnClickListener { finishSuccess() }
        binding.btnVerifyReload.setOnClickListener { binding.verifyWebView.reload() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                CookieManager.getInstance().flush()
                setResult(if (manualMode) RESULT_OK else RESULT_CANCELED)
                finish()
            }
        })

        binding.verifyWebView.loadUrl(targetUrl)
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.applyRotationPreference(this, app.prefs)
    }

    private fun finishSuccess() {
        if (finished) return
        finished = true
        CookieManager.getInstance().flush()
        setResult(RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        binding.verifyWebView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_MANUAL_MODE = "extra_manual_mode"

        fun createIntent(context: Context, url: String, manualMode: Boolean = false): Intent {
            return Intent(context, VerifyActivity::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_MANUAL_MODE, manualMode)
            }
        }
    }
}
