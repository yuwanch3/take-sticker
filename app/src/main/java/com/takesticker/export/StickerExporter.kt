package com.takesticker.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.takesticker.data.Sticker
import java.io.ByteArrayOutputStream
import java.io.File

object StickerExporter {

    enum class Format { PNG, WEBP }

    data class Result(val saved: Int, val failed: Int)

    fun export(context: Context, stickers: List<Sticker>, format: Format): Result {
        var saved = 0
        var failed = 0

        for (sticker in stickers) {
            try {
                val bytes = when (format) {
                    Format.PNG -> toPng(sticker.file)
                    Format.WEBP -> sticker.file.readBytes()
                }
                if (bytes == null) {
                    failed++
                    continue
                }
                val extension = if (format == Format.PNG) "png" else "webp"
                val mime = if (format == Format.PNG) "image/png" else "image/webp"
                val name = "sticker_${sticker.hash.take(10)}.$extension"
                if (save(context, name, mime, bytes)) saved++ else failed++
            } catch (_: Throwable) {
                failed++
            }
        }
        return Result(saved, failed)
    }

    private fun toPng(file: File): ByteArray? {
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        return try {
            ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun save(
        context: Context,
        displayName: String,
        mime: String,
        bytes: ByteArray
    ): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/TakeSticker"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Throwable) {
            null
        } ?: return false

        return try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            }
            true
        } catch (_: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }
}
