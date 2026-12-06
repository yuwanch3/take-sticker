package com.takesticker

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.takesticker.data.StickerRepository
import com.takesticker.databinding.ActivityMainBinding
import com.takesticker.ui.GalleryActivity
import com.takesticker.web.StickerBridge
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val hookScript: String by lazy {
        resources.openRawResource(R.raw.hook).bufferedReader().use { it.readText() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        StickerRepository.init(applicationContext)

        setupWebView()
        setupUi()
        observeStickers()

        if (savedInstanceState == null) {
            binding.webView.loadUrl(WHATSAPP_URL)
            showFirstRunHint()
        } else {
            binding.webView.restoreState(savedInstanceState)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.webView.canGoBack()) {
                    binding.webView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.webView
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = DESKTOP_USER_AGENT
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.addJavascriptInterface(StickerBridge(this), "TakeStickerBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                binding.progress.isVisible = true
                injectHook(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.progress.isVisible = false
                injectHook(view)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                injectHook(view)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                injectHook(view)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return true
                if (isWhatsAppHost(uri)) return false
                return openExternally(uri)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    Log.w(TAG, "Main frame error: ${error?.description}")
                    binding.progress.isVisible = false
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: android.webkit.RenderProcessGoneDetail?
            ): Boolean {
                Log.e(TAG, "WebView renderer gone, didCrash=${detail?.didCrash()}")
                showRendererCrash()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                binding.progress.isVisible = newProgress < 100
                binding.progress.progress = newProgress
            }

            override fun onConsoleMessage(
                consoleMessage: android.webkit.ConsoleMessage?
            ): Boolean {
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "JS: ${consoleMessage?.message()}")
                }
                return true
            }
        }

        installDocumentStartHook(webView)
    }

    private fun installDocumentStartHook(webView: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            Log.w(TAG, "DOCUMENT_START_SCRIPT not supported, using page callbacks only")
            return
        }
        runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                hookScript,
                setOf(WHATSAPP_ORIGIN, "https://*.whatsapp.com")
            )
        }.onFailure { Log.w(TAG, "Failed to install document-start hook", it) }
    }

    private fun injectHook(webView: WebView?) {
        webView ?: return
        runCatching { webView.evaluateJavascript(hookScript, null) }
    }

    private fun setupUi() {
        binding.galleryButton.setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
        binding.galleryButton.setOnLongClickListener {
            showWebViewInfo()
            true
        }
    }

    private fun observeStickers() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StickerRepository.stickers.collect { stickers ->
                    binding.galleryButton.text =
                        getString(R.string.gallery_button, stickers.size)
                }
            }
        }
    }

    private fun showFirstRunHint() {
        val prefs = getSharedPreferences("take_sticker", MODE_PRIVATE)
        if (prefs.getBoolean("hint_shown", false)) return
        prefs.edit().putBoolean("hint_shown", true).apply()
        Toast.makeText(this, R.string.login_hint, Toast.LENGTH_LONG).show()
    }

    private fun showWebViewInfo() {
        val pkg = WebViewCompat.getCurrentWebViewPackage(this)
        val supported = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        val text = getString(
            R.string.webview_version,
            pkg?.packageName ?: getString(R.string.webview_version_unknown),
            pkg?.versionName ?: getString(R.string.webview_version_unknown),
            if (supported) "aktif" else "tidak didukung"
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.webview_info)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showRendererCrash() {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle(R.string.webview_crash_title)
            .setMessage(R.string.webview_crash_message)
            .setCancelable(false)
            .setPositiveButton(R.string.reload) { _, _ -> recreate() }
            .show()
    }

    private fun isWhatsAppHost(uri: Uri): Boolean {
        val host = uri.host ?: return false
        return host == "web.whatsapp.com" ||
            host.endsWith(".whatsapp.com") ||
            host == "whatsapp.com"
    }

    private fun openExternally(uri: Uri): Boolean {
        return runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        }.getOrDefault(true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.webView.saveState(outState)
    }

    override fun onDestroy() {
        runCatching {
            binding.webView.removeJavascriptInterface("TakeStickerBridge")
            binding.webView.loadUrl("about:blank")
            binding.webView.stopLoading()
            binding.webView.destroy()
        }
        super.onDestroy()
    }

    private companion object {
        const val TAG = "TakeSticker"
        const val WHATSAPP_URL = "https://web.whatsapp.com/"
        const val WHATSAPP_ORIGIN = "https://web.whatsapp.com"

        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"
    }
}
