package com.takesticker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.takesticker.data.FolderKind
import com.takesticker.data.ScanState
import com.takesticker.data.SkipCause
import com.takesticker.data.StickerFolder
import com.takesticker.data.StickerRepository
import com.takesticker.databinding.ActivityMainBinding
import com.takesticker.databinding.ItemFolderBinding
import com.takesticker.ui.GalleryActivity
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val chatPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            addFolder(uri, FolderKind.CHAT)
        }

    private val packPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            addFolder(uri, FolderKind.PACK)
        }

    private val savedPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            addFolder(uri, FolderKind.SAVED)
        }

    private var lastState: ScanState = ScanState.Idle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        StickerRepository.init(applicationContext)
        setupUi()
        observeState()
    }

    private fun setupUi() {
        binding.addFolder.setOnClickListener {
            chatPicker.launch(initialFolderUri(FolderKind.CHAT))
        }
        binding.addPackFolder.setOnClickListener {
            packPicker.launch(initialFolderUri(FolderKind.PACK))
        }
        binding.addSavedFolder.setOnClickListener {
            savedPicker.launch(initialFolderUri(FolderKind.SAVED))
        }
        binding.refresh.setOnClickListener {
            StickerRepository.refresh(applicationContext)
        }
        binding.openGallery.setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
        binding.onlyFavorites.setOnCheckedChangeListener { _, checked ->
            StickerRepository.setOnlyFavorites(applicationContext, checked)
        }
        binding.scanDetail.setOnClickListener {
            showScanDetail(lastState as? ScanState.Done)
        }
    }

    private fun addFolder(uri: Uri?, kind: FolderKind) {
        if (uri == null) return
        if (StickerRepository.folders.value.any { it.uri == uri }) {
            toast(getString(R.string.folder_already_added))
            return
        }
        lifecycleScope.launch {
            val added = StickerRepository.addFolder(applicationContext, uri, kind)
            toast(
                getString(
                    if (added) R.string.folder_added else R.string.folder_not_added
                )
            )
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    StickerRepository.folders.collect { folders ->
                        renderFolders(folders)
                        renderFavoriteSwitch(StickerRepository.onlyFavorites.value)
                        updateButtons()
                    }
                }
                launch {
                    StickerRepository.visibleStickers.collect {
                        renderGalleryButton()
                        updateButtons()
                    }
                }
                launch {
                    StickerRepository.onlyFavorites.collect { only ->
                        renderFavoriteSwitch(only)
                        renderGalleryButton()
                        updateButtons()
                    }
                }
                launch {
                    StickerRepository.state.collect { state ->
                        lastState = state
                        renderScanState(state)
                        updateButtons()
                    }
                }
            }
        }
    }

    private fun renderFolders(folders: List<StickerFolder>) {
        binding.folderList.removeAllViews()
        val hasScanFolder = folders.any { it.kind != FolderKind.SAVED }
        binding.folderEmpty.isVisible = !hasScanFolder
        binding.folderList.isVisible = folders.isNotEmpty()

        binding.folderEmpty.text = getString(
            when {
                folders.isEmpty() -> R.string.folder_empty_first
                else -> R.string.folder_empty_saved_only
            }
        )
        binding.addFolder.text = getString(
            if (folders.any { it.kind == FolderKind.CHAT }) {
                R.string.add_another_folder
            } else {
                R.string.add_folder
            }
        )
        val hasSaved = folders.any { it.kind == FolderKind.SAVED }
        binding.addSavedFolder.text = getString(
            if (hasSaved) R.string.change_saved_folder else R.string.add_saved_folder
        )

        for (folder in folders) {
            val item = ItemFolderBinding.inflate(layoutInflater, binding.folderList, false)
            item.folderName.text = when (folder.kind) {
                FolderKind.CHAT -> folder.label
                FolderKind.PACK -> getString(R.string.folder_prefix_pack, folder.label)
                FolderKind.SAVED -> getString(R.string.folder_prefix_saved, folder.label)
            }
            item.folderUri.text = folder.uri.lastPathSegment
                ?.replace("%2F", "/")
                ?.replace("%3A", ":")
                ?: folder.uri.toString()
            item.removeFolder.setOnClickListener { confirmRemoveFolder(folder) }
            binding.folderList.addView(item.root)
        }
    }

    private fun renderFavoriteSwitch(only: Boolean) {
        val hasSaved = StickerRepository.folders.value.any { it.kind == FolderKind.SAVED }
        binding.onlyFavoritesCard.isVisible = hasSaved
        if (binding.onlyFavorites.isChecked != only) {
            binding.onlyFavorites.isChecked = only
        }
    }

    private fun confirmRemoveFolder(folder: StickerFolder) {
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_folder_title)
            .setMessage(R.string.remove_folder_message)
            .setPositiveButton(R.string.remove) { _, _ ->
                lifecycleScope.launch {
                    if (StickerRepository.removeFolder(applicationContext, folder.uri)) {
                        toast(getString(R.string.folder_removed))
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renderScanState(state: ScanState) {
        binding.progress.isVisible = state is ScanState.Scanning
        binding.scanDetail.isVisible = false

        binding.scanStatus.text = when (state) {
            ScanState.Idle -> getString(R.string.scan_idle)
            ScanState.Scanning -> getString(R.string.scanning)

            is ScanState.Done -> {
                binding.scanDetail.isVisible = state.warnings > 0
                when {
                    state.savedFolderUsed && state.warnings > 0 ->
                        getString(
                            R.string.scan_done_warnings_fav,
                            state.count,
                            state.favorites,
                            state.warnings
                        )

                    state.savedFolderUsed ->
                        getString(R.string.scan_done_fav, state.count, state.favorites)

                    state.warnings > 0 ->
                        getString(R.string.scan_done_warnings, state.count, state.warnings)

                    else -> getString(R.string.scan_done, state.count)
                }
            }

            is ScanState.Error -> getString(R.string.scan_failed)
        }
    }

    private fun showScanDetail(state: ScanState.Done?) {
        if (state == null || state.warnings == 0) return

        val body = buildString {
            for (skip in state.skipCounts) {
                append("• ")
                append(skipLabel(skip.cause))
                append(": ")
                append(skip.count)
                append('\n')
            }
            if (state.skipSamples.isNotEmpty()) {
                append('\n')
                append(getString(R.string.scan_detail_examples))
                append('\n')
                for (sample in state.skipSamples.take(15)) {
                    append("• ")
                    append(sample.name)
                    append(" — ")
                    append(skipLabel(sample.cause))
                    append('\n')
                }
            }
            append('\n')
            append(getString(R.string.scan_detail_hint))
        }.trim()

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.scan_detail_title, state.warnings))
            .setMessage(body)
            .setPositiveButton(R.string.copy) { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Take Sticker", body))
                toast(getString(R.string.copied))
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun skipLabel(cause: SkipCause): String = getString(
        when (cause) {
            SkipCause.DIR_UNREADABLE -> R.string.skip_dir_unreadable
            SkipCause.UNREADABLE -> R.string.skip_unreadable
            SkipCause.TOO_LARGE -> R.string.skip_too_large
            SkipCause.NOT_WEBP -> R.string.skip_not_webp
            SkipCause.BROKEN_HEADER -> R.string.skip_broken_header
        }
    )

    private fun renderGalleryButton() {
        val count = StickerRepository.visibleStickers.value.size
        binding.openGallery.text = if (count == 0) {
            getString(R.string.open_gallery_zero)
        } else {
            getString(R.string.open_gallery, count)
        }
    }

    private fun updateButtons() {
        val scanning = StickerRepository.state.value is ScanState.Scanning
        val hasScanFolder = StickerRepository.folders.value.any { it.kind != FolderKind.SAVED }
        val hasVisible = StickerRepository.visibleStickers.value.isNotEmpty()
        val hasSaved = StickerRepository.folders.value.any { it.kind == FolderKind.SAVED }

        binding.refresh.isEnabled = hasScanFolder && !scanning
        binding.openGallery.isEnabled = hasVisible && !scanning
        binding.onlyFavorites.isEnabled = hasSaved && !scanning
    }

    private fun initialFolderUri(kind: FolderKind): Uri? = runCatching {
        val business = !isPackageInstalled(PACKAGE_WHATSAPP) &&
            isPackageInstalled(PACKAGE_WHATSAPP_BUSINESS)
        val root = if (business) {
            "Android/media/com.whatsapp.w4b/WhatsApp Business"
        } else {
            "Android/media/com.whatsapp/WhatsApp"
        }
        val folder = when (kind) {
            FolderKind.CHAT ->
                if (business) "Media/WhatsApp Business Stickers" else "Media/WhatsApp Stickers"

            FolderKind.PACK ->
                if (business) {
                    "Media/WhatsApp Business Backup Excluded Stickers"
                } else {
                    "Media/WhatsApp Backup Excluded Stickers"
                }

            FolderKind.SAVED -> "Backups/Stickers"
        }
        DocumentsContract.buildDocumentUri(
            EXTERNAL_STORAGE_AUTHORITY,
            "primary:$root/$folder"
        )
    }.getOrNull()

    private fun isPackageInstalled(packageName: String): Boolean =
        packageManager.getLaunchIntentForPackage(packageName) != null

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        const val PACKAGE_WHATSAPP = "com.whatsapp"
        const val PACKAGE_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    }
}
