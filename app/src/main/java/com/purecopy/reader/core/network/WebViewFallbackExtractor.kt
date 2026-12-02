package com.purecopy.reader.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Ad-blocking headless WebView fallback extractor.
 * Used only when API v3 encounters upstream rate-limit/risk-control or when
 * extracting web-only light novel / comic pages.
 */
@Singleton
class WebViewFallbackExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchRenderedText(
        url: String,
        jsExtractScript: String = "document.documentElement.outerHTML",
        timeoutMs: Long = 15_000L,
    ): String? = withContext(Dispatchers.Main) {
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val webView = WebView(context)
                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }

                var finished = false
                fun finish(result: String?) {
                    if (finished) return
                    finished = true
                    runCatching {
                        webView.stopLoading()
                        webView.destroy()
                    }
                    if (cont.isActive) cont.resume(result)
                }

                webView.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val host = request?.url?.host?.lowercase().orEmpty()
                        val isAd = CopyMangaDefaults.AD_BLOCK_HOST_KEYWORDS.any { host.contains(it) }
                        if (isAd) {
                            return WebResourceResponse(
                                "text/plain",
                                "utf-8",
                                ByteArrayInputStream(ByteArray(0)),
                            )
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        view?.evaluateJavascript(jsExtractScript) { raw ->
                            val unescaped = raw
                                ?.removeSurrounding("\"")
                                ?.replace("\\u003C", "<")
                                ?.replace("\\u003E", ">")
                                ?.replace("\\n", "\n")
                                ?.replace("\\\"", "\"")
                            finish(unescaped)
                        }
                    }
                }

                cont.invokeOnCancellation {
                    runCatching {
                        webView.stopLoading()
                        webView.destroy()
                    }
                }

                webView.loadUrl(url)
            }
        }
    }
}
