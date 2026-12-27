package com.richomeless.forwarder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

enum class Stage { IDLE, CHECKING, AVAILABLE, DOWNLOADING, INSTALLING, CURRENT, ERROR }

/** In-app updates from GitHub Releases, installed by Android's own installer. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/richomeless/Forwarder/releases/latest"
    private val main = Handler(Looper.getMainLooper())
    private var stage = Stage.IDLE
    private var text = "Check for updates"
    private var progress = 0f
    private var tag = ""
    private var apk: String? = null
    private var button: UpdateButton? = null

    fun attach(b: UpdateButton) {
        button = b
        b.show(stage, text, progress)
    }

    fun set(s: Stage, t: String, p: Float = 0f) {
        main.post {
            stage = s
            text = t
            progress = p
            button?.show(s, t, p)
            if (s == Stage.CURRENT) main.postDelayed({
                if (stage == Stage.CURRENT) set(Stage.IDLE, "Check for updates")
            }, 4000)
        }
    }

    fun tap(c: Context) {
        when (stage) {
            Stage.CHECKING, Stage.DOWNLOADING, Stage.INSTALLING -> return
            else -> if (apk == null) check(c.applicationContext) else install(c)
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        setRequestProperty("User-Agent", "Forwarder")
        connectTimeout = 15_000
        readTimeout = 30_000
        if (responseCode != 200) throw IllegalStateException("HTTP $responseCode")
    }

    private fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun check(c: Context) {
        set(Stage.CHECKING, "Checking…")
        Thread {
            val start = System.currentTimeMillis()
            try {
                val json = JSONObject(open(LATEST).inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name")
                val assets = json.getJSONArray("assets")
                val url = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .first { it.getString("name").endsWith(".apk") }.getString("browser_download_url")
                val current = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
                // Long enough to see the animation.
                Thread.sleep(maxOf(0L, 900 - (System.currentTimeMillis() - start)))
                if (newer(latest, current)) {
                    tag = latest
                    apk = url
                    set(Stage.AVAILABLE, "Update to $latest")
                } else set(Stage.CURRENT, "Up to date  v$current")
            } catch (e: Exception) {
                Forward.log(c, "✗ Update check: ${e.message}")
                set(Stage.ERROR, "Check failed, tap to retry")
            }
        }.start()
    }

    private fun install(c: Context) {
        val url = apk ?: return
        val app = c.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) {
            set(Stage.AVAILABLE, "Allow installs, then tap again")
            c.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
            )
            return
        }
        set(Stage.DOWNLOADING, "Downloading…")
        Thread {
            try {
                val file = File(app.cacheDir, "update.apk")
                val conn = open(url)
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        var done = 0L
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            if (pct != last) {
                                last = pct
                                set(Stage.DOWNLOADING, "Downloading… $pct%", pct / 100f)
                            }
                        }
                    }
                }
                set(Stage.INSTALLING, "Installing…")
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("app", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    Forward.prefs(app).edit().putBoolean("updating", true).commit()
                    val result = PendingIntent.getBroadcast(
                        app, id, Intent(app, InstallReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    )
                    session.commit(result.intentSender)
                }
            } catch (e: Exception) {
                fail(app, e.message)
            }
        }.start()
    }

    fun fail(c: Context, reason: String?) {
        Forward.prefs(c).edit().putBoolean("updating", false).apply()
        Forward.log(c, "✗ Update: $reason")
        set(Stage.ERROR, "Update failed, tap to retry")
    }

    fun notifyDone(c: Context) {
        if (!Forward.prefs(c).getBoolean("updating", false)) return
        Forward.prefs(c).edit().putBoolean("updating", false).apply()
        val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        m.notify(
            2, Notification.Builder(c, "update")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("تم التحديث ✓")
                .setContentText("اكبس للفتح")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Updater.fail(context, it.message) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Updater.fail(context, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
