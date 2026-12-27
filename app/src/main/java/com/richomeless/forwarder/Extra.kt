package com.richomeless.forwarder

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import kotlin.math.abs

/** Two-SIM routing, recovery of missed messages, failure alerts and stop confirmation. */
object Extra {
    private const val CATCH_JOB = 1_000_000_000

    val PERMS: Array<String> = listOfNotNull(
        Manifest.permission.RECEIVE_SMS,
        Manifest.permission.READ_SMS,
        Manifest.permission.READ_PHONE_STATE,
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
    ).toTypedArray()

    private fun has(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun granted(c: Context) = PERMS.all { has(c, it) }

    private fun sims(c: Context): List<SubscriptionInfo> = runCatching {
        c.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList
    }.getOrNull().orEmpty()

    private fun name(c: Context, slot: Int): String {
        val sim = sims(c).firstOrNull { it.simSlotIndex == slot } ?: return ""
        val n = sim.carrierName?.toString().orEmpty().ifBlank { sim.displayName?.toString().orEmpty() }
        return if (n.isBlank()) "" else " · $n"
    }

    fun hint(c: Context, slot: Int): String {
        // An empty list means we cannot tell (no permission), so claim nothing.
        val found = sims(c)
        if (slot == 1 && found.isNotEmpty() && found.none { it.simSlotIndex == 1 })
            return "SIM 2 · الشريحة الثانية غير موجودة"
        return "SIM ${slot + 1}${name(c, slot)} emails (one per line)"
    }

    fun forward(c: Context, sender: String, body: String, time: Long, slot: Int) {
        fun list(key: String) = Mail.recipients(Forward.prefs(c).getString(key, "")!!).orEmpty()
        val first = list("to")
        val second = list("to2")
        // Unknown SIM: send to everyone rather than lose the message.
        val targets = when (slot) {
            0 -> first
            1 -> second
            else -> (first + second).distinct()
        }
        if (targets.isEmpty()) return Forward.log(c, "✗ $sender: no emails for this SIM, not sent")
        val tag = if (slot >= 0) "الشريحة ${slot + 1}${name(c, slot)}" else "الشريحة غير معروفة"
        for (to in targets) Forward.schedule(c, to, sender, "$body\n\n— $tag", time)
    }

    fun test(c: Context) {
        val slots = sims(c).map { it.simSlotIndex }.ifEmpty { listOf(0) }
        for (s in slots) forward(c, "Forwarder test", "Forwarder works ✓", System.currentTimeMillis(), s)
    }

    /** False if this message was already handled. */
    @Synchronized
    fun claim(c: Context, sender: String, body: String, times: List<Long>, window: Long): Boolean {
        val key = (sender + "\u0000" + body).hashCode().toString()
        val seen = Forward.prefs(c).getString("seen", "")!!.lines().filter { it.isNotEmpty() }
        val dup = seen.any { line ->
            val f = line.split(",")
            f[0] == key && times.any { abs(it - f[1].toLong()) <= window || abs(it - f[2].toLong()) <= window }
        }
        if (dup) return false
        val entry = "$key,${times.first()},${System.currentTimeMillis()}"
        Forward.prefs(c).edit().putString("seen", (listOf(entry) + seen).take(300).joinToString("\n")).commit()
        return true
    }

    /** Sends inbox messages the receiver missed (before first unlock, force stop, ...). */
    @Synchronized
    fun catchUp(c: Context) {
        val p = Forward.prefs(c)
        if (!p.getBoolean("enabled", false) || !has(c, Manifest.permission.READ_SMS)) return
        val now = System.currentTimeMillis()
        val since = p.getLong("since", 0)
        // First run after the update: never send old messages.
        if (since == 0L) return p.edit().putLong("since", now).apply()
        runCatching {
            c.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf("address", "body", "date", "date_sent", "sub_id"),
                "date > ?", arrayOf(maxOf(since, now - 3 * 86_400_000L).toString()), "date ASC"
            )?.use {
                while (it.moveToNext()) {
                    val sender = it.getString(0) ?: "Unknown"
                    val body = it.getString(1) ?: ""
                    val date = it.getLong(2)
                    val sent = it.getLong(3).takeIf { t -> t > 0 } ?: date
                    // Very new messages belong to the receiver.
                    if (now - date < 60_000 || !claim(c, sender, body, listOf(sent, date), 120_000)) continue
                    Forward.log(c, "Recovered a missed SMS")
                    forward(c, sender, body, sent, SubscriptionManager.getSlotIndex(it.getInt(4)))
                }
            }
        }.onFailure { Forward.log(c, "✗ Inbox check: ${it.message}") }
    }

    fun resume(c: Context) {
        val app = c.applicationContext
        schedulePeriodic(app)
        Thread { catchUp(app) }.start()
    }

    fun schedulePeriodic(c: Context) {
        val s = c.getSystemService(JobScheduler::class.java)
        if (s.getPendingJob(CATCH_JOB) != null) return
        s.schedule(
            JobInfo.Builder(CATCH_JOB, ComponentName(c, CatchJob::class.java))
                .setPeriodic(15 * 60_000L).setPersisted(true).build()
        )
    }

    fun alert(c: Context, reason: String?) {
        val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("fail", "Send failures", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        m.notify(
            1, Notification.Builder(c, "fail")
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("فشل إرسال رسالة، رح نعيد المحاولة")
                .setContentText(reason ?: "")
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
        )
    }

    fun clearAlert(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(1)

    fun confirmStop(a: Activity, stop: () -> Unit) {
        AlertDialog.Builder(a)
            .setMessage("متأكد بدك توقف التحويل؟")
            .setPositiveButton("نعم، وقّف") { _, _ -> stop() }
            .setNegativeButton("لا، خليه شغال", null)
            .show()
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        Extra.schedulePeriodic(app)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updater.notifyDone(app)
        val pending = goAsync()
        Thread { try { Extra.catchUp(app) } finally { pending.finish() } }.start()
    }
}

class CatchJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread { Extra.catchUp(app); jobFinished(params, false) }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
