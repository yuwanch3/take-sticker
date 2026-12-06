package com.takesticker.data

enum class SkipCause {
    /** The folder itself couldn't be listed. */
    DIR_UNREADABLE,

    /** The file couldn't be opened at all. */
    UNREADABLE,

    /** Bigger than any real sticker. */
    TOO_LARGE,

    /** Opened, but it isn't a WebP or any image Android can decode. */
    NOT_WEBP,

    /** It looks like a WebP, but the header and the decoder both refused it. */
    BROKEN_HEADER
}

data class SkippedFile(val name: String, val cause: SkipCause)

data class SkipCount(val cause: SkipCause, val count: Int)

sealed interface ScanState {
    data object Idle : ScanState
    data object Scanning : ScanState

    data class Done(
        val count: Int,
        val warnings: Int,
        val favorites: Int,
        val savedFolderUsed: Boolean,
        val skipCounts: List<SkipCount> = emptyList(),
        val skipSamples: List<SkippedFile> = emptyList()
    ) : ScanState

    data class Error(val message: String) : ScanState
}
