package com.takesticker.data

import java.io.File

data class Sticker(
    val hash: String,
    val file: File,
    val mime: String,
    val width: Int,
    val height: Int,
    val animated: Boolean,
    val sizeBytes: Long,
    val addedAt: Long
)
