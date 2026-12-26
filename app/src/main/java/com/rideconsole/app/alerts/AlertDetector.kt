package com.rideconsole.app.alerts

import com.rideconsole.app.protocol.CallSource
import com.rideconsole.app.protocol.MessageSource

/** Something to show on the console. The message text itself is never read into one of these. */
sealed interface BikeAlert {
    data class Ringing(val caller: String, val source: CallSource) : BikeAlert

    /** The phone stopped ringing: answered, rejected or missed. */
    data class RingingEnded(val caller: String, val source: CallSource) : BikeAlert
    data class MissedCall(val caller: String, val source: CallSource, val count: Int) : BikeAlert
    data class Message(val sender: String, val source: MessageSource, val unread: Int) : BikeAlert
}

enum class NoteKind { INCOMING_CALL, OTHER_CALL, MESSAGE }

/** The few notification values the rules need, without Android types so they can be unit tested. */
data class Note(
    val key: String,
    val packageName: String,
    val kind: NoteKind,
    /** Caller or sender. */
    val name: String,
    val unread: Int = 1,
    /** Time of the newest message. Tells a new message from a refresh of the same notification. */
    val messageTime: Long = 0,
)

/** Turns notifications into console alerts. Call it from one thread. */
class AlertDetector {
    private val ringing = mutableMapOf<String, BikeAlert.Ringing>()
    private val newestMessage = mutableMapOf<String, Long>()
    private var missedCalls = 0

    fun posted(note: Note, smsPackage: String?): BikeAlert? = when (note.kind) {
        NoteKind.INCOMING_CALL -> {
            val call = BikeAlert.Ringing(note.name, callSource(note.packageName))
            // Phone apps refresh this notification while ringing, for example to add the photo.
            if (ringing.put(note.key, call) == call) null else call
        }
        // The same notification changes from "incoming" to "ongoing" when the call is answered.
        NoteKind.OTHER_CALL -> ringing.remove(note.key)?.ended()
        NoteKind.MESSAGE -> {
            val previous = newestMessage[note.key]
            if (previous != null && note.messageTime <= previous) {
                null
            } else {
                newestMessage[note.key] = note.messageTime
                BikeAlert.Message(note.name, messageSource(note.packageName, smsPackage), note.unread)
            }
        }
    }

    /** Returns the end of a call if [key] was ringing. It may turn out to be a missed call. */
    fun removed(key: String): BikeAlert.RingingEnded? {
        newestMessage.remove(key)
        return ringing.remove(key)?.ended()
    }

    fun missed(call: BikeAlert.RingingEnded) =
        BikeAlert.MissedCall(call.caller, call.source, ++missedCalls)

    /** Call when a new connection to the notifications starts. */
    fun reset() {
        ringing.clear()
        newestMessage.clear()
        missedCalls = 0
    }

    private fun BikeAlert.Ringing.ended() = BikeAlert.RingingEnded(caller, source)

    private fun callSource(packageName: String) =
        if (packageName in WHATSAPP) CallSource.WHATSAPP else CallSource.PHONE

    private fun messageSource(packageName: String, smsPackage: String?) = when (packageName) {
        in WHATSAPP -> MessageSource.WHATSAPP
        smsPackage -> MessageSource.SMS
        else -> MessageSource.OTHER
    }

    private companion object {
        val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}
