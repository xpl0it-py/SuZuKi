package com.rideconsole.app.protocol

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Text formats the console expects. Locale.US is forced so a phone set to, say, Hindi or Arabic
 * cannot put non-ASCII digits or a different AM/PM text into a packet.
 */
object Formatters {
    private val etaFormat = DateTimeFormatter.ofPattern("hhmma", Locale.US)
    private val clockFormat = DateTimeFormatter.ofPattern("hhmmss", Locale.US)

    /**
     * Four characters plus the unit, for example `0080M`, `01.5K`, `12.4K`, `0123K`
     * (PROTOCOL.md section 3). Metres are first rounded down to 10 m.
     */
    fun distance(meters: Int): String {
        val m = meters.coerceIn(0, 9_999_000) / 10 * 10
        if (m < 1000) return String.format(Locale.US, "%04dM", m)
        // Whole tenths of a km avoid floating-point surprises such as 9.96 becoming "010.0".
        val tenths = (m + 50) / 100
        if (tenths < 1000) return String.format(Locale.US, "%02d.%dK", tenths / 10, tenths % 10)
        return String.format(Locale.US, "%04dK", (m + 500) / 1000)
    }

    /** `hhmmAM` / `hhmmPM`. TFT models want a space instead of a leading zero. */
    fun eta(time: LocalTime, isTft: Boolean): String {
        val text = time.format(etaFormat).uppercase(Locale.US)
        return if (isTft && text.startsWith('0')) " " + text.drop(1) else text
    }

    /** 12-hour `hhmmss`. */
    fun clock(time: LocalTime): String = time.format(clockFormat)
}
