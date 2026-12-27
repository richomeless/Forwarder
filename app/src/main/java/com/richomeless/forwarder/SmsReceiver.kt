package com.richomeless.forwarder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!Forward.prefs(context).getBoolean("enabled", false)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (parts.isNullOrEmpty()) return
        // A long SMS arrives in pieces: join them back into the original text.
        val body = parts.joinToString("") { it.messageBody ?: "" }
        Forward.log(context, "SMS received (${parts.size} part(s))")
        Forward.enqueue(context, parts[0].originatingAddress ?: "Unknown", body, parts[0].timestampMillis)
    }
}
