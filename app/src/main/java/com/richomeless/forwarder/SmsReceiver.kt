package com.richomeless.forwarder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!Forward.prefs(context).getBoolean("enabled", false)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return
        // A long SMS arrives in pieces: join them back into the original text.
        val body = parts.joinToString("") { it.messageBody ?: "" }
        val sender = parts[0].originatingAddress ?: "Unknown"
        val time = parts[0].timestampMillis
        if (!Extra.claim(context, sender, body, listOf(time), 1000)) return
        val sub = intent.getIntExtra(
            SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, intent.getIntExtra("subscription", -1)
        )
        Forward.log(context, "SMS received (${parts.size} part(s))")
        Extra.forward(context, sender, body, time, SubscriptionManager.getSlotIndex(sub))
    }
}
