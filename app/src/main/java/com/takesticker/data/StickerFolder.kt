package com.takesticker.data

import android.net.Uri

enum class FolderKind {
    /** WhatsApp Stickers: stickers sent or received in chats. */
    CHAT,

    /** WhatsApp Backup Excluded Stickers: stickers from packs added in the sticker shop. */
    PACK,

    /**
     * Backups/Stickers: WhatsApp's locked backup of its own collection. The files can't be
     * decoded, but their names carry the fingerprint of every sticker WhatsApp keeps.
     */
    SAVED
}

data class StickerFolder(
    val uri: Uri,
    val label: String,
    val kind: FolderKind
)
