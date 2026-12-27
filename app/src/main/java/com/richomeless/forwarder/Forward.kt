package com.richomeless.forwarder

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings, activity log and the send queue (the system JobScheduler). */
object Forward {
    fun prefs(c: Context) = c.getSharedPreferences("forwarder", Context.MODE_PRIVATE)

    @Synchronized
    fun log(c: Context, line: String) {
        val now = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        val old = prefs(c).getString("log", "")!!.lines().filter { it.isNotEmpty() }
        val entry = "$now  ${line.replace('\n', ' ')}"
        prefs(c).edit().putString("log", (listOf(entry) + old).take(100).joinToString("\n")).apply()
    }

    /** One job per recipient: each gets its own email, and a retry never resends to the others. */
    fun enqueue(c: Context, sender: String, body: String, time: Long) {
        val list = Mail.recipients(prefs(c).getString("to", "")!!)
        if (list.isNullOrEmpty()) return log(c, "✗ $sender: no recipients")
        for (to in list) schedule(c, to, sender, body, time)
    }

    // shortcut: Android allows about 150 pending jobs per app; store a queue if long offline bursts matter.
    @Synchronized
    private fun schedule(c: Context, to: String, sender: String, body: String, time: Long) {
        val id = prefs(c).getInt("nextId", 1)
        prefs(c).edit().putInt("nextId", id + 1).commit()
        val extras = PersistableBundle().apply {
            putString("to", to)
            putString("sender", sender)
            putString("body", body)
            putLong("time", time)
        }
        fun job(expedited: Boolean) = JobInfo.Builder(id, ComponentName(c, SendJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setExtras(extras)
            .setExpedited(expedited)
            .build()
        val scheduler = c.getSystemService(JobScheduler::class.java)
        // Expedited runs right away, but has a quota: fall back to a normal job.
        if (scheduler.schedule(job(true)) != JobScheduler.RESULT_SUCCESS &&
            scheduler.schedule(job(false)) != JobScheduler.RESULT_SUCCESS
        ) log(c, "✗ Could not queue message from $sender")
    }
}
