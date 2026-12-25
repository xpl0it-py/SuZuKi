package com.rideconsole.app.protocol

import java.time.LocalTime

/** Phone values for the status packet. [signal] is 0-3, or null when there is no signal. */
data class PhoneStatus(
    val batteryPercent: Int,
    val charging: Boolean,
    val signal: Int?,
    val time: LocalTime,
)

/** Which app an alert came from. Used by the call and missed-call packets. */
enum class CallSource(val code: Char) { PHONE('N'), WHATSAPP('W') }

/** Which app a message came from. */
enum class MessageSource(val code: Char) { SMS('N'), WHATSAPP('W'), OTHER('X') }

/** Builds every phone-to-bike packet. Byte numbers in comments match PROTOCOL.md. */
class PacketBuilder(private val bike: BikeProfile) {
    private val inverted = bike.invertedChecksum
    private val isTft = bike.model.isTft

    /** Type 1, PROTOCOL.md section 3. */
    fun navigation(
        turn: TurnCode,
        metersToTurn: Int,
        metersRemaining: Int,
        eta: LocalTime,
        status: NavStatus,
        navigating: Boolean,
    ): ByteArray = Frame.build('1', inverted) {
        val arrived = status == NavStatus.ARRIVED
        val shownTurn = if (status.hidesTurn) TurnCode.NO_GUIDANCE else turn
        this[2] = shownTurn.code.toByte()
        putAscii(4, Formatters.distance(if (arrived) 0 else metersToTurn)) // 4-7 digits, 8 unit
        putAscii(9, Formatters.eta(eta, isTft)) // 9-14
        putAscii(18, Formatters.distance(if (arrived) 0 else metersRemaining)) // 18-21, 22 unit
        putAscii(23, status.code.toString())
        putAscii(24, if (navigating) "1" else "0")
    }

    /** Type 3, PROTOCOL.md section 6. */
    fun phoneStatus(status: PhoneStatus): ByteArray = Frame.build('3', inverted) {
        val percent = status.batteryPercent.coerceIn(0, 100)
        this[2] = if (isTft) {
            percent.toByte()
        } else {
            ('0' + (percent / 25).coerceAtMost(3)).code.toByte()
        }
        putAscii(3, if (status.charging) "Y" else "N")
        // 4-6 stay FF: no speed setting.
        this[7] = when {
            status.signal != null -> ('0' + status.signal.coerceIn(0, 3)).code.toByte()
            inverted -> '0'.code.toByte()
            else -> 0
        }
        putAscii(8, Formatters.clock(status.time)) // 8-13
        putAscii(14, "N") // don't clear message alerts
        putAscii(15, "N") // don't clear missed-call alerts
        if (!inverted) {
            this[21] = 0 // weather unknown
            this[22] = 0 // no temperature
            this[23] = 1
        }
    }

    /** Type 6, PROTOCOL.md section 5. */
    fun riderName(name: String, sameBikeAsLastTime: Boolean): ByteArray =
        Frame.build('6', inverted) {
            putText(2, name)
            putAscii(27, if (sameBikeAsLastTime) "R" else "F")
        }

    // The packets below are ready and tested, but nothing in this version sends them.

    /** Type 2, PROTOCOL.md section 7. */
    fun call(caller: String, source: CallSource, ringing: Boolean): ByteArray =
        Frame.build('2', inverted) {
            putText(2, caller.replace("+", ""))
            putAscii(22, source.code.toString())
            putAscii(23, if (ringing) "1" else "2")
        }

    /** Type 4, PROTOCOL.md section 8. */
    fun missedCall(caller: String, source: CallSource, count: Int): ByteArray =
        Frame.build('4', inverted) {
            this[3] = count.coerceIn(0, 255).toByte()
            putText(4, caller)
            putAscii(24, source.code.toString())
        }

    /** Type 5, PROTOCOL.md section 9. The purpose of [flag] (byte 3) is not confirmed. */
    fun message(sender: String, source: MessageSource, unread: Int, flag: Boolean): ByteArray =
        Frame.build('5', inverted) {
            putAscii(3, if (flag) "Y" else "N")
            this[4] = unread.coerceIn(0, 255).toByte()
            putText(5, sender)
            putAscii(25, source.code.toString())
        }
}
