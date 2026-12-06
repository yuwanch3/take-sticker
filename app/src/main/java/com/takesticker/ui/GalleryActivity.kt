package com.takesticker.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import com.takesticker.R
import com.takesticker.data.ScanState
import com.takesticker.data.Sticker
import com.takesticker.data.StickerRepository
import com.takesticker.databinding.ActivityGalleryBinding
import com.takesticker.export.StickerExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGalleryBinding
    private val adapter = StickerAdapter { sticker -> showStickerOptions(sticker) }

    private var current: List<Sticker> = emptyList()
    private var scanning = false
    private var exporting = false
    private var pendingExport: Pair<List<Sticker>, StickerExporter.Format>? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingExport
            pendingExport = null
            if (granted && pending != null) {
                startExport(pending.first, pending.second)
            } else {
                toast(getString(R.string.storage_permission_needed))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGalleryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationIcon(R.drawable.ic_arrow_back)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.inflateMenu(R.menu.gallery_menu)
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) {
                StickerRepository.refresh(applicationContext)
                true
            } else {
                false
            }
        }

        binding.grid.layoutManager = GridLayoutManager(this, 3)
        binding.grid.adapter = adapter
        binding.grid.setHasFixedSize(true)

        binding.savePng.setOnClickListener {
            requestExport(current, StickerExporter.Format.PNG)
        }
        binding.saveWebp.setOnClickListener {
            requestExport(current, StickerExporter.Format.WEBP)
        }

        observeState()
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    StickerRepository.stickers.collect { stickers ->
                        current = stickers
                        adapter.submitList(stickers)
                        updateUi()
                    }
                }
                launch {
                    StickerRepository.state.collect { state ->
                        scanning = state is ScanState.Scanning
                        updateUi()
                    }
                }
            }
        }
    }

    private fun updateUi() {
        val hasStickers = current.isNotEmpty()
        binding.empty.isVisible = !hasStickers
        binding.grid.isVisible = hasStickers
        binding.summary.isVisible = hasStickers
        binding.toolbar.title = if (hasStickers) {
            getString(R.string.gallery_title, current.size)
        } else {
            getString(R.string.gallery_title_zero)
        }
        binding.summary.text = getString(R.string.gallery_summary, current.size)
        binding.progress.isVisible = scanning || exporting

        val enabled = hasStickers && !scanning && !exporting
        binding.savePng.isEnabled = enabled
        binding.saveWebp.isEnabled = enabled
        binding.toolbar.menu.findItem(R.id.action_refresh)?.isEnabled = !scanning && !exporting
    }

    private fun showStickerOptions(sticker: Sticker) {
        val options = arrayOf(
            getString(R.string.save_one_png),
            getString(R.string.save_one_webp)
        )
        AlertDialog.Builder(this)
            .setTitle(sticker.displayName)
            .setItems(options) { _, which ->
                requestExport(
                    listOf(sticker),
                    if (which == 0) StickerExporter.Format.PNG else StickerExporter.Format.WEBP
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestExport(stickers: List<Sticker>, format: StickerExporter.Format) {
        if (stickers.isEmpty()) {
            toast(getString(R.string.no_stickers))
            return
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingExport = stickers to format
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        startExport(stickers, format)
    }

    private fun startExport(stickers: List<Sticker>, format: StickerExporter.Format) {
        if (stickers.isEmpty() || exporting) return
        exporting = true
        updateUi()

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                StickerExporter.export(applicationContext, stickers, format)
            }
            exporting = false
            updateUi()

            val message = when {
                result.saved == 0 -> getString(R.string.export_failed)
                result.failed > 0 -> getString(
                    R.string.export_partial,
                    result.saved,
                    result.failed
                )
                format == StickerExporter.Format.PNG ->
                    getString(R.string.export_png_done, result.saved)
                else -> getString(R.string.export_webp_done, result.saved)
            }
            toast(message)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
