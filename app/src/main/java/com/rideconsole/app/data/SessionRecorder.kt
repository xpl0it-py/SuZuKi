package com.rideconsole.app.data

import com.rideconsole.app.protocol.BikeData
import com.rideconsole.app.protocol.BikeProfile
import com.rideconsole.app.protocol.toHex
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SessionInfo(val file: File, val sizeBytes: Long) {
    /** For example `2026-12-23 14:05:33`, the moment the session started. */
    val title: String = file.nameWithoutExtension.let { it.take(10) + " " + it.drop(11).replace('-', ':') }
}

data class SessionText(val header: List<String>, val lastLines: List<String>, val totalLines: Int)

/**
 * Saves every message from and to the console in one text file per session. Messages we don't understand
 * are saved too, because finding out what they mean is the purpose of these files.
 *
 * Call it from one thread. The disk work happens in the background, in order.
 */
class SessionRecorder(
    private val folder: File,
    private val scope: CoroutineScope,
    private val clock: () -> LocalDateTime = LocalDateTime::now,
) {
    // One thread at a time, so lines are never mixed up or reordered.
    private val disk = Dispatchers.IO.limitedParallelism(1)

    private val _current = MutableStateFlow<File?>(null)
    /** The file being recorded, or null. */
    val current: StateFlow<File?> = _current.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var bikeName: String? = null
    private var linkLostAt: LocalDateTime? = null

    /** A short interruption continues the same session; a longer one starts a new file. */
    fun linkUp(bike: BikeProfile, channels: String) {
        val now = clock()
        val lostAt = linkLostAt
        linkLostAt = null
        if (_current.value != null && bikeName == bike.name && lostAt != null &&
            Duration.between(lostAt, now) <= MAX_GAP
        ) {
            append("# ${now.format(lineTime)} connection restored\n")
            return
        }
        stop()
        bikeName = bike.name
        _error.value = null
        _current.value = File(folder, now.format(fileTime) + ".txt")
        append(header(bike, channels, now))
    }

    fun linkLost() {
        if (_current.value == null || linkLostAt != null) return
        val now = clock()
        linkLostAt = now
        append("# ${now.format(lineTime)} connection lost\n")
    }

    /** [data] is null when the message is not a valid, known one. */
    fun record(bytes: ByteArray, data: BikeData?) = append(line(clock(), bytes, data) + "\n")

    /** A packet sent to the bike. [ok] is false when Bluetooth could not deliver it. */
    fun sent(bytes: ByteArray, ok: Boolean) =
        append("${clock().format(lineTime)}\t${sentLabel(ok)}\t${bytes.toHex()}\t${printable(bytes)}\n")

    /** Calls and messages: the file can be shared, so the name inside the packet is left out. */
    fun sentPrivate(type: Char, ok: Boolean) =
        append("${clock().format(lineTime)}\t${sentLabel(ok)}\talert type $type (name hidden)\n")

    fun stop() {
        if (_current.value == null) return
        append("# ${clock().format(lineTime)} session ended\n")
        _current.value = null
        linkLostAt = null
    }

    private fun append(text: String) {
        val file = _current.value ?: return
        scope.launch(disk) {
            try {
                folder.mkdirs()
                file.appendText(text)
            } catch (e: IOException) {
                _error.value = "Could not save the session: ${e.message}"
            }
        }
    }

    /** Newest first. */
    suspend fun list(): List<SessionInfo> = withContext(disk) {
        folder.listFiles { file -> file.extension == "txt" }.orEmpty()
            .sortedByDescending { it.name }
            .map { SessionInfo(it, it.length()) }
    }

    /** Reads the header and the end of a file, so a long ride does not fill the memory. */
    suspend fun read(file: File): SessionText = withContext(disk) {
        val header = mutableListOf<String>()
        val last = ArrayDeque<String>()
        var total = 0
        var inHeader = true
        try {
            file.forEachLine { line ->
                if (inHeader && line.isNotEmpty()) {
                    header += line
                } else if (inHeader) {
                    inHeader = false
                } else {
                    total++
                    last += line
                    if (last.size > PREVIEW_LINES) last.removeFirst()
                }
            }
        } catch (e: IOException) {
            header += "Could not read this file: ${e.message}"
        }
        SessionText(header, last.toList(), total)
    }

    suspend fun delete(file: File) {
        if (file == _current.value) return
        withContext(disk) { file.delete() }
    }

    companion object {
        const val PREVIEW_LINES = 300
        private val MAX_GAP = Duration.ofMinutes(5)
        private val fileTime = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)
        private val lineTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

        private fun header(bike: BikeProfile, channels: String, start: LocalDateTime) = """
            |# Ride Console session, started ${start.format(lineTime)}
            |# Bike: ${bike.model.displayName} (${bike.name}), inverted checksum: ${bike.invertedChecksum}
            |# Columns, separated by tabs: time, OK or UNKNOWN, raw bytes (hex), raw bytes as text, decoded values
            |# TX = sent by the phone, TX FAILED = could not be sent, all other lines come from the bike
            |# UNKNOWN = damaged, or a message type the app does not know yet
            |# byte23 is sent by the bike, but its meaning is not known
            |# Bluetooth channels of the console:
            |${channels.lines().joinToString("\n") { "#   $it" }}
            |
            |
        """.trimMargin()

        private fun sentLabel(ok: Boolean) = if (ok) "TX" else "TX FAILED"

        private fun printable(bytes: ByteArray) = bytes.map { it.toInt().toChar() }
            .joinToString("") { if (it in ' '..'~') it.toString() else "." }

        /** One message as text. */
        fun line(time: LocalDateTime, bytes: ByteArray, data: BikeData?): String {
            val columns = mutableListOf(
                time.format(lineTime), if (data == null) "UNKNOWN" else "OK", bytes.toHex(), printable(bytes),
            )
            if (data != null) {
                columns += listOf(
                    "speed_kmh" to data.speedKmh,
                    "odometer_km" to data.odometerKm,
                    "trip_a_km" to data.tripAKm,
                    "trip_b_km" to data.tripBKm,
                    "fuel_bars" to data.fuelBars,
                    "battery_percent" to data.batteryPercent,
                    "consumption" to data.consumption,
                    "engine_temp_c" to data.engineTempC,
                    "byte23" to byteArrayOf(bytes[23]).toHex(),
                ).joinToString(" ") { (name, value) -> "$name=${value ?: "-"}" }
            }
            return columns.joinToString("\t")
        }
    }
}
