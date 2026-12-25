package com.rideconsole.app.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.Settings
import android.telephony.TelephonyManager
import com.rideconsole.app.protocol.PhoneStatus
import java.time.LocalTime

/** Collects the values for the once-a-second status packet. Needs no permissions. */
class PhoneStatusReader(private val context: Context) {
    private val telephony = context.getSystemService(TelephonyManager::class.java)

    fun read(): PhoneStatus {
        // "Sticky" broadcast: registering without a receiver returns the latest battery state.
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val state = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val airplane = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val hasSim = telephony?.simState == TelephonyManager.SIM_STATE_READY
        return PhoneStatus(
            batteryPercent = level * 100 / scale,
            charging = state == BatteryManager.BATTERY_STATUS_CHARGING,
            signal = if (airplane || !hasSim) null else consoleSignal(telephony?.signalStrength?.level ?: 0),
            time = LocalTime.now(),
        )
    }

    companion object {
        /**
         * PROVISIONAL: Android reports 0-4 and the console takes 0-3, but PROTOCOL.md does not say
         * how the original app converts them. Android's 0 means "none or unknown".
         */
        fun consoleSignal(androidLevel: Int): Int? =
            if (androidLevel <= 0) null else androidLevel.coerceAtMost(3)
    }
}
