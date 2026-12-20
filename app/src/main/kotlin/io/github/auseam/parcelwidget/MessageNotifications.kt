package io.github.auseam.parcelwidget

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat

internal fun notificationAccess(context: Context): Boolean =
    context.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(context, MessageNotifications::class.java))

class MessageNotifications : NotificationListenerService() {
    companion object {
        @Volatile private var connected = false

        fun ensureConnected(context: Context) {
            if (connected) return
            try {
                if (notificationAccess(context)) {
                    requestRebind(ComponentName(context, MessageNotifications::class.java))
                }
            } catch (_: RuntimeException) {
                Log.w("ParcelWidget", "Notification listener rebind unavailable")
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        val app = applicationContext
        val smsPackage = Telephony.Sms.getDefaultSmsPackage(this)
        // Reconnect can happen after a lock-screen cleanup. Reuse notification identity and timestamps.
        val cutoff = System.currentTimeMillis() - minOf(2,options().getInt("days",14).coerceAtLeast(1)) * 86_400_000L
        val visible = try { activeNotifications.orEmpty() } catch (_: RuntimeException) { emptyArray() }
        visible.filter { it.packageName == smsPackage && it.postTime >= cutoff }.forEach { readSafely(it,cutoff) }
        ParcelWork.arrivals.execute {
            InboxChanges.catchUp(app)
            PickupWidget.refresh(app)
        }
    }

    override fun onListenerDisconnected() {
        connected = false
        super.onListenerDisconnected()
        ensureConnected(this)
    }

    override fun onDestroy() {
        connected = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == Telephony.Sms.getDefaultSmsPackage(this)) readSafely(sbn,0L)
    }

    private fun readSafely(sbn: StatusBarNotification, cutoff: Long) {
        try {
            readNotice(sbn, cutoff)
        } catch (_: RuntimeException) {
            Log.w("ParcelWidget","Unreadable messaging notification")
        }
    }

    private fun readNotice(sbn: StatusBarNotification, cutoff: Long) {
        if (sbn.user != android.os.Process.myUserHandle()) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val messages = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)?.messages
        val notices = if (!messages.isNullOrEmpty()) {
            messages.filter { it.person != null }.mapNotNull { message ->
                message.text?.toString()?.let { Triple(it, message.timestamp, message.person?.key ?: message.person?.name?.toString().orEmpty()) }
            }
        } else {
            val body = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
                ?: n.extras.getCharSequence(Notification.EXTRA_TEXT) ?: return
            listOf(Triple(body.toString(),sbn.postTime,""))
        }
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val storeContext = applicationContext
        ParcelWork.arrivals.execute {
            val store = ParcelStore.get(storeContext)
            var added = 0
            for ((body, time, sender) in notices) {
                if (body.isBlank() || body.length > 8192) continue
                val dated = time.takeIf { it > 0 } ?: sbn.postTime
                if (dated < cutoff) continue
                val parsed = store.parse(body).ifEmpty {
                    if (title == "顺丰速运") store.parse("【顺丰速运】$body") else emptyList()
                }
                if (parsed.isNotEmpty()) added += store.ingest(SmsEvent("", body, dated, notificationKey = "${sbn.key}:$sender"), parsed)
            }
            if (added > 0) store.notifyChanged()
        }
    }
}
