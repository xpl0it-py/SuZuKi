package com.rideconsole.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rideconsole.app.ble.GattLayout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class SavedBike(val mac: String, val name: String, val layout: GattLayout)

private val Context.dataStore by preferencesDataStore("ride_console")

/** Settings that survive an app restart. */
class BikeStore(context: Context) {
    private val store = context.applicationContext.dataStore

    val bike: Flow<SavedBike?> = store.data.map { p ->
        val mac = p[MAC]
        val name = p[NAME]
        val service = p[SERVICE]
        val write = p[WRITE]
        val notify = p[NOTIFY]
        if (mac == null || name == null || service == null || write == null || notify == null) {
            null
        } else {
            SavedBike(mac, name, GattLayout(service, write, notify))
        }
    }

    val riderName: Flow<String> = store.data.map { it[RIDER] ?: DEFAULT_RIDER }

    /** True after the rider pressed Disconnect, so the app doesn't reconnect against their wish. */
    val userDisconnected: Flow<Boolean> = store.data.map { it[USER_DISCONNECTED] ?: false }

    val callAlerts: Flow<Boolean> = store.data.map { it[CALL_ALERTS] ?: true }
    val messageAlerts: Flow<Boolean> = store.data.map { it[MESSAGE_ALERTS] ?: true }

    suspend fun setCallAlerts(value: Boolean) {
        store.edit { it[CALL_ALERTS] = value }
    }

    suspend fun setMessageAlerts(value: Boolean) {
        store.edit { it[MESSAGE_ALERTS] = value }
    }

    suspend fun saveBike(bike: SavedBike) {
        store.edit {
            it[MAC] = bike.mac
            it[NAME] = bike.name
            it[SERVICE] = bike.layout.service
            it[WRITE] = bike.layout.write
            it[NOTIFY] = bike.layout.notify
        }
    }

    suspend fun forgetBike() {
        store.edit { p -> listOf(MAC, NAME, SERVICE, WRITE, NOTIFY).forEach { p.remove(it) } }
    }

    suspend fun setRiderName(name: String) {
        store.edit { it[RIDER] = name.trim().ifEmpty { DEFAULT_RIDER } }
    }

    suspend fun setUserDisconnected(value: Boolean) {
        store.edit { it[USER_DISCONNECTED] = value }
    }

    private companion object {
        const val DEFAULT_RIDER = "RIDER"
        val MAC = stringPreferencesKey("bike_mac")
        val NAME = stringPreferencesKey("bike_name")
        val SERVICE = stringPreferencesKey("service_uuid")
        val WRITE = stringPreferencesKey("write_uuid")
        val NOTIFY = stringPreferencesKey("notify_uuid")
        val RIDER = stringPreferencesKey("rider_name")
        val CALL_ALERTS = booleanPreferencesKey("call_alerts")
        val MESSAGE_ALERTS = booleanPreferencesKey("message_alerts")
        val USER_DISCONNECTED = booleanPreferencesKey("user_disconnected")
    }
}
