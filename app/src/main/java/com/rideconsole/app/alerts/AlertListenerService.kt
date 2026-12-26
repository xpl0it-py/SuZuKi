package com.rideconsole.app.alerts

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.BundleCompat
import com.rideconsole.app.RideApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Android starts this once the user turns on "Notification access". It passes calls and messages to
 * RideService, which drops them when no bike is connected. Callbacks arrive on the main thread.
 */
class AlertListenerService : NotificationListenerService() {
    private val app get() = application as RideApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val detector = AlertDetector()
    private lateinit var callsOn: StateFlow<Boolean>
    private lateinit var messagesOn: StateFlow<Boolean>

    override fun onCreate() {
        super.onCreate()
        // Off until the settings are loaded, so a switched-off alert can never slip through.
        callsOn = app.store.callAlerts.stateIn(scope, SharingStarted.Eagerly, false)
        messagesOn = app.store.messageAlerts.stateIn(scope, SharingStarted.Eagerly, false)
    }

    override fun onListenerConnected() = detector.reset()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val note = read(sbn) ?: return
        detector.posted(note, Telephony.Sms.getDefaultSmsPackage(this))?.let(::publish)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val ended = detector.removed(sbn.key) ?: return
        publish(ended)
        scope.launch {
            // An answered call switches the phone to call audio. Rejected calls count as missed,
            // as in the original app.
            delay(ANSWER_WAIT_MS)
            val mode = getSystemService(AudioManager::class.java).mode
            if (mode == AudioManager.MODE_NORMAL) publish(detector.missed(ended))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun publish(alert: BikeAlert) {
        val wanted = if (alert is BikeAlert.Message) messagesOn.value else callsOn.value
        if (wanted) app.alerts.tryEmit(alert)
    }

    /** Returns null for everything that is not a call or a message. */
    private fun read(sbn: StatusBarNotification): Note? {
        val notification = sbn.notification
        // A group summary repeats what its child notifications already say.
        if (sbn.packageName == packageName || notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        return when (notification.category) {
            Notification.CATEGORY_CALL -> readCall(sbn)
            Notification.CATEGORY_MESSAGE -> readMessage(sbn)
            else -> null
        }
    }

    private fun readCall(sbn: StatusBarNotification): Note {
        val notification = sbn.notification
        val extras = notification.extras
        val incoming = if (extras.containsKey(Notification.EXTRA_CALL_TYPE)) {
            extras.getInt(Notification.EXTRA_CALL_TYPE) == CALL_TYPE_INCOMING
        } else {
            // Older style: only a ringing call wants the full screen, only a running one has a timer.
            notification.fullScreenIntent != null && !extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        }
        val person = BundleCompat.getParcelable(extras, Notification.EXTRA_CALL_PERSON, Person::class.java)
        return Note(
            key = sbn.key,
            packageName = sbn.packageName,
            kind = if (incoming) NoteKind.INCOMING_CALL else NoteKind.OTHER_CALL,
            name = person?.name?.toString() ?: title(notification) ?: UNKNOWN,
        )
    }

    private fun readMessage(sbn: StatusBarNotification): Note? {
        val notification = sbn.notification
        val messages = NotificationCompat.MessagingStyle
            .extractMessagingStyleFromNotification(notification)?.messages.orEmpty()
        val newest = messages.maxByOrNull { it.timestamp }
        // No sender means the user wrote it, for example a reply from the notification.
        if (newest != null && newest.person == null) return null
        val unread = notification.extras.getInt(EXTRA_UNREAD, 0)
        return Note(
            key = sbn.key,
            packageName = sbn.packageName,
            kind = NoteKind.MESSAGE,
            name = title(notification) ?: newest?.person?.name?.toString() ?: UNKNOWN,
            unread = if (unread > 0) unread else messages.count { it.person != null }.coerceAtLeast(1),
            messageTime = newest?.timestamp ?: notification.`when`,
        )
    }

    private fun title(notification: Notification) =
        notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }

    companion object {
        private const val UNKNOWN = "Unknown"
        private const val ANSWER_WAIT_MS = 1_500L
        private const val CALL_TYPE_INCOMING = 1 // Notification.CallStyle.CALL_TYPE_INCOMING
        private const val EXTRA_UNREAD = "android.conversationUnreadMessageCount"

        fun component(context: Context) = ComponentName(context, AlertListenerService::class.java)

        fun isAllowed(context: Context) =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}
