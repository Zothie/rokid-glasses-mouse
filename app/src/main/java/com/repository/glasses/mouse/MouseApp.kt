package com.repository.glasses.mouse

import android.app.Application
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MouseApp : Application() {
    companion object {
        private const val TAG = "GlassesMouse"
    }

    override fun onCreate() {
        super.onCreate()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val ts = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
                val file = File(filesDir, "crash-$ts.log")
                PrintWriter(file).use { pw ->
                    pw.println("Thread: ${thread.name}")
                    throwable.printStackTrace(pw)
                }
            } catch (_: Exception) {}
            Log.e(TAG, "FATAL: ${throwable.message}", throwable)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
        Log.i(TAG, "MouseApp initialized")
    }
}
