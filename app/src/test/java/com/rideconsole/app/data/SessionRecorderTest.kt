package com.rideconsole.app.data

import com.rideconsole.app.protocol.BikeDataParser
import com.rideconsole.app.protocol.BikeProfile
import com.rideconsole.app.protocol.Frame
import com.rideconsole.app.protocol.toHex
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionRecorderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val bike = BikeProfile("SBM010000000")
    private var now = LocalDateTime.of(2026, 12, 23, 14, 5, 33)
    private val scope = CoroutineScope(Job())
    private val recorder by lazy { SessionRecorder(temp.root.resolve("sessions"), scope) { now } }

    private val packet = Frame.build('7', false) {
        "062012345001234000056".forEachIndexed { i, c -> this[2 + i] = c.code.toByte() }
        this[23] = 0x5A
        this[24] = '4'.code.toByte()
    }

    private fun waitForDisk() = runBlocking { scope.coroutineContext.job.children.forEach { it.join() } }

    @Test
    fun savesRawAndDecodedValuesInAFileNamedByDate() = runBlocking {
        recorder.linkUp(bike, "service a\n  characteristic b")
        recorder.record(packet, BikeDataParser.parse(packet, bike))
        recorder.record(byteArrayOf(1, 0x41), null)
        recorder.stop()
        waitForDisk()

        val session = recorder.list().single()
        assertEquals("2026-12-23_14-05-33.txt", session.file.name)
        assertEquals("2026-12-23 14:05:33", session.title)

        val text = recorder.read(session.file)
        assertTrue(text.header.contains("#     characteristic b"))
        assertEquals(3, text.totalLines)
        val known = text.lastLines[0].split("\t")
        assertEquals("2026-12-23 14:05:33.000", known[0])
        assertEquals("OK", known[1])
        assertEquals(packet.toHex(), known[2])
        assertTrue(known[4].startsWith("speed_kmh=62 odometer_km=12345 trip_a_km=123.4 trip_b_km=5.6 fuel_bars=4"))
        assertTrue(known[4].endsWith("byte23=5A"))
        assertEquals("2026-12-23 14:05:33.000\tUNKNOWN\t01 41\t.A", text.lastLines[1])
        assertNull(recorder.error.value)
    }

    @Test
    fun savesSentPacketsButNotTheNamesInAlerts() = runBlocking {
        recorder.linkUp(bike, "")
        recorder.sent(byteArrayOf(0x33, 0x01), ok = true)
        recorder.sent(byteArrayOf(0x33), ok = false)
        recorder.sentPrivate('2', ok = true)
        waitForDisk()
        val lines = recorder.read(recorder.list().single().file).lastLines.map { it.substringAfter("\t") }
        assertEquals(listOf("TX\t33 01\t3.", "TX FAILED\t33\t3", "TX\talert type 2 (name hidden)"), lines)
    }

    @Test
    fun shortDropContinuesButLongDropStartsANewSession() = runBlocking {
        recorder.linkUp(bike, "")
        recorder.linkLost()
        recorder.linkLost() // repeated reports are written once
        now = now.plusMinutes(4)
        recorder.linkUp(bike, "")
        waitForDisk()
        assertEquals(1, recorder.list().size)
        assertEquals(2, recorder.read(recorder.list().single().file).totalLines)

        recorder.linkLost()
        now = now.plusMinutes(6)
        recorder.linkUp(bike, "")
        waitForDisk()
        assertEquals(2, recorder.list().size)
    }

    @Test
    fun deletesOldSessionsButNotTheRunningOne() = runBlocking {
        recorder.linkUp(bike, "")
        waitForDisk()
        val file = recorder.list().single().file
        recorder.delete(file)
        assertEquals(1, recorder.list().size)
        recorder.stop()
        waitForDisk()
        recorder.delete(file)
        assertEquals(0, recorder.list().size)
    }
}
