package com.rideconsole.app.protocol

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every vector in PROTOCOL.md section 11, compared byte for byte. */
class PacketBuilderTest {
    private val normal = PacketBuilder(BikeProfile("SBM010000000"))
    private val inverted = PacketBuilder(BikeProfile("SAS010000000"))
    private val tft = PacketBuilder(BikeProfile("SCS000000000"))
    private val eta = LocalTime.of(17, 45)

    private fun rightTurn(builder: PacketBuilder, status: NavStatus = NavStatus.NORMAL) =
        builder.navigation(TurnCode.RIGHT, 250, 12_400, eta, status, navigating = true)

    @Test
    fun navigation() = assertEquals(
        "A5 31 04 FF 30 32 35 30 4D 30 35 34 35 50 4D FF FF FF 31 32 2E 34 4B 31 31 FF FF FF 1F 7F",
        rightTurn(normal).toHex(),
    )

    @Test
    fun navigationInvertedChecksum() = assertEquals(
        "A5 31 04 FF 30 32 35 30 4D 30 35 34 35 50 4D FF FF FF 31 32 2E 34 4B 31 31 FF FF FF E0 7F",
        rightTurn(inverted).toHex(),
    )

    @Test
    fun navigationEnded() = assertEquals(
        "A5 31 09 FF 30 30 30 30 4D 30 35 34 35 50 4D FF FF FF 30 30 30 30 4D 31 30 FF FF FF 19 7F",
        normal.navigation(TurnCode.DESTINATION, 0, 0, eta, NavStatus.NORMAL, navigating = false).toHex(),
    )

    @Test
    fun riderName() = assertEquals(
        "A5 36 52 49 44 45 52 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 FF FF FF FF FF 52 F9 7F",
        normal.riderName("RIDER", sameBikeAsLastTime = true).toHex(),
    )

    @Test
    fun phoneStatus() = assertEquals(
        "A5 33 32 4E FF FF FF 33 30 35 33 30 30 30 4E 4E FF FF FF FF FF 00 00 01 FF FF FF FF 9F 7F",
        normal.phoneStatus(PhoneStatus(60, false, 3, LocalTime.of(5, 30))).toHex(),
    )

    @Test
    fun incomingCall() = assertEquals(
        "A5 32 41 4C 45 58 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 4E 31 FF FF FF FF D7 7F",
        normal.call("ALEX", CallSource.PHONE, ringing = true).toHex(),
    )

    @Test
    fun missedCall() = assertEquals(
        "A5 34 FF 01 41 4C 45 58 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 4E FF FF FF A9 7F",
        normal.missedCall("ALEX", CallSource.PHONE, count = 1).toHex(),
    )

    @Test
    fun sms() = assertEquals(
        "A5 35 FF 59 01 41 4C 45 58 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 4E FF FF 04 7F",
        normal.message("ALEX", MessageSource.SMS, unread = 1, flag = true).toHex(),
    )

    // Rules that the vectors do not cover.

    @Test
    fun statusesWithoutGuidanceSendTurn46() {
        for (status in NavStatus.entries) {
            val expected = if (status.code in "0246") 46 else 4
            assertEquals(status.name, expected, rightTurn(normal, status)[2].toInt())
        }
    }

    @Test
    fun arrivedZeroesBothDistances() {
        val packet = rightTurn(normal, NavStatus.ARRIVED).toString(Charsets.ISO_8859_1)
        assertEquals("0000M", packet.substring(4, 9))
        assertEquals("0000M", packet.substring(18, 23))
    }

    @Test
    fun batteryBandsAndTftRawPercentage() {
        fun battery(builder: PacketBuilder, percent: Int) =
            builder.phoneStatus(PhoneStatus(percent, false, 3, eta))[2].toInt()
        val bands = listOf(0, 24, 25, 49, 50, 74, 75, 100).map { battery(normal, it).toChar() }
        assertEquals("00112233".toList(), bands)
        assertEquals(83, battery(tft, 83))
    }

    @Test
    fun invertedBikesGetTheSimplerStatusPacket() {
        val status = PhoneStatus(60, true, null, eta)
        assertEquals("30", normalByte(inverted, status, 7))
        assertEquals("00", normalByte(normal, status, 7))
        assertEquals("59", normalByte(normal, status, 3))
        val packet = inverted.phoneStatus(status)
        for (i in 16..27) assertEquals("byte $i", 0xFF.toByte(), packet[i])
    }

    private fun normalByte(builder: PacketBuilder, status: PhoneStatus, index: Int) =
        byteArrayOf(builder.phoneStatus(status)[index]).toHex()

    @Test
    fun longAndNonAsciiNamesCannotShiftThePacket() {
        val packet = normal.riderName("José 🏍 with a very long rider name", sameBikeAsLastTime = false)
        assertEquals(Frame.SIZE, packet.size)
        assertEquals("Jose  with a very lo", packet.toString(Charsets.ISO_8859_1).substring(2, 22))
        for (i in 22..26) assertEquals(0xFF.toByte(), packet[i])
        assertEquals('F'.code.toByte(), packet[27])
    }
}
