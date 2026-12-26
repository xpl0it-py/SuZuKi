package com.rideconsole.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.rideconsole.app.LinkState
import com.rideconsole.app.R
import com.rideconsole.app.RideApp
import com.rideconsole.app.RideState
import com.rideconsole.app.alerts.BikeAlert
import com.rideconsole.app.ble.BikeConnection
import com.rideconsole.app.ble.GattLayout
import com.rideconsole.app.data.SavedBike
import com.rideconsole.app.navigation.FakeNavigationSource
import com.rideconsole.app.navigation.NavState
import com.rideconsole.app.protocol.BikeDataParser
import com.rideconsole.app.protocol.BikeProfile
import com.rideconsole.app.protocol.PacketBuilder
import com.rideconsole.app.protocol.toHex
import com.rideconsole.app.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns the bike link and all send timers. As a foreground service it keeps running with the screen
 * off. Everything here runs on the main thread, so no locking is needed; the waiting is done by
 * suspending, which does not block the UI.
 */
class RideService : LifecycleService() {
    private data class Target(val mac: String, val name: String)

    private val app get() = application as RideApp
    private lateinit var phone: PhoneStatusReader
    private lateinit var demo: FakeNavigationSource
    private lateinit var wakeLock: PowerManager.WakeLock

    /** The bike we want to be connected to. Null means "stay disconnected". */
    private var target: Target? = null
    private var connection: BikeConnection? = null
    private var connectJob: Job? = null
    private var sessionJob: Job? = null

    /** Last guidance sent and not yet ended on the console. */
    private var lastNav: NavState? = null

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> target?.let { openLink(it) }
                BluetoothAdapter.STATE_OFF -> if (target != null) linkLost("Bluetooth is off")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        phone = PhoneStatusReader(this)
        demo = FakeNavigationSource(lifecycleScope)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RideConsole:link")
        wakeLock.setReferenceCounted(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_link), NotificationManager.IMPORTANCE_LOW),
        )
        ContextCompat.registerReceiver(
            this, bluetoothReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        lifecycleScope.launch { demo.state.collect { nav -> app.state.update { it.copy(nav = nav) } } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } catch (e: RuntimeException) {
            // Thrown when a permission was withdrawn or Android forbids a background start.
            Log.e(TAG, "Cannot run in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_CONNECT -> {
                val mac = intent.getStringExtra(EXTRA_MAC)
                val name = intent.getStringExtra(EXTRA_NAME)
                if (mac != null && name != null) connectTo(Target(mac, name))
            }
            ACTION_DISCONNECT -> disconnectByUser()
            ACTION_START_DEMO -> {
                val state = app.state.value
                val parked = (state.data?.speedKmh ?: 0) <= DEMO_MAX_KMH
                if (state.link == LinkState.CONNECTED && parked) demo.start()
            }
            ACTION_STOP_DEMO -> demo.stop()
            null -> restoreAfterRestart()
        }
        return START_STICKY
    }

    /** Android killed and restarted the service: carry on with the saved bike. */
    private fun restoreAfterRestart() {
        lifecycleScope.launch {
            val bike = app.store.bike.first()
            if (target != null) return@launch
            if (bike == null || app.store.userDisconnected.first()) stopSelf()
            else connectTo(Target(bike.mac, bike.name))
        }
    }

    // ---- Link ----

    private fun connectTo(bike: Target) {
        if (bike == target) return
        target = bike
        openLink(bike)
    }

    private fun openLink(bike: Target, delayMs: Long = 0) {
        connectJob?.cancel()
        connectJob = lifecycleScope.launch {
            delay(delayMs)
            closeLink()
            app.store.setUserDisconnected(false)
            val saved = app.store.bike.first()?.takeIf { it.mac == bike.mac }
            app.state.value = RideState(LinkState.CONNECTING, bike.name)
            updateNotification()
            val adapter = getSystemService(BluetoothManager::class.java).adapter
            if (adapter == null || !adapter.isEnabled) {
                linkLost("Bluetooth is off") // bluetoothReceiver continues when it is switched on
                return@launch
            }
            connection = BikeConnection(this@RideService, saved?.layout, LinkListener(bike, saved != null))
                .also { it.open(adapter.getRemoteDevice(bike.mac)) }
        }
    }

    private inner class LinkListener(private val bike: Target, private var knownBike: Boolean) :
        BikeConnection.Listener {
        private val profile = BikeProfile(bike.name)

        override fun onReady(layout: GattLayout, channels: String) {
            app.recorder.linkUp(profile, channels)
            app.state.value = RideState(LinkState.CONNECTED, bike.name, nav = demo.state.value)
            updateNotification()
            wakeLock.acquire(WAKE_LOCK_MS)
            startSession(profile, knownBike)
            lifecycleScope.launch { app.store.saveBike(SavedBike(bike.mac, bike.name, layout)) }
            knownBike = true // the next automatic reconnect is "the same bike as last time"
        }

        override fun onPacket(bytes: ByteArray) {
            val data = BikeDataParser.parse(bytes, profile)
            app.recorder.record(bytes, data)
            app.logPacket("RX ${if (data == null) "ignored " else ""}${bytes.toHex()}")
            if (data == null) return
            app.state.update { it.copy(data = data) }
            // The demo shows invented directions, so it must never run during a real ride.
            if ((data.speedKmh ?: 0) > DEMO_MAX_KMH) demo.stop()
        }

        override fun onDisconnected(willReconnect: Boolean) {
            linkLost("Waiting for the bike")
            if (!willReconnect && target == bike) openLink(bike, RETRY_MS)
        }

        override fun onUnusable(message: String) {
            target = null
            finish(message)
        }
    }

    private fun linkLost(message: String) {
        sessionJob?.cancel()
        app.recorder.linkLost()
        if (wakeLock.isHeld) wakeLock.release()
        app.state.update { RideState(LinkState.CONNECTING, it.bikeName, nav = it.nav, message = message) }
        updateNotification()
    }

    private fun closeLink() {
        sessionJob?.cancel()
        connection?.shutdown()
        connection = null
        if (wakeLock.isHeld) wakeLock.release()
    }

    private fun disconnectByUser() {
        target = null
        connectJob?.cancel()
        connectJob = lifecycleScope.launch {
            app.store.setUserDisconnected(true)
            demo.stop()
            // Let the "navigation ended" packets go out first, but don't wait for a dead link.
            withTimeoutOrNull(NAV_END_WAIT_MS) {
                while (lastNav != null && sessionJob?.isActive == true) delay(NAV_INTERVAL_MS)
            }
            finish(null)
        }
    }

    private fun finish(message: String?) {
        demo.stop()
        closeLink()
        app.recorder.stop()
        app.state.value = RideState(message = message)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---- Sending ----

    private fun startSession(profile: BikeProfile, sameBike: Boolean) {
        sessionJob?.cancel()
        val packets = PacketBuilder(profile)
        sessionJob = lifecycleScope.launch {
            launch { sendPhoneStatus(packets, sameBike) }
            launch { sendNavigation(packets, sameBike) }
            launch { app.alerts.collect { sendAlert(packets, it) } }
        }
    }

    /** Every second; the rider name goes first on the first two ticks (PROTOCOL.md section 1). */
    private suspend fun sendPhoneStatus(packets: PacketBuilder, sameBike: Boolean) {
        var tick = 0
        every(STATUS_INTERVAL_MS) {
            if (tick < 2) sendRiderName(packets, sameBike)
            tick++
            send(packets.phoneStatus(phone.read()))
        }
    }

    private suspend fun sendNavigation(packets: PacketBuilder, sameBike: Boolean) {
        // collectLatest cancels the sending loop as soon as navigation starts or stops.
        demo.state.map { it != null }.distinctUntilChanged().collectLatest { active ->
            if (active) {
                repeat(NAME_REPEATS) {
                    sendRiderName(packets, sameBike)
                    delay(NAV_INTERVAL_MS)
                }
                every(NAV_INTERVAL_MS) {
                    // Read at the moment of sending, so a slow link never builds up old directions.
                    demo.state.value?.let { nav ->
                        lastNav = nav
                        send(packets.navigation(nav, navigating = true))
                    }
                }
            } else {
                lastNav?.let { nav ->
                    repeat(NAV_END_REPEATS) {
                        send(packets.navigation(nav, navigating = false))
                        delay(NAV_INTERVAL_MS)
                    }
                    lastNav = null
                }
            }
        }
    }

    /** PROTOCOL.md sections 7-9. Navigation and status packets continue in between. */
    private suspend fun sendAlert(packets: PacketBuilder, alert: BikeAlert) {
        when (alert) {
            is BikeAlert.Ringing -> sendCall(packets.call(alert.caller, alert.source, ringing = true))
            is BikeAlert.RingingEnded -> sendCall(packets.call(alert.caller, alert.source, ringing = false))
            is BikeAlert.MissedCall -> sendCall(packets.missedCall(alert.caller, alert.source, alert.count))
            // PROVISIONAL: the meaning of the flag is unknown; "Y" is what the test vector uses.
            is BikeAlert.Message ->
                sendPrivate(packets.message(alert.sender, alert.source, alert.unread, flag = true))
        }
    }

    private suspend fun sendCall(bytes: ByteArray) = repeat(CALL_REPEATS) {
        sendPrivate(bytes)
        delay(NAV_INTERVAL_MS)
    }

    /** The packet log and the ride file can be shared, so names of callers and senders must not end up in it. */
    private suspend fun sendPrivate(bytes: ByteArray) {
        val ok = connection?.send(bytes) ?: false
        val type = bytes[1].toInt().toChar()
        app.recorder.sentPrivate(type, ok)
        app.logPacket("${if (ok) "TX" else "TX FAILED"} alert type $type (name hidden)")
    }

    private fun PacketBuilder.navigation(nav: NavState, navigating: Boolean) =
        navigation(nav.turn, nav.metersToTurn, nav.metersRemaining, nav.eta, nav.status, navigating)

    private suspend fun sendRiderName(packets: PacketBuilder, sameBike: Boolean) =
        send(packets.riderName(app.store.riderName.first(), sameBike))

    private suspend fun send(bytes: ByteArray) {
        val ok = connection?.send(bytes) ?: false
        app.recorder.sent(bytes, ok)
        app.logPacket("${if (ok) "TX" else "TX FAILED"} ${bytes.toHex()}")
    }

    /** Runs [action], then waits for the rest of [periodMs]. Never overlaps with itself. */
    private suspend fun every(periodMs: Long, action: suspend () -> Unit) {
        while (currentJobActive()) {
            val started = SystemClock.elapsedRealtime()
            action()
            delay((periodMs - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(1))
        }
    }

    private suspend fun currentJobActive() = kotlin.coroutines.coroutineContext.isActive

    // ---- Android plumbing ----

    private fun notification(): Notification {
        val state = app.state.value
        val text = when (state.link) {
            LinkState.CONNECTED -> getString(R.string.link_connected, state.bikeName)
            LinkState.CONNECTING -> state.message ?: getString(R.string.link_connecting)
            LinkState.DISCONNECTED -> getString(R.string.link_connecting)
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, intent(this, ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_bike)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, getString(R.string.disconnect), stop)
            .build()
    }

    private fun updateNotification() =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onDestroy() {
        unregisterReceiver(bluetoothReceiver)
        closeLink()
        app.recorder.stop()
        app.state.update { RideState(message = it.message) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RideService"
        private const val CHANNEL = "link"
        private const val NOTIFICATION_ID = 1

        private const val ACTION_CONNECT = "connect"
        private const val ACTION_DISCONNECT = "disconnect"
        private const val ACTION_START_DEMO = "start_demo"
        private const val ACTION_STOP_DEMO = "stop_demo"
        private const val EXTRA_MAC = "mac"
        private const val EXTRA_NAME = "name"

        private const val STATUS_INTERVAL_MS = 1_000L
        private const val NAV_INTERVAL_MS = 200L
        private const val NAME_REPEATS = 3
        private const val CALL_REPEATS = 3
        private const val NAV_END_REPEATS = 10
        private const val NAV_END_WAIT_MS = 4_000L
        private const val RETRY_MS = 5_000L
        private const val WAKE_LOCK_MS = 12 * 60 * 60 * 1_000L

        /** Above this speed the demo route is stopped and cannot be started. */
        const val DEMO_MAX_KMH = 3

        private fun intent(context: Context, action: String) =
            Intent(context, RideService::class.java).setAction(action)

        fun connect(context: Context, mac: String, name: String) {
            context.startForegroundService(
                intent(context, ACTION_CONNECT).putExtra(EXTRA_MAC, mac).putExtra(EXTRA_NAME, name),
            )
        }

        fun disconnect(context: Context) {
            context.startForegroundService(intent(context, ACTION_DISCONNECT))
        }

        fun startDemo(context: Context) {
            context.startForegroundService(intent(context, ACTION_START_DEMO))
        }

        fun stopDemo(context: Context) {
            context.startForegroundService(intent(context, ACTION_STOP_DEMO))
        }
    }
}
