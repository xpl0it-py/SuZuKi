package com.rideconsole.app

import android.app.Application
import com.rideconsole.app.alerts.BikeAlert
import com.rideconsole.app.data.BikeStore
import com.rideconsole.app.data.SessionRecorder
import com.rideconsole.app.navigation.NavState
import com.rideconsole.app.protocol.BikeData
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class LinkState { DISCONNECTED, CONNECTING, CONNECTED }

/** Everything the screens show. RideService writes it, the UI only reads it. */
data class RideState(
    val link: LinkState = LinkState.DISCONNECTED,
    val bikeName: String? = null,
    val data: BikeData? = null,
    val nav: NavState? = null,
    val message: String? = null,
)

/** Created once per process, so it is a simple place for objects shared by service and UI. */
class RideApp : Application() {
    val store by lazy { BikeStore(this) }

    // Not tied to the service, so the last lines are still written after the service has stopped.
    val recorder by lazy { SessionRecorder(filesDir.resolve("sessions"), CoroutineScope(SupervisorJob())) }
    val state = MutableStateFlow(RideState())

    /** Calls and messages for the console. Without a connected bike nobody listens and they are dropped. */
    val alerts = MutableSharedFlow<BikeAlert>(
        extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val packetLog = MutableStateFlow<List<String>>(emptyList())

    fun logPacket(line: String) {
        val time = LocalTime.now().truncatedTo(ChronoUnit.MILLIS)
        packetLog.update { (it + "$time $line").takeLast(LOG_LINES) }
    }

    private companion object {
        const val LOG_LINES = 200
    }
}
