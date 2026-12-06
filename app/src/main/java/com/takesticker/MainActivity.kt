package com.takesticker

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
import com.takesticker.data.ScanState
import com.takesticker.data.StickerFolder
import com.takesticker.data.StickerRepository
import com.takesticker.databinding.ActivityMainBinding
import com.takesticker.databinding.ItemFolderBinding
import com.takesticker.ui.GalleryActivity
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch {
                val added = StickerRepository.addFolder(applicationContext, uri)
                toast(
                    getString(
                        if (added) R.string.folder_added else R.string.folder_already_added
                    )
                )
            }
        }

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
            folderPicker.launch(initialFolderUri(pack = false))
        }
        binding.addPackFolder.setOnClickListener {
            folderPicker.launch(initialFolderUri(pack = true))
        }
        binding.refresh.setOnClickListener {
            StickerRepository.refresh(applicationContext)
        }
        binding.openGallery.setOnClickListener {
            startActivity(Intent(this, GalleryActivity::class.java))
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    StickerRepository.folders.collect { folders ->
                        renderFolders(folders)
                        updateButtons()
                    }
                }
                launch {
                    StickerRepository.stickers.collect {
                        renderGalleryButton()
                        updateButtons()
                    }
                }
                launch {
                    StickerRepository.state.collect { state ->
                        renderScanState(state)
                        updateButtons()
                    }
                }
            }
        }
    }

    private fun renderFolders(folders: List<StickerFolder>) {
        binding.folderList.removeAllViews()
        binding.folderEmpty.isVisible = folders.isEmpty()
        binding.folderList.isVisible = folders.isNotEmpty()
        binding.addFolder.text = getString(
            if (folders.isEmpty()) R.string.add_folder else R.string.add_another_folder
        )

        for (folder in folders) {
            val item = ItemFolderBinding.inflate(layoutInflater, binding.folderList, false)
            item.folderName.text = folder.label
            item.folderUri.text = folder.uri.lastPathSegment
                ?.replace("%2F", "/")
                ?.replace("%3A", ":")
                ?: folder.uri.toString()
            item.removeFolder.setOnClickListener { confirmRemoveFolder(folder) }
            binding.folderList.addView(item.root)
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
        binding.scanStatus.text = when (state) {
            ScanState.Idle -> getString(R.string.scan_idle)
            ScanState.Scanning -> getString(R.string.scanning)
            is ScanState.Done -> if (state.warnings > 0) {
                getString(R.string.scan_done_warnings, state.count, state.warnings)
            } else {
                getString(R.string.scan_done, state.count)
            }

            is ScanState.Error -> getString(R.string.scan_failed)
        }
    }

    private fun renderGalleryButton() {
        val count = StickerRepository.stickers.value.size
        binding.openGallery.text = if (count == 0) {
            getString(R.string.open_gallery_zero)
        } else {
            getString(R.string.open_gallery, count)
        }
    }

    private fun updateButtons() {
        val scanning = StickerRepository.state.value is ScanState.Scanning
        val hasFolders = StickerRepository.folders.value.isNotEmpty()
        val hasStickers = StickerRepository.stickers.value.isNotEmpty()

        binding.refresh.isEnabled = hasFolders && !scanning
        binding.openGallery.isEnabled = hasStickers && !scanning
    }

    private fun initialFolderUri(pack: Boolean): Uri? = runCatching {
        val business = !isPackageInstalled(PACKAGE_WHATSAPP) &&
            isPackageInstalled(PACKAGE_WHATSAPP_BUSINESS)
        val root = if (business) {
            "Android/media/com.whatsapp.w4b/WhatsApp Business"
        } else {
            "Android/media/com.whatsapp/WhatsApp"
        }
        val folder = when {
            pack && business -> "Media/WhatsApp Business Backup Excluded Stickers"
            pack -> "Media/WhatsApp Backup Excluded Stickers"
            business -> "Media/WhatsApp Business Stickers"
            else -> "Media/WhatsApp Stickers"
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
