package com.rideconsole.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.rideconsole.app.protocol.BikeProfile
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class ScannedBike(val mac: String, val name: String)

class ScanFailedException(message: String) : Exception(message)

class BikeScanner(private val context: Context) {
    /**
     * Emits matching bikes for as long as it is collected. The caller sets the time limit.
     * No scan filter is given to Android because the original app filters by name afterwards
     * (IMPLEMENTATION_NOTES.md section 2).
     */
    @SuppressLint("MissingPermission") // The UI only scans after the permissions are granted.
    fun scan(): Flow<ScannedBike> = callbackFlow {
        val scanner = context.getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(ScanFailedException("Bluetooth is off"))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name
                if (name != null && BikeProfile.isBikeName(name)) {
                    trySend(ScannedBike(result.device.address, name))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(ScanFailedException("Scan failed (Android error $errorCode). Wait 30 seconds and try again."))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        awaitClose { scanner.stopScan(callback) }
    }

    companion object {
        const val SCAN_TIME_MS = 8_000L
    }
}
