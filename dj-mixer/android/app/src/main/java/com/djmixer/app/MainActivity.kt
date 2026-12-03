package com.djmixer.app

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingShare: String? = null
    private var pageReady = false

    private val pickAudio = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        fileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Backend.start(this)
        // The screen must not sleep in the middle of a mix.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        web = WebView(this)
        web.setBackgroundColor(0xFF0E0F13.toInt())
        setContentView(web)
        // Keep the page clear of the status / navigation bars (Android 15 draws edge to edge).
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "DJAndroid")

        val assets = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host != WebViewAssetLoader.DEFAULT_DOMAIN) return null
                val path = url.path ?: return null
                return when {
                    path.startsWith("/assets/api/") -> api(path.removePrefix("/assets/api/"), url)
                    path.startsWith("/assets/cache/") -> cached(path.removePrefix("/assets/cache/"))
                    else -> assets.shouldInterceptRequest(url)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // keep the app inside the mixer; open anything else in the browser
                if (request.url.host == WebViewAssetLoader.DEFAULT_DOMAIN) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) {}
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                pendingShare?.let { deliverShare(it) }
                pendingShare = null
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    pickAudio.launch("audio/*")
                    true
                } catch (_: Exception) {
                    fileCallback = null
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("לצאת מהמיקסר? המוזיקה תיעצר.")
                    .setPositiveButton("יציאה") { _, _ -> finish() }
                    .setNegativeButton("ביטול", null)
                    .show()
            }
        })

        handleShare(intent)
        web.loadUrl("https://${WebViewAssetLoader.DEFAULT_DOMAIN}/assets/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    // ------------------------------------------------------------ share from YouTube
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        if (pageReady) deliverShare(text) else pendingShare = text
    }

    private fun deliverShare(text: String) {
        val js = "window.dj && window.dj.loadShared && window.dj.loadShared(${JSONObject.quote(text)})"
        web.evaluateJavascript(js, null)
    }

    // ------------------------------------------------------------ local API
    private fun json(status: Int, body: JSONObject): WebResourceResponse {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        val reason = if (status in 200..299) "OK" else "Error"
        return WebResourceResponse(
            "application/json", "utf-8", status, reason,
            mapOf("Cache-Control" to "no-cache"), ByteArrayInputStream(bytes)
        )
    }

    /** Runs on a WebView background thread, so blocking on yt-dlp here is fine. */
    private fun api(endpoint: String, url: Uri): WebResourceResponse = try {
        when (endpoint) {
            "health" -> json(200, Backend.health())
            "search" -> json(200, Backend.search(url.getQueryParameter("q") ?: ""))
            "load" -> json(200, Backend.load(url.getQueryParameter("url") ?: ""))
            else -> json(404, JSONObject().put("error", "not found"))
        }
    } catch (e: Backend.ApiError) {
        json(e.status, JSONObject().put("error", e.message))
    } catch (e: Exception) {
        json(500, JSONObject().put("error", e.message ?: e.toString()))
    }

    private fun cached(name: String): WebResourceResponse {
        val f = Backend.cachedFile(Uri.decode(name))
            ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        val mime = when (f.extension.lowercase()) {
            "m4a", "mp4" -> "audio/mp4"
            "webm" -> "audio/webm"
            "opus", "ogg" -> "audio/ogg"
            "mp3" -> "audio/mpeg"
            else -> "application/octet-stream"
        }
        return WebResourceResponse(mime, null, 200, "OK", mapOf("Content-Length" to f.length().toString()), FileInputStream(f))
    }

    // ------------------------------------------------------------ JS bridge (saving recordings)
    inner class Bridge {
        private var out: OutputStream? = null
        private var savedAs = ""

        @JavascriptInterface
        fun recBegin(name: String, mime: String): Boolean = try {
            out?.close()
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safe)
                    put(MediaStore.Downloads.MIME_TYPE, mime.substringBefore(';'))
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DJ Mixer")
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("no uri")
                out = contentResolver.openOutputStream(uri)
                savedAs = "Downloads/DJ Mixer/$safe"
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "").apply { mkdirs() }
                val f = File(dir, safe)
                out = f.outputStream()
                savedAs = f.absolutePath
            }
            true
        } catch (e: Exception) {
            out = null
            false
        }

        @JavascriptInterface
        fun recChunk(b64: String) {
            out?.write(Base64.decode(b64, Base64.DEFAULT))
        }

        @JavascriptInterface
        fun recEnd(): String {
            out?.flush()
            out?.close()
            out = null
            runOnUiThread { Toast.makeText(this@MainActivity, "המיקס נשמר: $savedAs", Toast.LENGTH_LONG).show() }
            return savedAs
        }

        @JavascriptInterface
        fun engineVersion(): String = Backend.engineVersion
    }
}
