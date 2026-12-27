package com.richomeless.forwarder

import android.app.job.JobParameters
import android.app.job.JobService

class SendJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread {
            val x = params.extras
            val sender = x.getString("sender") ?: "Unknown"
            val p = Forward.prefs(app)
            val user = p.getString("user", "")!!
            val pass = p.getString("pass", "")!!
            val to = x.getString("to") ?: ""
            var retry = false
            if (user.isEmpty() || pass.isEmpty() || to.isEmpty()) {
                Forward.log(app, "✗ $sender: email settings are incomplete")
            } else try {
                Mail.send(user, pass, to, sender, x.getString("body") ?: "", x.getLong("time"))
                Forward.log(app, "✓ $sender → $to")
                Extra.clearAlert(app)
            } catch (e: Exception) {
                retry = true
                Extra.alert(app, e.message)
                Forward.log(app, "✗ $sender → $to: ${e.javaClass.simpleName}: ${e.message} (will retry)")
            }
            jobFinished(params, retry)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        Forward.log(applicationContext, "✗ Send interrupted by Android (will retry)")
        return true
    }
}
