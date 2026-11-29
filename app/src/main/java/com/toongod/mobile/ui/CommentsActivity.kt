package com.toongod.mobile.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.toongod.mobile.ToonGodMobileApp
import com.toongod.mobile.databinding.ActivityCommentsBinding

/**
 * Direct-touch read-only comments screen that triggers lazy-loaded discussions,
 * hides surrounding page chrome/strips, and fits comments cleanly across the phone screen with no zoom.
 */
class CommentsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCommentsBinding
    private lateinit var app: ToonGodMobileApp

    private val handler = Handler(Looper.getMainLooper())
    private var safetyRevealRunnable: Runnable? = null
    private var isolationInjectedForPage = false

    private inner class CommentsJsBridge {
        @JavascriptInterface
        fun onCommentsReady() {
            handler.post {
                if (isFinishing || isDestroyed) return@post
                cancelSafetyReveal()
                binding.commentsWebView.scrollTo(0, 0)
                binding.commentsLoadingOverlay.visibility = View.GONE
            }
        }

        @JavascriptInterface
        fun onVerificationNeeded() {
            handler.post {
                if (isFinishing || isDestroyed) return@post
                cancelSafetyReveal()
                binding.commentsLoadingOverlay.visibility = View.GONE
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCommentsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        app = application as ToonGodMobileApp
        UiHelpers.applyRotationPreference(this, app.prefs)

        val targetUrl = intent.getStringExtra(EXTRA_URL) ?: app.prefs.baseUrl
        val heading = intent.getStringExtra(EXTRA_HEADING) ?: "Comments"
        binding.tvCommentsTitle.text = heading

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(binding.commentsWebView, true)

        binding.commentsWebView.setBackgroundColor(Color.parseColor("#0B0C10"))
        binding.commentsWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = app.networkClient.userAgent
        }

        binding.commentsWebView.addJavascriptInterface(CommentsJsBridge(), "AndroidCommentsBridge")
        binding.commentsWebView.webChromeClient = WebChromeClient()
        binding.commentsWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                false

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                isolationInjectedForPage = false
                binding.commentsLoadingOverlay.visibility = View.VISIBLE
                scheduleSafetyReveal()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                view?.evaluateJavascript(PREHIDE_MEDIA_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                if (!isolationInjectedForPage) {
                    isolationInjectedForPage = true
                    view?.evaluateJavascript(ISOLATE_COMMENTS_JS, null)
                }
            }
        }

        binding.btnCommentsClose.setOnClickListener { finish() }
        binding.btnCommentsReload.setOnClickListener {
            isolationInjectedForPage = false
            binding.commentsLoadingOverlay.visibility = View.VISIBLE
            scheduleSafetyReveal()
            binding.commentsWebView.reload()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })

        scheduleSafetyReveal()
        binding.commentsWebView.loadUrl(targetUrl)
    }

    override fun onResume() {
        super.onResume()
        UiHelpers.applyRotationPreference(this, app.prefs)
    }

    private fun scheduleSafetyReveal() {
        cancelSafetyReveal()
        val r = Runnable {
            if (!isFinishing && !isDestroyed) {
                binding.commentsLoadingOverlay.visibility = View.GONE
            }
        }
        safetyRevealRunnable = r
        handler.postDelayed(r, 7500L)
    }

    private fun cancelSafetyReveal() {
        safetyRevealRunnable?.let { handler.removeCallbacks(it) }
        safetyRevealRunnable = null
    }

    override fun onDestroy() {
        cancelSafetyReveal()
        binding.commentsWebView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_HEADING = "extra_heading"

        private val PREHIDE_MEDIA_JS = """
            (function() {
              try {
                if (document.getElementById('toongod-mobile-prehide')) return;
                var st = document.createElement('style');
                st.id = 'toongod-mobile-prehide';
                st.textContent =
                  'html, body { background: #0B0C10 !important; }' +
                  '.reading-content, .reading-content img, .listing-chapters_wrap { display: none !important; }';
                (document.head || document.documentElement).appendChild(st);
              } catch (e) {}
            })();
        """.trimIndent()

        private val ISOLATE_COMMENTS_JS = """
            (function() {
              try {
                var title = (document.title || '').toLowerCase();
                if (title.indexOf('just a moment') !== -1 || title.indexOf('attention required') !== -1) {
                  if (window.AndroidCommentsBridge) AndroidCommentsBridge.onVerificationNeeded();
                  return;
                }

                var vp = document.querySelector('meta[name="viewport"]');
                if (!vp) {
                  vp = document.createElement('meta');
                  vp.name = 'viewport';
                  (document.head || document.documentElement).appendChild(vp);
                }
                vp.content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no';

                function hasPageBodyLeak(el) {
                  if (!el) return true;
                  return !!el.querySelector('.reading-content, .listing-chapters_wrap, .summary__content, .profile-manga');
                }

                function findBestCommentsContainer() {
                  var wrapperSelectors = [
                    '.manga-discussion',
                    '#manga-discussion',
                    '.c-comments'
                  ];
                  for (var w = 0; w < wrapperSelectors.length; w++) {
                    var wrap = document.querySelector(wrapperSelectors[w]);
                    if (wrap && !hasPageBodyLeak(wrap)) {
                      return wrap;
                    }
                  }
                  var tightSelectors = [
                    '#disqus_thread',
                    '#wpdcom',
                    '#wpcomm',
                    '#comments',
                    '.comments-area',
                    '.wp-manga-comments',
                    '.comment-list',
                    'iframe[src*="disqus"]'
                  ];
                  for (var i = 0; i < tightSelectors.length; i++) {
                    var el = document.querySelector(tightSelectors[i]);
                    if (el && !hasPageBodyLeak(el)) {
                      return el;
                    }
                  }
                  var headings = document.querySelectorAll('h1, h2, h3, h4, h5, .c-blog__heading');
                  for (var h = 0; h < headings.length; h++) {
                    var txt = (headings[h].textContent || '').toUpperCase();
                    if (txt.indexOf('MANGA DISCUSSION') !== -1 || txt.indexOf('DISCUSSION') !== -1) {
                      var p = headings[h].parentElement;
                      if (p && !hasPageBodyLeak(p)) return p;
                      return headings[h];
                    }
                  }
                  return null;
                }

                function triggerLazyLoad() {
                  var target = findBestCommentsContainer();
                  if (target && target.scrollIntoView) {
                    target.scrollIntoView({ behavior: 'instant', block: 'start' });
                  } else {
                    window.scrollTo(0, document.body ? document.body.scrollHeight : 99999);
                  }
                  window.dispatchEvent(new Event('scroll'));
                  window.dispatchEvent(new Event('resize'));
                  var loadBtn = document.querySelector('#disqus_thread button, .dcl-btn, .btn-show-comments, [data-action="load-comments"]');
                  if (loadBtn && loadBtn.click) {
                    loadBtn.click();
                  }
                }

                function applyFullWidthIsolation(target) {
                  var styleId = 'toongod-mobile-comments-style';
                  if (!document.getElementById(styleId)) {
                    var st = document.createElement('style');
                    st.id = styleId;
                    st.textContent =
                      'html, body { background: #0B0C10 !important; color: #E2E8F0 !important; margin: 0 !important; padding: 0 !important; width: 100% !important; overflow-x: hidden !important; }' +
                      '#respond, .comment-respond, .wpd-form-wrap, .wpd-form-head, .wpd-login-to-comment { display: none !important; }' +
                      '.toongod-mobile-isolated { width: 100% !important; max-width: 100% !important; margin: 0 !important; padding: 10px 14px !important; box-sizing: border-box !important; float: none !important; position: static !important; background: #0B0C10 !important; }' +
                      '.toongod-mobile-isolated iframe { width: 100% !important; max-width: 100% !important; border: none !important; }' +
                      '.toongod-mobile-isolated img { max-width: 100% !important; height: auto !important; border-radius: 6px; }' +
                      '.toongod-mobile-hidden-sibling { display: none !important; }';
                    (document.head || document.documentElement).appendChild(st);
                  }
                  if (target) {
                    target.classList.add('toongod-mobile-isolated');
                    var cur = target;
                    while (cur && cur !== document.body && cur.parentElement) {
                      var parent = cur.parentElement;
                      var children = parent.children;
                      for (var j = 0; j < children.length; j++) {
                        if (children[j] !== cur) {
                          children[j].classList.add('toongod-mobile-hidden-sibling');
                        }
                      }
                      if (parent !== document.body) {
                        parent.style.setProperty('width', '100%', 'important');
                        parent.style.setProperty('max-width', 'none', 'important');
                        parent.style.setProperty('margin', '0', 'important');
                        parent.style.setProperty('padding', '0', 'important');
                        parent.style.setProperty('background', '#0B0C10', 'important');
                      }
                      cur = parent;
                    }
                  }
                  window.scrollTo(0, 0);
                }

                function isWidgetRendered(target) {
                  if (!target) return false;
                  var disqusIframe = target.matches('#disqus_thread')
                    ? target.querySelector('iframe')
                    : target.querySelector('#disqus_thread iframe, iframe[src*="disqus"]');
                  if (disqusIframe && disqusIframe.offsetHeight > 120) return true;
                  var wpComments = target.querySelector('#wpdcom, #wpcomm, .comment-list');
                  if (wpComments && wpComments.offsetHeight > 80) return true;
                  return false;
                }

                var attempts = 0;
                var maxAttempts = 22;
                triggerLazyLoad();

                var timer = setInterval(function() {
                  attempts++;
                  var target = findBestCommentsContainer();
                  if (isWidgetRendered(target) || attempts >= maxAttempts) {
                    clearInterval(timer);
                    if (target) {
                      applyFullWidthIsolation(target);
                    }
                    setTimeout(function() {
                      if (window.AndroidCommentsBridge) {
                        AndroidCommentsBridge.onCommentsReady();
                      }
                    }, 180);
                  } else if (attempts % 3 === 0) {
                    triggerLazyLoad();
                  }
                }, 220);
              } catch (e) {
                if (window.AndroidCommentsBridge) AndroidCommentsBridge.onCommentsReady();
              }
            })();
        """.trimIndent()

        fun createIntent(context: Context, url: String, heading: String): Intent {
            return Intent(context, CommentsActivity::class.java).apply {
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_HEADING, heading)
            }
        }
    }
}
