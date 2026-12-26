package com.rideconsole.app.protocol

/** Live values from the bike. A field is null when the bike did not send digits for it. */
data class BikeData(
    val speedKmh: Int?,
    val odometerKm: Int?,
    val tripAKm: Double?,
    val tripBKm: Double?,
    /** Fuel bars 0-6, or null on the electric model. */
    val fuelBars: Int?,
    /** Battery percentage, only on the electric model. */
    val batteryPercent: Int?,
    /** Null on models that send a temperature instead. */
    val consumption: Double?,
    /** Probably the engine temperature: seen rising from 26 to 75 after a cold start. */
    val engineTempC: Int?,
)

/** Reads type 7 packets (PROTOCOL.md section 10). */
object BikeDataParser {
    /** Returns null for anything that is not a complete, undamaged type 7 packet. */
    fun parse(bytes: ByteArray, bike: BikeProfile): BikeData? {
        if (!Frame.isValid(bytes, '7', bike.invertedChecksum)) return null

        val electric = bike.model.isElectric
        val temperature = bike.model.sendsTemperature
        val level = bytes[24].toInt() and 0xFF
        val rawConsumption = (25..27).fold(0) { acc, i -> (acc shl 8) or (bytes[i].toInt() and 0xFF) }
        return BikeData(
            speedKmh = bytes.digits(2, 3),
            odometerKm = bytes.digits(5, 6),
            tripAKm = bytes.digits(11, 6)?.div(10.0),
            tripBKm = bytes.digits(17, 6)?.div(10.0),
            fuelBars = if (electric) null else if (level in '1'.code..'6'.code) level - '0'.code else 0,
            batteryPercent = if (electric) (level - 64).coerceIn(0, 100) else null,
            consumption = if (temperature) null else rawConsumption / if (electric) 10000.0 else 20480.0,
            engineTempC = if (temperature) (bytes[25].toInt() and 0xFF).takeIf { it != 0xFF } else null,
        )
    }

    private fun ByteArray.digits(start: Int, count: Int): Int? {
        var value = 0
        for (i in start until start + count) {
            val digit = this[i] - '0'.code
            if (digit !in 0..9) return null
            value = value * 10 + digit
        }
        return value
    }
}
