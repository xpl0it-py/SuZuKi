package com.rideconsole.app.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rideconsole.app.LinkState
import com.rideconsole.app.RideApp
import com.rideconsole.app.alerts.AlertListenerService
import com.rideconsole.app.alerts.BikeAlert
import com.rideconsole.app.protocol.CallSource
import com.rideconsole.app.protocol.Frame
import com.rideconsole.app.protocol.MessageSource
import com.rideconsole.app.service.RideService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val VISIBLE_LOG_LINES = 40
private const val TEST_RING_MS = 4_000L

@Composable
fun SettingsScreen(app: RideApp, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RiderNameSection(app)
        AlertsSection(app)
        BikeSection(app)
        PacketLogSection(app)
    }
}

@Composable
private fun RiderNameSection(app: RideApp) {
    val scope = rememberCoroutineScope()
    val current by app.store.riderName.collectAsStateWithLifecycle(null)
    var text by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (text == null) text = app.store.riderName.first() }

    Section("Rider name") {
        OutlinedTextField(
            value = text.orEmpty(),
            // Only plain characters: the console cannot show others (PROTOCOL.md section 2).
            onValueChange = { new -> text = new.filter { it in ' '..'~' }.take(Frame.TEXT_LENGTH) },
            singleLine = true,
            supportingText = { Text("Up to 20 English letters, digits or symbols. Sent at the next connection.") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { scope.launch { app.store.setRiderName(text.orEmpty()) } },
            enabled = text != null && text != current,
        ) { Text("Save name") }
    }
}

@Composable
private fun AlertsSection(app: RideApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by app.state.collectAsStateWithLifecycle()
    val calls by app.store.callAlerts.collectAsStateWithLifecycle(true)
    val messages by app.store.messageAlerts.collectAsStateWithLifecycle(true)
    var allowed by remember { mutableStateOf(AlertListenerService.isAllowed(context)) }
    // Check again when the user comes back from the system settings.
    LifecycleResumeEffect(Unit) {
        allowed = AlertListenerService.isAllowed(context)
        onPauseOrDispose { }
    }

    Section("Calls and messages") {
        Text(
            if (allowed) {
                "Names of callers and senders are shown on the bike. The message text is never sent."
            } else {
                "Turn on Notification access to show calls and messages on the bike. " +
                    "Android lets the app read all notifications; it only uses calls and messages."
            },
        )
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    AlertListenerService.component(context).flattenToString(),
                ),
            )
        }) { Text(if (allowed) "Notification access is on" else "Turn on Notification access") }
        SwitchRow("Calls", calls) { scope.launch { app.store.setCallAlerts(it) } }
        SwitchRow("Messages", messages) { scope.launch { app.store.setMessageAlerts(it) } }

        val connected = state.link == LinkState.CONNECTED
        Text(if (connected) "Test while parked:" else "Connect the bike to send a test alert.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = connected, onClick = {
                scope.launch {
                    app.alerts.emit(BikeAlert.Ringing("TEST CALL", CallSource.PHONE))
                    delay(TEST_RING_MS)
                    app.alerts.emit(BikeAlert.RingingEnded("TEST CALL", CallSource.PHONE))
                }
            }) { Text("Test call") }
            OutlinedButton(enabled = connected, onClick = {
                scope.launch { app.alerts.emit(BikeAlert.Message("TEST MESSAGE", MessageSource.SMS, 1)) }
            }) { Text("Test message") }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun BikeSection(app: RideApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bike = app.store.bike.collectAsStateWithLifecycle(null).value ?: return
    Section("Saved bike") {
        Value("Name", bike.name)
        Value("Address", bike.mac)
        SelectionContainer {
            Text(
                "Service ${bike.layout.service}\nWrite ${bike.layout.write}\nNotify ${bike.layout.notify}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OutlinedButton(onClick = {
            if (app.state.value.link != LinkState.DISCONNECTED) RideService.disconnect(context)
            scope.launch { app.store.forgetBike() }
        }) { Text("Forget this bike") }
    }
}

@Composable
private fun PacketLogSection(app: RideApp) {
    val context = LocalContext.current
    val log by app.packetLog.collectAsStateWithLifecycle()
    Section("Packet log") {
        Text("TX is phone to bike, RX is bike to phone. Newest first.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                enabled = log.isNotEmpty(),
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, log.joinToString("\n"))
                    context.startActivity(Intent.createChooser(send, "Share packet log"))
                },
            ) { Text("Share") }
            OutlinedButton(enabled = log.isNotEmpty(), onClick = { app.packetLog.value = emptyList() }) {
                Text("Clear")
            }
        }
        Text(
            log.takeLast(VISIBLE_LOG_LINES).asReversed().joinToString("\n").ifEmpty { "Nothing yet" },
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}
