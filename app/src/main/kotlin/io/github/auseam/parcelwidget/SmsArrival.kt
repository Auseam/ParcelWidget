package io.github.auseam.parcelwidget

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import java.util.concurrent.Executors

object ParcelWork {
    val queue = Executors.newSingleThreadExecutor()
    // Keep broadcast deadlines independent of a large history scan.
    val arrivals = Executors.newSingleThreadExecutor()
}
fun Context.options() = getSharedPreferences("widget_options", Context.MODE_PRIVATE)
fun Context.allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

class SmsArrival : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION || !context.allowed(Manifest.permission.RECEIVE_SMS)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val first = parts.firstOrNull() ?: return
        context.options().edit().putLong("lastSmsBroadcast", System.currentTimeMillis()).apply()
        val event = SmsEvent(first.originatingAddress.orEmpty(),parts.joinToString("") { it.messageBody.orEmpty() },
            System.currentTimeMillis(),first.timestampMillis)
        val pending = goAsync()
        ParcelWork.arrivals.execute {
            try {
                val store = ParcelStore.get(context)
                if (store.ingest(event) > 0) store.notifyChanged()
            } finally { pending.finish() }
        }
    }
}
