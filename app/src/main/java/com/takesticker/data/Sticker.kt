package com.takesticker.data

import android.net.Uri

/**
 * A sticker file that lives in one of the folders the user picked.
 * The app never copies or changes the original file.
 */
data class Sticker(
    val key: String,
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val animated: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    /** WhatsApp still keeps this sticker in its own collection (favourite, recent or made). */
    val saved: Boolean = false
)
