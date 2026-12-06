package com.takesticker.data

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reads the sticker folders the user selected through the Storage Access
 * Framework. No root, no WhatsApp login, no WebView and no INTERNET permission.
 *
 * The original .webp files stay in WhatsApp's own folders. This repository only
 * keeps an index (URI + metadata) in memory.
 */
object StickerRepository {

    private const val PREFS_NAME = "take_sticker"
    private const val KEY_FOLDERS = "sticker_folders"
    private const val MAX_STICKER_BYTES = 12L * 1024L * 1024L
    private const val HEADER_BYTES = 64 * 1024
    private const val MAX_DEPTH = 8

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _folders = MutableStateFlow<List<StickerFolder>>(emptyList())
    val folders: StateFlow<List<StickerFolder>> = _folders.asStateFlow()

    private val _stickers = MutableStateFlow<List<Sticker>>(emptyList())
    val stickers: StateFlow<List<Sticker>> = _stickers.asStateFlow()

    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    private var scanJob: Job? = null
    private val scanGeneration = AtomicInteger(0)

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val appContext = context.applicationContext
        _folders.value = loadFolders(appContext)
        if (_folders.value.isNotEmpty()) {
            refresh(appContext)
        }
    }

    suspend fun addFolder(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (_folders.value.any { it.uri == uri }) return@withContext false

        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(uri, flags)
        }

        val tree = runCatching { DocumentFile.fromTreeUri(appContext, uri) }.getOrNull()
        if (tree == null || !tree.canRead()) {
            runCatching {
                appContext.contentResolver.releasePersistableUriPermission(uri, flags)
            }
            return@withContext false
        }

        val label = tree.name?.takeIf { it.isNotBlank() } ?: "Folder stiker"
        _folders.update { current ->
            if (current.any { it.uri == uri }) current else current + StickerFolder(uri, label)
        }
        saveFolders(appContext)
        refresh(appContext)
        true
    }

    suspend fun removeFolder(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (_folders.value.none { it.uri == uri }) return@withContext false

        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        _folders.update { current -> current.filterNot { it.uri == uri } }
        saveFolders(appContext)
        refresh(appContext)
        true
    }

    fun refresh(context: Context) {
        val appContext = context.applicationContext
        val generation = scanGeneration.incrementAndGet()
        scanJob?.cancel()
        scanJob = scope.launch {
            _state.value = ScanState.Scanning
            val currentFolders = _folders.value
            if (currentFolders.isEmpty()) {
                if (generation != scanGeneration.get()) return@launch
                _stickers.value = emptyList()
                _state.value = ScanState.Done(0, 0)
                return@launch
            }

            val result = try {
                val found = LinkedHashMap<String, Sticker>()
                var warnings = 0

                for (folder in currentFolders) {
                    if (generation != scanGeneration.get()) return@launch
                    val tree = runCatching {
                        DocumentFile.fromTreeUri(appContext, folder.uri)
                    }.getOrNull()
                    if (tree == null || !tree.canRead()) {
                        warnings++
                        continue
                    }
                    val folderWarnings = intArrayOf(0)
                    scanDirectory(appContext, tree, found, 0, folderWarnings)
                    warnings += folderWarnings[0]
                }

                val sorted = found.values.sortedWith(
                    compareByDescending<Sticker> { it.lastModified }
                        .thenBy { it.displayName.lowercase(Locale.ROOT) }
                )
                Result.success(sorted to warnings)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != scanGeneration.get()) return@launch

            result.onSuccess { (list, warnings) ->
                _stickers.value = list
                _state.value = ScanState.Done(list.size, warnings)
            }.onFailure { error ->
                _state.value = ScanState.Error(error.message ?: "Gagal memindai folder")
            }
        }
    }

    private fun scanDirectory(
        context: Context,
        directory: DocumentFile,
        output: MutableMap<String, Sticker>,
        depth: Int,
        warnings: IntArray
    ) {
        if (depth > MAX_DEPTH) return

        val children = runCatching { directory.listFiles() }.getOrElse {
            warnings[0]++
            return
        }

        for (child in children) {
            val name = child.name ?: continue

            if (child.isDirectory) {
                if (shouldSkipDirectory(name)) continue
                scanDirectory(context, child, output, depth + 1, warnings)
                continue
            }

            if (!name.endsWith(".webp", ignoreCase = true)) continue

            val size = child.length()
            if (size <= 0L || size > MAX_STICKER_BYTES) {
                warnings[0]++
                continue
            }

            val sticker = readSticker(context, child, name, size)
            if (sticker == null) {
                warnings[0]++
            } else {
                output.putIfAbsent(sticker.key, sticker)
            }
        }
    }

    private fun readSticker(
        context: Context,
        file: DocumentFile,
        name: String,
        size: Long
    ): Sticker? {
        val info = readInfo(context, file.uri) ?: return null
        return Sticker(
            key = "${name.lowercase(Locale.ROOT)}:$size",
            uri = file.uri,
            displayName = name,
            width = info.width,
            height = info.height,
            animated = info.animated,
            sizeBytes = size,
            lastModified = file.lastModified()
        )
    }

    private fun readInfo(context: Context, uri: Uri): WebpInfo.Info? {
        val header = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(HEADER_BYTES)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                if (total == 0) null else buffer.copyOf(total)
            }
        }.getOrNull()

        if (header != null) {
            WebpInfo.parse(header)?.let { return it }
        }

        // Fallback for files whose header parser is stricter than the decoder.
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        return WebpInfo.Info(options.outWidth, options.outHeight, animated = false)
    }

    private fun shouldSkipDirectory(name: String): Boolean {
        if (name.startsWith(".")) return true
        return name in SKIP_DIRECTORIES
    }

    private fun loadFolders(context: Context): List<StickerFolder> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getStringSet(KEY_FOLDERS, emptySet()).orEmpty().toSet()
        if (stored.isEmpty()) return emptyList()

        val persisted = context.contentResolver.persistedUriPermissions
        return stored.mapNotNull { raw ->
            val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return@mapNotNull null
            val granted = persisted.any { it.uri == uri && it.isReadPermission }
            if (!granted) return@mapNotNull null

            val label = runCatching {
                DocumentFile.fromTreeUri(context, uri)?.name
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Folder stiker"

            StickerFolder(uri, label)
        }.distinctBy { it.uri }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    private fun saveFolders(context: Context) {
        val values = _folders.value.map { it.uri.toString() }.toSet()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_FOLDERS, values)
            .apply()
    }

    private val SKIP_DIRECTORIES = setOf(
        "WhatsApp Images",
        "WhatsApp Video",
        "WhatsApp Audio",
        "WhatsApp Voice Notes",
        "WhatsApp Documents",
        "WhatsApp Animated Gifs",
        "WhatsApp Profile Photos",
        "WhatsApp Wallpaper",
        "Backups",
        "Databases",
        "Cache",
        "Logs",
        ".Statuses"
    )
}
