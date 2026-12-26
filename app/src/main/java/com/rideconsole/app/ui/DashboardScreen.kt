package com.rideconsole.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rideconsole.app.LinkState
import com.rideconsole.app.RideApp
import com.rideconsole.app.RideState
import com.rideconsole.app.protocol.BikeData
import com.rideconsole.app.protocol.BikeProfile
import com.rideconsole.app.service.RideService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun DashboardScreen(app: RideApp, modifier: Modifier, onFindBike: () -> Unit) {
    val state by app.state.collectAsStateWithLifecycle()
    val saved by app.store.bike.collectAsStateWithLifecycle(null)

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LinkCard(app, state, saved?.name, onFindBike)
        if (state.link == LinkState.CONNECTED) {
            LiveData(state.data)
            DemoCard(state)
        }
    }
}

@Composable
private fun LinkCard(app: RideApp, state: RideState, savedName: String?, onFindBike: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = state.bikeName ?: savedName
    Section(
        when (state.link) {
            LinkState.CONNECTED -> "Connected"
            LinkState.CONNECTING -> "Connecting"
            LinkState.DISCONNECTED -> "Not connected"
        },
    ) {
        if (name != null) Text("${BikeProfile(name).model.displayName} ($name)")
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.link != LinkState.DISCONNECTED) {
                OutlinedButton(onClick = { RideService.disconnect(context) }) { Text("Disconnect") }
            } else {
                if (savedName != null) {
                    Button(onClick = {
                        scope.launch {
                            app.store.bike.first()?.let { RideService.connect(context, it.mac, it.name) }
                        }
                    }) { Text("Connect") }
                }
                OutlinedButton(onClick = onFindBike) { Text("Find a bike") }
            }
        }
    }
}

@Composable
private fun LiveData(data: BikeData?) {
    if (data == null) {
        Section("Live data") { Text("Waiting for the first message from the bike") }
        return
    }
    Section("Live data") {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(data.speedKmh?.toString() ?: "--", style = MaterialTheme.typography.displayLarge)
            Text(" km/h", Modifier.padding(bottom = 10.dp))
        }
        Value("Odometer", data.odometerKm?.let { "$it km" })
        Value("Trip A", data.tripAKm?.let { "$it km" })
        Value("Trip B", data.tripBKm?.let { "$it km" })
        if (data.batteryPercent != null) Value("Battery", "${data.batteryPercent}%")
        else Value("Fuel", "${data.fuelBars} of 6")
        data.engineTempC?.let { Value("Engine temperature (likely)", "$it °C") }
    }
}

@Composable
private fun DemoCard(state: RideState) {
    val context = LocalContext.current
    val nav = state.nav
    Section("Demo route") {
        Text("Sends invented directions to test the console. Use it only while parked.")
        if (nav != null) {
            Value("Next", nav.turn.label)
            Value("Distance to turn", "${nav.metersToTurn} m")
            Value("Distance left", "${nav.metersRemaining} m")
            OutlinedButton(onClick = { RideService.stopDemo(context) }) { Text("Stop demo") }
        } else {
            Button(
                onClick = { RideService.startDemo(context) },
                enabled = (state.data?.speedKmh ?: 0) <= RideService.DEMO_MAX_KMH,
            ) { Text("Start demo") }
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun Value(label: String, value: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "--")
    }
}
