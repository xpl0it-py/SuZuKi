package com.rideconsole.app.protocol

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolRulesTest {
    @Test
    fun distances() {
        val cases = mapOf(
            0 to "0000M", 9 to "0000M", 80 to "0080M", 87 to "0080M", 999 to "0990M",
            1_000 to "01.0K", 1_500 to "01.5K", 9_960 to "10.0K", 12_400 to "12.4K",
            99_960 to "0100K", 123_000 to "0123K",
        )
        for ((meters, text) in cases) assertEquals("$meters m", text, Formatters.distance(meters))
    }

    @Test
    fun etaFormats() {
        assertEquals("0545PM", Formatters.eta(LocalTime.of(17, 45), isTft = false))
        assertEquals(" 545PM", Formatters.eta(LocalTime.of(17, 45), isTft = true))
        assertEquals("1205AM", Formatters.eta(LocalTime.of(0, 5), isTft = true))
    }

    @Test
    fun scanFilter() {
        assertTrue(BikeProfile.isBikeName("SBM010000000"))
        assertFalse(BikeProfile.isBikeName(null))
        assertFalse(BikeProfile.isBikeName("SBM01"))
        assertFalse(BikeProfile.isBikeName("SBM0100000000"))
        assertFalse(BikeProfile.isBikeName("HEADPHONES12"))
    }

    @Test
    fun everyModelCode() {
        val cases = mapOf(
            "SCE" to BikeModel.E_ACCESS, "SCS0" to BikeModel.ACCESS_TFT, "SCS1" to BikeModel.BURGMAN_TFT,
            "SBS4" to BikeModel.ACCESS, "SAS21" to BikeModel.ACCESS,
            "SAS01" to BikeModel.ACCESS_125, "SAS02" to BikeModel.ACCESS_125,
            "SAS11" to BikeModel.BURGMAN, "SAS12" to BikeModel.BURGMAN, "SBS11" to BikeModel.BURGMAN,
            "SBS12" to BikeModel.BURGMAN, "SBS51" to BikeModel.BURGMAN,
            "SBS21" to BikeModel.AVENIS, "SBS22" to BikeModel.AVENIS,
            "SBS31" to BikeModel.BURGMAN_EX, "SBS32" to BikeModel.BURGMAN_EX,
            "SBM01" to BikeModel.V_STROM_SX, "SBM11" to BikeModel.GIXXER,
            "SBM21" to BikeModel.GIXXER_250, "SBM22" to BikeModel.GIXXER_250,
            "SBX99" to BikeModel.UNKNOWN,
        )
        for ((prefix, model) in cases) {
            val profile = BikeProfile(prefix.padEnd(12, '9'))
            assertEquals(prefix, model, profile.model)
            assertEquals(prefix, prefix[1] == 'A', profile.invertedChecksum)
        }
        assertEquals(
            setOf(BikeModel.E_ACCESS, BikeModel.ACCESS_TFT, BikeModel.BURGMAN_TFT),
            BikeModel.entries.filter { it.isTft }.toSet(),
        )
    }

    private fun bikePacket(inverted: Boolean, level: Int, consumption: Int = 20480) =
        Frame.build('7', inverted) {
            putAscii(2, "062" + "012345" + "001234" + "000056")
            this[24] = level.toByte()
            this[25] = (consumption shr 16).toByte()
            this[26] = (consumption shr 8).toByte()
            this[27] = consumption.toByte()
        }

    @Test
    fun parsesBikeData() {
        for (name in listOf("SBM010000000", "SAS010000000")) {
            val bike = BikeProfile(name)
            val data = BikeDataParser.parse(bikePacket(bike.invertedChecksum, '4'.code), bike)!!
            assertEquals(62, data.speedKmh)
            assertEquals(12345, data.odometerKm)
            assertEquals(123.4, data.tripAKm!!, 0.0)
            assertEquals(5.6, data.tripBKm!!, 0.0)
            assertEquals(4, data.fuelBars)
            assertNull(data.batteryPercent)
            assertEquals(1.0, data.consumption!!, 0.0)
            assertNull(data.engineTempC)
        }
    }

    @Test
    fun electricBatteryAndUnknownFuel() {
        val electric = BikeProfile("SCE000000000")
        val data = BikeDataParser.parse(bikePacket(false, 64 + 80, 10_000), electric)!!
        assertEquals(80, data.batteryPercent)
        assertNull(data.fuelBars)
        assertEquals(1.0, data.consumption!!, 0.0)
        assertEquals(0, BikeDataParser.parse(bikePacket(false, 0xFF), BikeProfile("SBM010000000"))!!.fuelBars)
    }

    @Test
    fun gixxer250SendsTemperatureInsteadOfConsumption() {
        val bike = BikeProfile("SBM210000000")
        fun parse(last3: Int) = BikeDataParser.parse(bikePacket(false, '4'.code, last3), bike)!!
        assertEquals(26, parse(0x1AFFFF).engineTempC)
        assertEquals(75, parse(0x4BFFFF).engineTempC)
        assertNull(parse(0x4BFFFF).consumption)
        assertNull(parse(0xFFFFFF).engineTempC)
    }

    @Test
    fun rejectsDamagedPackets() {
        val bike = BikeProfile("SBM010000000")
        val good = bikePacket(false, '4'.code)
        assertNotNull(BikeDataParser.parse(good, bike))
        assertNull(BikeDataParser.parse(good.copyOf(29), bike))
        for (index in listOf(0, 1, 10, 28, 29)) {
            val bad = good.copyOf().also { it[index] = (it[index] + 1).toByte() }
            assertNull("byte $index", BikeDataParser.parse(bad, bike))
        }
        // The right packet with the other checksum rule must also be refused.
        assertNull(BikeDataParser.parse(bikePacket(true, '4'.code), bike))
    }

    @Test
    fun nonDigitFieldsAreUnknown() {
        val packet = Frame.build('7', false) { }
        val data = BikeDataParser.parse(packet, BikeProfile("SBM010000000"))!!
        assertNull(data.speedKmh)
        assertNull(data.odometerKm)
    }
}
