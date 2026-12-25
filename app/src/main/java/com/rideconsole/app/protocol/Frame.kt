package com.rideconsole.app.protocol

import java.text.Normalizer

/**
 * The 30-byte envelope shared by every packet, in both directions (PROTOCOL.md section 2):
 * `A5 | type | payload (bytes 2-27) | checksum | 7F`
 */
object Frame {
    const val SIZE = 30
    const val TEXT_LENGTH = 20

    private const val START = 0xA5
    private const val END = 0x7F
    private const val CHECKSUM_INDEX = 28

    /** Creates a frame with an all-`FF` payload, lets [fill] set the used bytes, then seals it. */
    fun build(type: Char, inverted: Boolean, fill: ByteArray.() -> Unit): ByteArray {
        val bytes = ByteArray(SIZE) { 0xFF.toByte() }
        bytes[0] = START.toByte()
        bytes[1] = type.code.toByte()
        bytes.fill()
        bytes[CHECKSUM_INDEX] = checksum(bytes, inverted).toByte()
        bytes[SIZE - 1] = END.toByte()
        return bytes
    }

    fun checksum(bytes: ByteArray, inverted: Boolean): Int {
        // Kotlin bytes are signed (-128..127); "and 0xFF" gives the 0..255 value we want to add up.
        var sum = 0
        for (i in 1 until CHECKSUM_INDEX) sum += bytes[i].toInt() and 0xFF
        val low = sum and 0xFF
        return if (inverted) 255 - low else low
    }

    fun isValid(bytes: ByteArray, type: Char, inverted: Boolean): Boolean =
        bytes.size == SIZE &&
            bytes[0] == START.toByte() &&
            bytes[1] == type.code.toByte() &&
            bytes[SIZE - 1] == END.toByte() &&
            bytes[CHECKSUM_INDEX] == checksum(bytes, inverted).toByte()
}

/** Writes ASCII [text] starting at [index]. */
internal fun ByteArray.putAscii(index: Int, text: String) {
    text.forEachIndexed { i, c -> this[index + i] = c.code.toByte() }
}

/**
 * Writes a 20-byte, NUL-padded text field. Accents are simplified (é -> e) and anything that is
 * still not ASCII is dropped, because multi-byte characters would shift the rest of the packet.
 */
internal fun ByteArray.putText(index: Int, text: String) {
    val ascii = Normalizer.normalize(text, Normalizer.Form.NFD)
        .filter { it in ' '..'~' }
        .take(Frame.TEXT_LENGTH)
    putAscii(index, ascii.padEnd(Frame.TEXT_LENGTH, '\u0000'))
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }
