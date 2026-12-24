package app.eco

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import app.eco.core.Hosts
import app.eco.core.PageResult
import app.eco.core.parseTikTokData
import app.eco.core.photoPostAsVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/**
 * Second attempt for links: opens the page in Android's own browser component, unseen, when TikTok does not
 * answer the direct request. It can only load TikTok's servers and keeps nothing afterwards.
 */
class TikTokBrowser(private val context: Context) {
    class Page(val result: PageResult, val cookies: String)

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun read(url: String): Page? = withContext(Dispatchers.Main) {
        val web = runCatching { WebView(context) }.getOrNull() ?: return@withContext null
        try {
            web.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkImage = true
                userAgentString = USER_AGENT
            }
            web.webViewClient = TikTokOnly
            web.loadUrl(url)
            var askedAsVideo = false
            withTimeoutOrNull(25_000) {
                while (true) {
                    delay(400)
                    val data = web.evaluate(READ_DATA) ?: continue
                    val asVideo = web.url?.let(::photoPostAsVideo)
                    if (asVideo != null && !askedAsVideo) { askedAsVideo = true; web.loadUrl(asVideo); continue }
                    val result = parseTikTokData(data)
                    if (result != PageResult.Unreadable)
                        return@withTimeoutOrNull Page(result, CookieManager.getInstance().getCookie("https://www.tiktok.com/").orEmpty())
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } finally {
            web.stopLoading()
            web.clearCache(true)
            web.destroy()
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
        }
    }

    private suspend fun WebView.evaluate(js: String): String? = suspendCancellableCoroutine { c ->
        evaluateJavascript(js) { r -> c.resume(runCatching { Json.decodeFromString<String?>(r) }.getOrNull()) }
    }

    private object TikTokOnly : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            !Hosts.isTikTokSite(request.url.toString())

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            val local = request.url.scheme == "blob" || request.url.scheme == "data"
            return if (local || Hosts.isTikTokPage(url)) null
            else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"
        private const val READ_DATA =
            "(function(){var e=document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__');return e?e.textContent:null})()"
    }
}
