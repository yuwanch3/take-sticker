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
import com.takesticker.data.Sticker
import com.takesticker.data.StickerRepository
import com.takesticker.databinding.ActivityGalleryBinding
import com.takesticker.export.StickerExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGalleryBinding
    private val adapter = StickerAdapter()

    private var current: List<Sticker> = emptyList()
    private var pendingExport: StickerExporter.Format? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val format = pendingExport
            pendingExport = null
            if (granted && format != null) {
                startExport(format)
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
            if (item.itemId == R.id.action_clear) {
                confirmClear()
                true
            } else {
                false
            }
        }

        binding.grid.layoutManager = GridLayoutManager(this, 3)
        binding.grid.adapter = adapter
        binding.grid.setHasFixedSize(true)

        binding.savePng.setOnClickListener {
            requestExport(StickerExporter.Format.PNG)
        }
        binding.saveWebp.setOnClickListener {
            requestExport(StickerExporter.Format.WEBP)
        }

        observeStickers()
    }

    private fun observeStickers() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StickerRepository.stickers.collect { stickers ->
                    current = stickers
                    adapter.submitList(stickers)
                    binding.empty.isVisible = stickers.isEmpty()
                    binding.grid.isVisible = stickers.isNotEmpty()
                    binding.toolbar.title = getString(R.string.gallery_title, stickers.size)
                    setButtonsEnabled(stickers.isNotEmpty())
                }
            }
        }
    }

    private fun requestExport(format: StickerExporter.Format) {
        if (current.isEmpty()) {
            toast(getString(R.string.no_stickers))
            return
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingExport = format
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        startExport(format)
    }

    private fun startExport(format: StickerExporter.Format) {
        val stickers = current
        binding.progress.isVisible = true
        setButtonsEnabled(false)

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                StickerExporter.export(applicationContext, stickers, format)
            }
            binding.progress.isVisible = false
            setButtonsEnabled(current.isNotEmpty())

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

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_title)
            .setMessage(R.string.clear_message)
            .setPositiveButton(R.string.clear_confirm) { _, _ ->
                binding.progress.isVisible = true
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        StickerRepository.clear(applicationContext)
                    }
                    binding.progress.isVisible = false
                    toast(getString(R.string.clear_done))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setButtonsEnabled(enabled: Boolean) {
        binding.savePng.isEnabled = enabled
        binding.saveWebp.isEnabled = enabled
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
