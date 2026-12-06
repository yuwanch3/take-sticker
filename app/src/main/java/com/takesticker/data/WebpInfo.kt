package com.takesticker.data

/**
 * Minimal WebP header parser, so we can validate dimensions and detect
 * animation without decoding the image.
 */
object WebpInfo {

    data class Info(
        val width: Int,
        val height: Int,
        val animated: Boolean
    )

    fun parse(bytes: ByteArray): Info? {
        if (bytes.size < 30) return null
        if (!matches(bytes, 0, "RIFF") || !matches(bytes, 8, "WEBP")) return null

        val chunk = String(bytes, 12, 4, Charsets.US_ASCII)
        var width = 0
        var height = 0

        when (chunk) {
            "VP8X" -> {
                width = readUInt24(bytes, 24) + 1
                height = readUInt24(bytes, 27) + 1
            }

            "VP8L" -> {
                if (bytes.size < 25) return null
                val bits = readUInt32(bytes, 21)
                width = (bits and 0x3FFF) + 1
                height = ((bits ushr 14) and 0x3FFF) + 1
            }

            "VP8 " -> {
                val start = 20
                if (bytes.size < 30) return null
                if (u8(bytes, start + 3) == 0x9D &&
                    u8(bytes, start + 4) == 0x01 &&
                    u8(bytes, start + 5) == 0x2A
                ) {
                    width = readUInt16(bytes, start + 6) and 0x3FFF
                    height = readUInt16(bytes, start + 8) and 0x3FFF
                }
            }
        }

        if (width <= 0 || height <= 0) return null
        return Info(width = width, height = height, animated = hasAnimation(bytes))
    }

    private fun hasAnimation(bytes: ByteArray): Boolean {
        var offset = 12
        var guard = 0
        while (offset + 8 <= bytes.size && guard++ < 512) {
            val fourcc = String(bytes, offset, 4, Charsets.US_ASCII)
            if (fourcc == "ANIM") return true
            val size = readUInt32(bytes, offset + 4)
            if (size < 0) return false
            val next = offset + 8 + size + (size and 1)
            if (next <= offset) return false
            offset = next
        }
        return false
    }

    private fun matches(bytes: ByteArray, offset: Int, text: String): Boolean {
        if (offset + text.length > bytes.size) return false
        for (i in text.indices) {
            if (u8(bytes, offset + i) != text[i].code) return false
        }
        return true
    }

    private fun u8(bytes: ByteArray, offset: Int): Int = bytes[offset].toInt() and 0xFF

    private fun readUInt16(bytes: ByteArray, offset: Int): Int =
        u8(bytes, offset) or (u8(bytes, offset + 1) shl 8)

    private fun readUInt24(bytes: ByteArray, offset: Int): Int =
        u8(bytes, offset) or (u8(bytes, offset + 1) shl 8) or (u8(bytes, offset + 2) shl 16)

    private fun readUInt32(bytes: ByteArray, offset: Int): Int =
        u8(bytes, offset) or
            (u8(bytes, offset + 1) shl 8) or
            (u8(bytes, offset + 2) shl 16) or
            (u8(bytes, offset + 3) shl 24)
}
