package com.rideconsole.app

import com.rideconsole.app.navigation.FakeNavigationSource
import com.rideconsole.app.protocol.NavStatus
import com.rideconsole.app.protocol.TurnCode
import com.rideconsole.app.service.PhoneStatusReader
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoAndSignalTest {
    @Test
    fun demoRouteCountsDownAndArrives() {
        val route = FakeNavigationSource.route { LocalTime.NOON }.toList()
        assertEquals(1_200, route.first().metersToTurn)
        assertEquals(3_300, route.first().metersRemaining)
        assertTrue(route.zipWithNext().all { (a, b) -> b.metersRemaining <= a.metersRemaining })
        assertTrue(route.all { it.metersToTurn <= it.metersRemaining })
        assertEquals(NavStatus.ARRIVED, route.last().status)
        assertEquals(TurnCode.DESTINATION, route.last().turn)
    }

    @Test
    fun signalConversion() {
        assertEquals(listOf(null, 1, 2, 3, 3), (0..4).map(PhoneStatusReader::consoleSignal))
    }
}
