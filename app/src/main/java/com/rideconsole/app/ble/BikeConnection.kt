package com.rideconsole.app.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.util.Log
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import no.nordicsemi.android.ble.BleManager
import no.nordicsemi.android.ble.observer.ConnectionObserver

/** The bike's Bluetooth addresses for data, learned on the first connection. */
data class GattLayout(val service: String, val write: String, val notify: String)

/**
 * The link to one bike (PROTOCOL.md section 1). Nordic's [BleManager] runs one Bluetooth operation
 * at a time, which Android requires but does not enforce.
 *
 * All callbacks arrive on the main thread.
 */
class BikeConnection(
    context: Context,
    /** The layout saved earlier, or null for a new bike. */
    private val expectedLayout: GattLayout?,
    private val listener: Listener,
) : BleManager(context) {

    interface Listener {
        /** [channels] is a readable list of everything the console offers over Bluetooth. */
        fun onReady(layout: GattLayout, channels: String)
        fun onPacket(bytes: ByteArray)

        /** [willReconnect] is true when Android is already waiting for the bike to come back. */
        fun onDisconnected(willReconnect: Boolean)

        /** The device cannot be used; retrying would not help. */
        fun onUnusable(message: String)
    }

    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var layout: GattLayout? = null
    private var channels = ""
    private var problem: String? = null
    private var notificationsOn = false

    init {
        connectionObserver = object : ConnectionObserver {
            override fun onDeviceConnecting(device: BluetoothDevice) = Unit
            override fun onDeviceConnected(device: BluetoothDevice) = Unit
            override fun onDeviceDisconnecting(device: BluetoothDevice) = Unit

            override fun onDeviceReady(device: BluetoothDevice) {
                val found = layout
                when {
                    // A 30-byte packet needs 3 more bytes of Bluetooth overhead.
                    mtu < MIN_MTU -> giveUp("The bike only accepts short messages (MTU $mtu, need $MIN_MTU).")
                    !notificationsOn || found == null -> giveUp("The bike refused to send live data.")
                    else -> listener.onReady(found, channels)
                }
            }

            override fun onDeviceFailedToConnect(device: BluetoothDevice, reason: Int) = ended(reason)
            override fun onDeviceDisconnected(device: BluetoothDevice, reason: Int) = ended(reason)
        }
    }

    /** Tries now, then keeps waiting until the bike is in range, also after a lost link. */
    fun open(device: BluetoothDevice) {
        connect(device).useAutoConnect(true).enqueue()
    }

    /** Drops the link for good. No callbacks follow. */
    fun shutdown() {
        connectionObserver = null
        if (isConnected) disconnect().done { close() }.fail { _, _ -> close() }.enqueue() else close()
    }

    /** Sends one packet and waits until Bluetooth has handled it. Returns false if it failed. */
    suspend fun send(bytes: ByteArray): Boolean {
        val target = writeChar
        if (!isReady || target == null) return false
        val type = if (target.has(BluetoothGattCharacteristic.PROPERTY_WRITE)) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        return suspendCancellableCoroutine { waiting ->
            fun finish(ok: Boolean) {
                if (waiting.isActive) waiting.resume(ok)
            }
            writeCharacteristic(target, bytes, type)
                .done { finish(true) }
                .fail { _, _ -> finish(false) }
                .invalid { finish(false) }
                .enqueue()
        }
    }

    /**
     * Called after service discovery. The original app picks the 4th service, writes to its first
     * characteristic and listens to its second. We check that these can really do that.
     */
    override fun isRequiredServiceSupported(gatt: BluetoothGatt): Boolean {
        problem = null
        channels = describe(gatt)
        val service = gatt.services.getOrNull(SERVICE_INDEX)
        val write = service?.characteristics?.getOrNull(WRITE_INDEX)
        val notify = service?.characteristics?.getOrNull(NOTIFY_INDEX)
        if (service == null || write == null || notify == null) {
            problem = "This device does not have the expected Bluetooth services."
            return false
        }
        val canWrite = write.has(BluetoothGattCharacteristic.PROPERTY_WRITE) ||
            write.has(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)
        if (!canWrite || !notify.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY)) {
            problem = "The expected Bluetooth channels cannot write and notify (service ${service.uuid})."
            return false
        }
        val found = GattLayout(service.uuid.toString(), write.uuid.toString(), notify.uuid.toString())
        if (expectedLayout != null && expectedLayout != found) {
            problem = "The bike's Bluetooth channels changed. Forget the bike and add it again."
            return false
        }
        writeChar = write
        notifyChar = notify
        layout = found
        return true
    }

    /** Runs after every successful (re)connect, in this order. */
    override fun initialize() {
        notificationsOn = false
        // Android 14+ may ask the bike for 517 instead of 250; the bike answers with what it supports.
        requestMtu(REQUESTED_MTU).enqueue()
        sleep(SETTLE_MS).enqueue()
        setNotificationCallback(notifyChar).with { _, data -> data.value?.let(listener::onPacket) }
        enableNotifications(notifyChar).done { notificationsOn = true }.enqueue()
    }

    override fun onServicesInvalidated() {
        writeChar = null
        notifyChar = null
        layout = null
    }

    override fun getMinLogPriority() = Log.INFO

    override fun log(priority: Int, message: String) {
        Log.println(priority, "BikeConnection", message)
    }

    private fun giveUp(message: String) {
        shutdown()
        listener.onUnusable(message)
    }

    private fun ended(reason: Int) {
        if (reason == ConnectionObserver.REASON_NOT_SUPPORTED) {
            giveUp(problem ?: "This device is not supported.")
        } else {
            listener.onDisconnected(willReconnect = reason == ConnectionObserver.REASON_LINK_LOSS)
        }
    }

    /** Uses only what service discovery already returned, so nothing extra is sent to the bike. */
    private fun describe(gatt: BluetoothGatt): String =
        gatt.services.withIndex().joinToString("\n") { (index, service) ->
            val characteristics = service.characteristics.withIndex().joinToString("") { (i, c) ->
                val abilities = listOfNotNull(
                    "read".takeIf { c.has(BluetoothGattCharacteristic.PROPERTY_READ) },
                    "write".takeIf { c.has(BluetoothGattCharacteristic.PROPERTY_WRITE) },
                    "write-no-response".takeIf { c.has(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) },
                    "notify".takeIf { c.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY) },
                    "indicate".takeIf { c.has(BluetoothGattCharacteristic.PROPERTY_INDICATE) },
                )
                "\n  characteristic $i ${c.uuid} (${abilities.joinToString()})"
            }
            "service $index ${service.uuid}$characteristics"
        }

    private fun BluetoothGattCharacteristic.has(property: Int) = properties and property != 0

    private companion object {
        const val SERVICE_INDEX = 3
        const val WRITE_INDEX = 0
        const val NOTIFY_INDEX = 1
        const val REQUESTED_MTU = 250
        const val MIN_MTU = 33
        const val SETTLE_MS = 500L
    }
}
