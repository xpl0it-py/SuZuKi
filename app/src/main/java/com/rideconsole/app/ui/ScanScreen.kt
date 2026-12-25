package com.rideconsole.app.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rideconsole.app.RideApp
import com.rideconsole.app.ble.BikeScanner
import com.rideconsole.app.ble.ScanFailedException
import com.rideconsole.app.ble.ScannedBike
import com.rideconsole.app.protocol.BikeProfile
import kotlinx.coroutines.withTimeoutOrNull

@SuppressLint("MissingPermission") // This screen is only shown once the permissions are granted.
@Composable
fun ScanScreen(app: RideApp, modifier: Modifier, onPick: (ScannedBike) -> Unit) {
    val context = LocalContext.current
    val saved by app.store.bike.collectAsStateWithLifecycle(null)
    var found by remember { mutableStateOf(emptyList<ScannedBike>()) }
    var scanning by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.bluetoothOn()) attempt++
    }

    // Changing "attempt" cancels this block and runs it again. Leaving the screen stops the scan.
    LaunchedEffect(attempt) {
        found = emptyList()
        error = null
        scanning = true
        try {
            withTimeoutOrNull(BikeScanner.SCAN_TIME_MS) {
                BikeScanner(context.applicationContext).scan().collect { bike ->
                    if (found.none { it.mac == bike.mac }) found = found + bike
                }
            }
        } catch (e: ScanFailedException) {
            error = e.message
        }
        scanning = false
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!scanning) {
            if (context.bluetoothOn()) {
                Button(onClick = { attempt++ }) { Text("Scan again") }
            } else {
                Button(onClick = { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }) {
                    Text("Turn on Bluetooth")
                }
            }
        }
        if (found.isEmpty() && error == null) {
            Text(
                if (scanning) "Looking for your bike. Keep the ignition on."
                else "No bike found. Switch the ignition on, close the Suzuki app and stay close to the bike.",
            )
        }
        LazyColumn {
            // The saved bike goes first.
            items(found.sortedByDescending { it.mac == saved?.mac }, key = { it.mac }) { bike ->
                ListItem(
                    headlineContent = { Text(BikeProfile(bike.name).model.displayName) },
                    supportingContent = {
                        Text(if (bike.mac == saved?.mac) "${bike.name} (your bike)" else bike.name)
                    },
                    modifier = Modifier.clickable { onPick(bike) },
                )
                HorizontalDivider()
            }
        }
    }
}

private fun Context.bluetoothOn() =
    getSystemService(BluetoothManager::class.java).adapter?.isEnabled == true
