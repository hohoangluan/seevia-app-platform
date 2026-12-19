package com.youreyes.app.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.youreyes.app.actions.lookupSender
import com.youreyes.app.actions.smsSender
import com.youreyes.app.network.PhoneEventSender
import java.util.concurrent.Executors

class SmsReceivedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val pending = goAsync()
        executor.execute {
            try {
                val address = Telephony.Sms.Intents.getMessagesFromIntent(intent).firstOrNull()?.originatingAddress
                val notice = smsNotice(address) { lookupSender(context, it) }
                if (notice == null) {
                    pending.finish()
                } else {
                    PhoneEventSender.send(context, "sms_received", sender = notice.first, numberTail = notice.second,
                        complete = pending::finish)
                }
            } catch (_: RuntimeException) {
                pending.finish()
            }
        }
    }

    private companion object {
        val executor = Executors.newSingleThreadExecutor()
    }
}

/** Contact name with its tail, or the same sender label the inbox reader uses when there is no contact. */
internal fun smsNotice(address: String?, contactName: (String) -> String?): Pair<String, String?>? =
    address?.trim()?.takeIf { it.isNotEmpty() }?.let { smsSender(it, contactName) }
