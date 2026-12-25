package com.rideconsole.app.navigation

import com.rideconsole.app.protocol.NavStatus
import com.rideconsole.app.protocol.TurnCode
import java.time.LocalTime
import kotlinx.coroutines.flow.StateFlow

/** One moment of guidance, independent of which map engine produced it. */
data class NavState(
    val turn: TurnCode,
    val metersToTurn: Int,
    val metersRemaining: Int,
    val eta: LocalTime,
    val status: NavStatus,
)

/**
 * Anything that can guide the rider. The Bluetooth code only knows this interface, so Google
 * Navigation can replace the demo later without touching the bike side.
 */
interface NavigationSource {
    /** Null when not navigating. */
    val state: StateFlow<NavState?>
}
