package fr.foulee.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/*
 * The animated year in review: the template of the assets filled in memory, shown by a WebView that reaches
 * neither the network, nor the files, nor any other page.
 */
object RewindPage {
    /** A made-up origin: nothing is ever asked to it. */
    const val ORIGIN = "https://bilan.foulee.invalid/"

    const val WIDTH = 1080
    const val HEIGHT = 1920

    /** A PNG of one slide, base64: far below this. */
    private const val MAX_IMAGE_CHARS = 12_000_000
    private const val MAX_SLIDES = 100
    private const val AVATAR_PX = 120

    private val script = Regex("<script>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)

    fun template(context: Context) = context.assets.open("gabarit.html").bufferedReader().use { it.readText() }

    /** Same as `rendre` of outils/rewind/rendu.py: the CSP only allows the script whose fingerprint it holds. */
    fun fill(template: String, json: String): String {
        val code = checkNotNull(script.find(template)).groupValues[1]
        val fingerprint = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(code.toByteArray()), Base64.NO_WRAP)
        // Only `<` can close the script element; < is still plain JSON
        return template.replace("__CSP_SCRIPT__", "'sha256-$fingerprint'").replace("__DONNEES__", json.replace("<", "\\u003c"))
    }

    /** What the page hands over: null unless it is the picture of a slide. */
    fun slide(index: Int, png: String?): Bitmap? {
        if (index !in 0 until MAX_SLIDES || png == null || png.length > MAX_IMAGE_CHARS) return null
        val bytes = runCatching { Base64.decode(png, Base64.DEFAULT) }.getOrNull() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth != WIDTH || bounds.outHeight != HEIGHT) return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /** A small square picture as a `data:` URI, the only images the page may show. */
    fun dataUri(picture: Bitmap): String {
        val side = minOf(picture.width, picture.height)
        val square = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
        val out = ByteArrayOutputStream()
        Bitmap.createScaledBitmap(square, AVATAR_PX, AVATAR_PX, true).compress(Bitmap.CompressFormat.JPEG, 85, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Throws when the phone has no usable WebView. [onSlide] hears of each slide shown (from 0). */
    @SuppressLint("SetJavaScriptEnabled")
    fun webView(context: Context, onSlide: (Int) -> Unit = {}, onLoaded: () -> Unit = {}): WebView = WebView(context).apply {
        WebView.setWebContentsDebuggingEnabled(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        setBackgroundColor(Color.BLACK)
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        // The slides are drawn in their own size: the text size of the phone must not move them
        settings.textZoom = 100
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = WebView.OVER_SCROLL_NEVER
        isLongClickable = false
        setOnLongClickListener { true }
        isHapticFeedbackEnabled = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.url.scheme == "data" || request.url.scheme == "blob") null else WebResourceResponse("text/plain", "utf-8", 403, "Refus", emptyMap(), ByteArray(0).inputStream())
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                url.substringAfter('#', "").toIntOrNull()?.let { onSlide(it - 1) }
            }
            override fun onPageFinished(view: WebView, url: String) = onLoaded()
        }
    }

    fun load(web: WebView, html: String) = web.loadDataWithBaseURL(ORIGIN, html, "text/html", "utf-8", null)
}
