package com.takesticker.data

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reads the sticker folders the user selected through the Storage Access
 * Framework. No root, no WhatsApp login, no WebView and no INTERNET permission.
 *
 * Three kinds of folder can be added:
 *  - CHAT and PACK are scanned for `.webp` files.
 *  - SAVED is never decoded. WhatsApp's backup there only names every sticker it
 *    keeps (favourites, recents, user-made), keyed by the SHA-256 fingerprint of
 *    the file. Matching those names against our files marks the favourites.
 */
object StickerRepository {

    private const val PREFS_NAME = "take_sticker"
    private const val KEY_FOLDERS = "sticker_folders_v2"
    private const val LEGACY_KEY_FOLDERS = "sticker_folders"
    private const val KEY_ONLY_FAVORITES = "only_favorites"
    private const val KEY_SAVED = "saved_folder"

    /** Real stickers are tiny; this is only a guard against reading something huge by accident. */
    private const val MAX_STICKER_BYTES = 32L * 1024 * 1024
    private const val HEADER_BYTES = 64 * 1024
    private const val MAX_DEPTH = 8
    private const val MAX_SAMPLES = 40

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _folders = MutableStateFlow<List<StickerFolder>>(emptyList())
    val folders: StateFlow<List<StickerFolder>> = _folders.asStateFlow()

    private val _stickers = MutableStateFlow<List<Sticker>>(emptyList())
    val stickers: StateFlow<List<Sticker>> = _stickers.asStateFlow()

    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    private val _onlyFavorites = MutableStateFlow(false)
    val onlyFavorites: StateFlow<Boolean> = _onlyFavorites.asStateFlow()

    /** What the gallery should show: everything, or only the stickers WhatsApp keeps. */
    val visibleStickers: StateFlow<List<Sticker>> =
        combine(_stickers, _onlyFavorites) { list, only ->
            if (only) list.filter { it.saved } else list
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    @Volatile
    private var initialized = false

    private var scanJob: Job? = null
    private val scanGeneration = AtomicInteger(0)
    private val fingerprints = ConcurrentHashMap<String, String>()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val appContext = context.applicationContext
        _folders.value = loadFolders(appContext)
        _onlyFavorites.value = prefs(appContext).getBoolean(KEY_ONLY_FAVORITES, false)
        if (_folders.value.any { it.kind != FolderKind.SAVED }) {
            refresh(appContext)
        }
    }

    suspend fun addFolder(context: Context, uri: Uri, kind: FolderKind): Boolean =
        withContext(Dispatchers.IO) {
            val appContext = context.applicationContext
            if (_folders.value.any { it.uri == uri }) return@withContext false

            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            val tree = runCatching { DocumentFile.fromTreeUri(appContext, uri) }.getOrNull()
            val readable = tree != null && canList(appContext, uri)
            if (tree == null || !readable) {
                runCatching {
                    appContext.contentResolver.releasePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                return@withContext false
            }

            // Only one saved folder makes sense; a new pick replaces the old one.
            if (kind == FolderKind.SAVED) {
                _folders.value
                    .firstOrNull { it.kind == FolderKind.SAVED }
                    ?.let { release(appContext, it.uri) }
            }

            val label = tree.name?.takeIf { it.isNotBlank() } ?: "Folder stiker"
            _folders.update { current ->
                val withoutOld = if (kind == FolderKind.SAVED) {
                    current.filterNot { it.kind == FolderKind.SAVED }
                } else {
                    current
                }
                if (withoutOld.any { it.uri == uri }) {
                    withoutOld
                } else {
                    withoutOld + StickerFolder(uri, label, kind)
                }
            }
            saveFolders(appContext)
            refresh(appContext)
            true
        }

    suspend fun removeFolder(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val removed = _folders.value.firstOrNull { it.uri == uri } ?: return@withContext false

        release(appContext, uri)
        _folders.update { current -> current.filterNot { it.uri == uri } }
        saveFolders(appContext)

        // Without the saved folder nothing can be marked as a favourite, so stop hiding everything.
        if (removed.kind == FolderKind.SAVED && _onlyFavorites.value) {
            setOnlyFavorites(appContext, false)
        }

        refresh(appContext)
        true
    }

    fun setOnlyFavorites(context: Context, value: Boolean) {
        if (_onlyFavorites.value == value) return
        _onlyFavorites.value = value
        prefs(context.applicationContext)
            .edit()
            .putBoolean(KEY_ONLY_FAVORITES, value)
            .apply()
    }

    fun refresh(context: Context) {
        val appContext = context.applicationContext
        val generation = scanGeneration.incrementAndGet()
        scanJob?.cancel()
        scanJob = scope.launch {
            _state.value = ScanState.Scanning
            val currentFolders = _folders.value
            val scanFolders = currentFolders.filter { it.kind != FolderKind.SAVED }
            val savedFolder = currentFolders.firstOrNull { it.kind == FolderKind.SAVED }

            if (scanFolders.isEmpty()) {
                if (generation != scanGeneration.get()) return@launch
                _stickers.value = emptyList()
                _state.value = ScanState.Done(0, 0, 0, savedFolder != null)
                return@launch
            }

            val result = try {
                val found = LinkedHashMap<String, Sticker>()
                val skipped = ArrayList<SkippedFile>()

                for (folder in scanFolders) {
                    if (generation != scanGeneration.get()) return@launch
                    val entries = listTree(appContext, folder, skipped)
                    if (entries == null) {
                        skipped.add(SkippedFile(folder.label, SkipCause.DIR_UNREADABLE))
                        continue
                    }
                    for (entry in entries) {
                        if (generation != scanGeneration.get()) return@launch
                        when (val inspected = inspect(appContext, entry)) {
                            is Inspection.Ok -> {
                                val sticker = Sticker(
                                    key = "${entry.name.lowercase(Locale.ROOT)}:${inspected.size}",
                                    uri = entry.uri,
                                    displayName = entry.name,
                                    width = inspected.width,
                                    height = inspected.height,
                                    animated = inspected.animated,
                                    sizeBytes = inspected.size,
                                    lastModified = entry.lastModified
                                )
                                found.putIfAbsent(sticker.key, sticker)
                            }

                            is Inspection.Failed ->
                                skipped.add(SkippedFile(entry.name, inspected.cause))
                        }
                    }
                }

                var savedNames: Set<String>? = null
                if (savedFolder != null) {
                    savedNames = loadSavedNames(appContext, savedFolder)
                    if (savedNames == null) {
                        skipped.add(SkippedFile(savedFolder.label, SkipCause.DIR_UNREADABLE))
                    }
                }

                var favorites = 0
                val withSaved = found.values.map { sticker ->
                    if (savedNames == null) {
                        sticker
                    } else {
                        val fingerprint = fingerprint(appContext, sticker)
                        val saved = fingerprint != null && savedNames.contains(fingerprint)
                        if (saved) favorites++
                        sticker.copy(saved = saved)
                    }
                }

                val sorted = withSaved.sortedWith(
                    compareByDescending<Sticker> { it.saved }
                        .thenByDescending { it.lastModified }
                        .thenBy { it.displayName.lowercase(Locale.ROOT) }
                )
                ScanResult(sorted, favorites, savedNames != null, skipped)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                null to error
            }

            if (generation != scanGeneration.get()) return@launch

            when (result) {
                is ScanResult -> {
                    _stickers.value = result.stickers
                    _state.value = ScanState.Done(
                        count = result.stickers.size,
                        warnings = result.skipped.size,
                        favorites = result.favorites,
                        savedFolderUsed = result.savedFolderUsed,
                        skipCounts = result.skipped
                            .groupingBy { it.cause }
                            .eachCount()
                            .map { (cause, count) -> SkipCount(cause, count) },
                        skipSamples = result.skipped.take(MAX_SAMPLES)
                    )
                }

                is Pair<*, *> -> {
                    val error = result.second as? Throwable
                    _state.value = ScanState.Error(error?.message ?: "Gagal memindai folder")
                }
            }
        }
    }

    private fun inspect(context: Context, entry: Entry): Inspection {
        if (entry.size > MAX_STICKER_BYTES) return Inspection.Failed(SkipCause.TOO_LARGE)

        val header = readHeader(context, entry.uri)
            ?: return Inspection.Failed(SkipCause.UNREADABLE)
        val size = if (entry.size > 0L) entry.size else header.size.toLong()

        if (isWebp(header)) {
            WebpInfo.parse(header)?.let {
                return Inspection.Ok(it.width, it.height, it.animated, size)
            }
            val bounds = decodeBounds(context, entry.uri)
            if (bounds != null) {
                return Inspection.Ok(bounds.first, bounds.second, false, size)
            }
            return Inspection.Failed(SkipCause.BROKEN_HEADER)
        }

        // Some sticker packs carry PNG/GIF files with a .webp name; Android can still decode them.
        val bounds = decodeBounds(context, entry.uri)
            ?: return Inspection.Failed(SkipCause.NOT_WEBP)
        return Inspection.Ok(bounds.first, bounds.second, false, size)
    }

    private fun readHeader(context: Context, uri: Uri): ByteArray? = try {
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
    } catch (_: Throwable) {
        null
    }

    private fun decodeBounds(context: Context, uri: Uri): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        return try {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
            if (options.outWidth > 0 && options.outHeight > 0) {
                options.outWidth to options.outHeight
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isWebp(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"

    /**
     * Lists every file in [folder] without relying on DocumentFile.length(): some
     * document providers report 0 or -1 there, which used to make a whole folder
     * look like "file dilewati". Unknown sizes are passed through as -1.
     */
    private fun listTree(
        context: Context,
        folder: StickerFolder,
        skipped: MutableList<SkippedFile>
    ): List<Entry>? {
        val resolver = context.contentResolver
        val rootId = runCatching {
            DocumentsContract.getTreeDocumentId(folder.uri)
        }.getOrNull() ?: return null

        val entries = ArrayList<Entry>()
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootId to 0)
        var rootSeen = false

        while (queue.isNotEmpty()) {
            val (documentId, depth) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                folder.uri,
                documentId
            )
            val cursor = try {
                resolver.query(childrenUri, PROJECTION, null, null, null)
            } catch (_: Throwable) {
                null
            }

            if (cursor == null) {
                if (!rootSeen) return null
                skipped.add(SkippedFile(folder.label, SkipCause.DIR_UNREADABLE))
                continue
            }
            rootSeen = true

            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(COLUMN_ID) ?: continue
                    val name = c.getString(COLUMN_NAME) ?: continue
                    val mime = c.getString(COLUMN_MIME) ?: ""
                    val modified = if (c.isNull(COLUMN_MODIFIED)) 0L else c.getLong(COLUMN_MODIFIED)
                    val size = if (c.isNull(COLUMN_SIZE)) -1L else c.getLong(COLUMN_SIZE)

                    if (mime == Document.MIME_TYPE_DIR) {
                        if (depth < MAX_DEPTH && !shouldSkipDirectory(name)) {
                            queue.add(id to depth + 1)
                        }
                        continue
                    }

                    val looksLikeSticker = name.endsWith(".webp", ignoreCase = true) ||
                        mime == "image/webp"
                    if (!looksLikeSticker) continue

                    entries.add(
                        Entry(
                            name = name,
                            uri = DocumentsContract.buildDocumentUriUsingTree(folder.uri, id),
                            size = size,
                            lastModified = modified
                        )
                    )
                }
            }
        }
        return entries
    }

    /**
     * WhatsApp names each file in Backups/Stickers by a SHA-256 fingerprint:
     * `<base64>.webp.crypt14`. Only the names are readable, which is enough.
     */
    private fun loadSavedNames(context: Context, folder: StickerFolder): Set<String>? {
        val rootId = runCatching {
            DocumentsContract.getTreeDocumentId(folder.uri)
        }.getOrNull() ?: return null
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(folder.uri, rootId)
        return try {
            context.contentResolver.query(
                childrenUri,
                arrayOf(Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val names = HashSet<String>()
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0) ?: continue
                    // Keep the base64 padding: 32 bytes always encode to 44 chars ending in "=".
                    val fingerprint = name.substringBefore('.')
                    if (fingerprint.isNotEmpty()) names.add(fingerprint)
                }
                names
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun fingerprint(context: Context, sticker: Sticker): String? {
        val cacheKey = "${sticker.uri}|${sticker.lastModified}|${sticker.sizeBytes}"
        fingerprints[cacheKey]?.let { return it }

        val digest = MessageDigest.getInstance("SHA-256")
        val read = try {
            context.contentResolver.openInputStream(sticker.uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    digest.update(buffer, 0, n)
                }
                true
            } ?: false
        } catch (_: Throwable) {
            false
        }
        if (!read) return null

        // Same encoding Sticker Search uses: standard base64 with "/" turned into "-".
        val value = Base64.encodeToString(digest.digest(), Base64.NO_WRAP).replace('/', '-')
        fingerprints[cacheKey] = value
        return value
    }

    private fun canList(context: Context, uri: Uri): Boolean {
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return false
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, rootId)
        return try {
            context.contentResolver.query(
                childrenUri,
                arrayOf(Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { true } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private fun release(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private fun shouldSkipDirectory(name: String): Boolean {
        if (name.startsWith(".")) return true
        return name in SKIP_DIRECTORIES
    }

    private fun loadFolders(context: Context): List<StickerFolder> {
        val prefs = prefs(context)
        val stored = prefs.getStringSet(KEY_FOLDERS, emptySet()).orEmpty()
        val legacy = prefs.getStringSet(LEGACY_KEY_FOLDERS, emptySet()).orEmpty()
        if (stored.isEmpty() && legacy.isEmpty()) return emptyList()

        val persisted = context.contentResolver.persistedUriPermissions
        val parsed = ArrayList<StickerFolder>()

        for (raw in stored) {
            val kindName = raw.substringBefore('|', "")
            val uriText = raw.substringAfter('|', raw)
            val kind = runCatching { FolderKind.valueOf(kindName) }.getOrDefault(FolderKind.CHAT)
            val folder = folderFor(context, uriText, kind, persisted) ?: continue
            parsed.add(folder)
        }

        // v0.2.0 stored a plain URI set with no kinds.
        val migrated = legacy.isNotEmpty()
        for (raw in legacy) {
            val folder = folderFor(context, raw, FolderKind.CHAT, persisted) ?: continue
            if (parsed.none { it.uri == folder.uri }) parsed.add(folder)
        }
        if (migrated) saveFolders(context, parsed)

        return parsed
            .distinctBy { it.uri }
            .sortedWith(compareBy({ it.kind.ordinal }, { it.label.lowercase(Locale.ROOT) }))
    }

    private fun folderFor(
        context: Context,
        raw: String,
        kind: FolderKind,
        persisted: List<android.content.UriPermission>
    ): StickerFolder? {
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val granted = persisted.any { it.uri == uri && it.isReadPermission }
        if (!granted) return null

        val label = runCatching {
            DocumentFile.fromTreeUri(context, uri)?.name
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: defaultLabel(kind)

        return StickerFolder(uri, label, kind)
    }

    private fun defaultLabel(kind: FolderKind): String = when (kind) {
        FolderKind.CHAT -> "WhatsApp Stickers"
        FolderKind.PACK -> "WhatsApp Backup Excluded Stickers"
        FolderKind.SAVED -> "Backups/Stickers"
    }

    private fun saveFolders(context: Context) = saveFolders(context, _folders.value)

    private fun saveFolders(context: Context, folders: List<StickerFolder>) {
        val values = folders.map { "${it.kind.name}|${it.uri}" }.toSet()
        prefs(context)
            .edit()
            .putStringSet(KEY_FOLDERS, values)
            .remove(LEGACY_KEY_FOLDERS)
            .apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private data class Entry(
        val name: String,
        val uri: Uri,
        val size: Long,
        val lastModified: Long
    )

    private sealed interface Inspection {
        data class Ok(
            val width: Int,
            val height: Int,
            val animated: Boolean,
            val size: Long
        ) : Inspection

        data class Failed(val cause: SkipCause) : Inspection
    }

    private data class ScanResult(
        val stickers: List<Sticker>,
        val favorites: Int,
        val savedFolderUsed: Boolean,
        val skipped: List<SkippedFile>
    )

    private val PROJECTION = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_LAST_MODIFIED,
        Document.COLUMN_SIZE
    )

    private const val COLUMN_ID = 0
    private const val COLUMN_NAME = 1
    private const val COLUMN_MIME = 2
    private const val COLUMN_MODIFIED = 3
    private const val COLUMN_SIZE = 4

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
