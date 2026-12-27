package com.richomeless.forwarder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

enum class Stage { IDLE, CHECKING, AVAILABLE, DOWNLOADING, INSTALLING, CURRENT, ERROR }

/** Checks GitHub Releases; downloading is left to the browser. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/richomeless/Forwarder/releases/latest"
    private val main = Handler(Looper.getMainLooper())
    private var stage = Stage.IDLE
    private var text = "Check for updates"
    private var page = ""
    private var button: UpdateButton? = null

    fun attach(b: UpdateButton) {
        button = b
        b.show(stage, text, 0f)
    }

    private fun set(s: Stage, t: String) {
        main.post {
            stage = s
            text = t
            button?.show(s, t, 0f)
            if (s == Stage.CURRENT) main.postDelayed({
                if (stage == Stage.CURRENT) set(Stage.IDLE, "Check for updates")
            }, 4000)
        }
    }

    fun tap(c: Context) {
        when (stage) {
            Stage.CHECKING -> Unit
            Stage.AVAILABLE -> {
                runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
            }
            else -> check(c.applicationContext)
        }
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
                val conn = URL(LATEST).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "Forwarder")
                conn.connectTimeout = 15_000
                conn.readTimeout = 15_000
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name")
                val current = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
                // Long enough to see the animation.
                Thread.sleep(maxOf(0L, 900 - (System.currentTimeMillis() - start)))
                if (newer(latest, current)) {
                    page = json.getString("html_url")
                    set(Stage.AVAILABLE, "Get $latest")
                } else set(Stage.CURRENT, "Up to date  v$current")
            } catch (e: Exception) {
                Forward.log(c, "✗ Update check: ${e.message}")
                set(Stage.ERROR, "Check failed, tap to retry")
            }
        }.start()
    }
}
