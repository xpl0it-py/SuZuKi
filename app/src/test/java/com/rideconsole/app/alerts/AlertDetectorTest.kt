package com.rideconsole.app.alerts

import com.rideconsole.app.protocol.CallSource
import com.rideconsole.app.protocol.MessageSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertDetectorTest {
    private val detector = AlertDetector()

    private fun post(note: Note) = detector.posted(note, smsPackage = "sms.app")
    private fun call(kind: NoteKind, name: String = "ALEX", app: String = "phone.app") =
        Note("call", app, kind, name)
    private fun message(time: Long, app: String = "sms.app", key: String = "chat", unread: Int = 1) =
        Note(key, app, NoteKind.MESSAGE, "ALEX", unread, time)

    @Test
    fun ringingIsReportedOnceUntilTheCallerNameChanges() {
        assertEquals(BikeAlert.Ringing("ALEX", CallSource.PHONE), post(call(NoteKind.INCOMING_CALL)))
        assertNull(post(call(NoteKind.INCOMING_CALL)))
        assertEquals(BikeAlert.Ringing("SAM", CallSource.PHONE), post(call(NoteKind.INCOMING_CALL, "SAM")))
    }

    @Test
    fun answeringEndsTheRingingAndHangingUpLaterIsNotAMissedCall() {
        post(call(NoteKind.INCOMING_CALL))
        assertEquals(BikeAlert.RingingEnded("ALEX", CallSource.PHONE), post(call(NoteKind.OTHER_CALL)))
        assertNull(detector.removed("call"))
    }

    @Test
    fun outgoingCallsAreIgnored() {
        assertNull(post(call(NoteKind.OTHER_CALL)))
        assertNull(detector.removed("call"))
    }

    @Test
    fun missedCallsAreCountedUntilReset() {
        post(call(NoteKind.INCOMING_CALL, app = "com.whatsapp"))
        val ended = detector.removed("call")!!
        assertEquals(BikeAlert.MissedCall("ALEX", CallSource.WHATSAPP, 1), detector.missed(ended))
        assertEquals(2, detector.missed(ended).count)
        detector.reset()
        assertEquals(1, detector.missed(ended).count)
    }

    @Test
    fun onlyNewMessagesAreReported() {
        assertEquals(BikeAlert.Message("ALEX", MessageSource.SMS, 1), post(message(10)))
        assertNull(post(message(10)))
        assertEquals(BikeAlert.Message("ALEX", MessageSource.SMS, 2), post(message(11, unread = 2)))
        detector.removed("chat")
        assertEquals(BikeAlert.Message("ALEX", MessageSource.SMS, 1), post(message(11)))
    }

    @Test
    fun messageSourceFollowsTheApp() {
        fun source(app: String) = (post(message(1, app, key = app)) as BikeAlert.Message).source
        assertEquals(MessageSource.SMS, source("sms.app"))
        assertEquals(MessageSource.WHATSAPP, source("com.whatsapp"))
        assertEquals(MessageSource.WHATSAPP, source("com.whatsapp.w4b"))
        assertEquals(MessageSource.OTHER, source("org.telegram.messenger"))
    }
}
