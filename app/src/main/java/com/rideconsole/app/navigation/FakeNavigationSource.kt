package com.rideconsole.app.navigation

import com.rideconsole.app.protocol.NavStatus
import com.rideconsole.app.protocol.TurnCode
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Plays an invented route so the console can be tested while parked. */
class FakeNavigationSource(private val scope: CoroutineScope) : NavigationSource {
    private val _state = MutableStateFlow<NavState?>(null)
    override val state: StateFlow<NavState?> = _state.asStateFlow()

    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            for (step in route()) {
                _state.value = step
                delay(1_000)
            }
            _state.value = null
        }
    }

    fun stop() {
        job?.cancel()
        _state.value = null
    }

    companion object {
        private const val METERS_PER_SECOND = 25
        private const val ARRIVED_SECONDS = 5

        /** Each leg: how far to ride, and what to do at its end. The first is over 1 km to test km. */
        private val legs = listOf(
            1_200 to TurnCode.RIGHT,
            400 to TurnCode.LEFT,
            500 to TurnCode.ROUNDABOUT_STRAIGHT,
            300 to TurnCode.SLIGHT_RIGHT,
            300 to TurnCode.FORK_LEFT,
            300 to TurnCode.U_TURN_RIGHT,
            300 to TurnCode.DESTINATION,
        )

        /** One state per second. */
        fun route(now: () -> LocalTime = LocalTime::now): Sequence<NavState> = sequence {
            var remaining = legs.sumOf { it.first }
            for ((length, turn) in legs) {
                for (toTurn in length downTo 1 step METERS_PER_SECOND) {
                    val left = remaining - (length - toTurn)
                    val eta = now().plusSeconds((left / METERS_PER_SECOND).toLong())
                    yield(NavState(turn, toTurn, left, eta, NavStatus.NORMAL))
                }
                remaining -= length
            }
            repeat(ARRIVED_SECONDS) {
                yield(NavState(TurnCode.DESTINATION, 0, 0, now(), NavStatus.ARRIVED))
            }
        }
    }
}
