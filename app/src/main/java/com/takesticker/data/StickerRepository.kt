package com.takesticker.data

import android.content.Context
import android.graphics.BitmapFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest

/**
 * Stores captured stickers as `<sha256>.webp` inside the app's private files
 * directory, so the gallery survives app restarts without any database.
 */
object StickerRepository {

    private const val DIR_NAME = "stickers"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _stickers = MutableStateFlow<List<Sticker>>(emptyList())
    val stickers: StateFlow<List<Sticker>> = _stickers.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val appContext = context.applicationContext
        scope.launch {
            runCatching {
                val list = directory(appContext)
                    .listFiles { file -> file.isFile && file.extension.equals("webp", ignoreCase = true) }
                    ?.mapNotNull { file -> readSticker(file) }
                    ?.sortedBy { it.addedAt }
                    .orEmpty()
                _stickers.value = list
            }
        }
    }

    suspend fun add(context: Context, bytes: ByteArray): Sticker? = mutex.withLock {
        val hash = sha256(bytes)
        if (_stickers.value.any { it.hash == hash }) return@withLock null

        val file = File(directory(context), "$hash.webp")
        if (file.exists()) {
            val existing = readSticker(file) ?: return@withLock null
            _stickers.update { current ->
                if (current.any { it.hash == hash }) current else current + existing
            }
            return@withLock existing
        }

        val info = readInfo(bytes) ?: return@withLock null
        file.writeBytes(bytes)
        val sticker = Sticker(
            hash = hash,
            file = file,
            mime = "image/webp",
            width = info.width,
            height = info.height,
            animated = info.animated,
            sizeBytes = bytes.size.toLong(),
            addedAt = System.currentTimeMillis()
        )
        _stickers.update { current ->
            if (current.any { it.hash == hash }) current else current + sticker
        }
        sticker
    }

    suspend fun clear(context: Context) = mutex.withLock {
        directory(context).listFiles()?.forEach { it.delete() }
        _stickers.value = emptyList()
    }

    private fun directory(context: Context): File =
        File(context.filesDir, DIR_NAME).apply { mkdirs() }

    private fun readSticker(file: File): Sticker? = runCatching {
        val bytes = file.readBytes()
        val info = readInfo(bytes) ?: return@runCatching null
        Sticker(
            hash = file.nameWithoutExtension,
            file = file,
            mime = "image/webp",
            width = info.width,
            height = info.height,
            animated = info.animated,
            sizeBytes = file.length(),
            addedAt = file.lastModified()
        )
    }.getOrNull()

    private fun readInfo(bytes: ByteArray): WebpInfo.Info? {
        WebpInfo.parse(bytes)?.let { return it }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        return WebpInfo.Info(options.outWidth, options.outHeight, animated = false)
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
