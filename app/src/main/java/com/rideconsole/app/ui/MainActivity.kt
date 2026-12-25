package com.rideconsole.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.rideconsole.app.LinkState
import com.rideconsole.app.RideApp
import com.rideconsole.app.service.RideService
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as RideApp
        setContent {
            val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            MaterialTheme(colorScheme = colors) { AppRoot(app) }
        }
    }
}

private enum class Screen(val title: String) {
    DASHBOARD("Ride Console"),
    SCAN("Find your bike"),
    SESSIONS("Sessions"),
    SETTINGS("Settings"),
}

private val bluetoothPermissions =
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

private fun Context.hasBluetoothPermissions() = bluetoothPermissions.all {
    ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot(app: RideApp) {
    val context = LocalContext.current
    var screen by rememberSaveable { mutableStateOf(Screen.DASHBOARD) }
    var allowed by remember { mutableStateOf(context.hasBluetoothPermissions()) }

    // Check again whenever the app returns, for example from the system settings.
    LifecycleResumeEffect(Unit) {
        allowed = context.hasBluetoothPermissions()
        onPauseOrDispose { }
    }

    // Reconnect to the saved bike on start, unless the rider disconnected on purpose.
    LaunchedEffect(allowed) {
        if (!allowed) return@LaunchedEffect
        val bike = app.store.bike.first() ?: return@LaunchedEffect
        if (!app.store.userDisconnected.first() && app.state.value.link == LinkState.DISCONNECTED) {
            RideService.connect(context, bike.mac, bike.name)
        }
    }

    BackHandler(enabled = screen != Screen.DASHBOARD) { screen = Screen.DASHBOARD }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(screen.title) },
                actions = {
                    if (screen == Screen.DASHBOARD) {
                        TextButton(onClick = { screen = Screen.SESSIONS }) { Text("Sessions") }
                        TextButton(onClick = { screen = Screen.SETTINGS }) { Text("Settings") }
                    } else {
                        TextButton(onClick = { screen = Screen.DASHBOARD }) { Text("Done") }
                    }
                },
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
        when {
            !allowed -> PermissionScreen(modifier) { allowed = context.hasBluetoothPermissions() }
            screen == Screen.SCAN -> ScanScreen(app, modifier) { bike ->
                RideService.connect(context, bike.mac, bike.name)
                screen = Screen.DASHBOARD
            }
            screen == Screen.SESSIONS -> SessionsScreen(app, modifier)
            screen == Screen.SETTINGS -> SettingsScreen(app, modifier)
            else -> DashboardScreen(app, modifier) { screen = Screen.SCAN }
        }
    }
}

@Composable
private fun PermissionScreen(modifier: Modifier, onResult: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onResult()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("The app needs Nearby devices permission to find your bike and talk to it.")
        Text("Notifications are optional. They show the connection while the app is in the background.")
        Button(onClick = { request.launch(bluetoothPermissions + Manifest.permission.POST_NOTIFICATIONS) }) {
            Text("Allow")
        }
        // After two refusals Android stops showing the dialog, so offer the settings page too.
        OutlinedButton(onClick = {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        }) { Text("Open app settings") }
    }
}
