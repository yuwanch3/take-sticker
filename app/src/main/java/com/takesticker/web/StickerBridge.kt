package com.takesticker.web

import android.content.Context
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import com.takesticker.data.StickerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * JavaScript -> Kotlin bridge. Every method is called on a WebView worker
 * thread, so persistence happens on a background coroutine.
 */
class StickerBridge(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @JavascriptInterface
    fun onSticker(
        base64: String?,
        mime: String?,
        width: Int,
        height: Int,
        animated: Boolean,
        source: String?
    ) {
        if (mime != "image/webp") return
        if (base64.isNullOrEmpty() || base64.length > 8_000_000) return
        if (width !in 1..4096 || height !in 1..4096) return

        val bytes = try {
            Base64.decode(base64, Base64.DEFAULT)
        } catch (t: Throwable) {
            Log.w(TAG, "Invalid base64 payload", t)
            return
        }
        if (bytes.size !in 256..6_000_000) return

        scope.launch {
            runCatching { StickerRepository.add(appContext, bytes) }
                .onFailure { Log.w(TAG, "Failed to store sticker", it) }
        }
    }

    @JavascriptInterface
    fun log(message: String?) {
        Log.d(TAG, message.orEmpty())
    }

    private companion object {
        const val TAG = "TakeStickerJS"
    }
}
