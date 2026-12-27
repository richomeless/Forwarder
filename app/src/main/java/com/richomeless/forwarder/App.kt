package com.richomeless.forwarder

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            // commit, not apply: the process is about to die.
            Forward.prefs(this).edit().putString("crash", e.stackTraceToString().take(4000)).commit()
            next?.uncaughtException(thread, e)
        }
    }
}
