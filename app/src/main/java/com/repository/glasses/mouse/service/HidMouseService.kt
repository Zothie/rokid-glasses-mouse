package com.repository.glasses.mouse.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.repository.glasses.mouse.hid.BluetoothHidMouse
import com.repository.glasses.mouse.input.HeadTracker

class HidMouseService : Service(), BluetoothHidMouse.Listener, HeadTracker.Listener {

    companion object {
        private const val TAG = "GlassesMouse"
        private const val CHANNEL_ID = "glasses_mouse"
        private const val NOTIFICATION_ID = 1
        private const val BATCH_INTERVAL_MS = 32L // ~30fps

        const val ACTION_STATUS = "com.repository.glasses.mouse.STATUS"
        const val EXTRA_CONNECTED = "connected"
        const val EXTRA_DEVICE_NAME = "device_name"
        const val EXTRA_REGISTERED = "registered"
        const val EXTRA_TRACKING = "tracking"

        // Rokid OS broadcasts for DPAD long press
        private const val ACTION_LONG_PRESS = "com.android.action.ACTION_SPRITE_BUTTON_LONG_PRESS"
        private const val ACTION_AI_START = "com.android.action.ACTION_AI_START"
        private const val ACTION_BUTTON_UP = "com.android.action.ACTION_SPRITE_BUTTON_UP"
    }

    inner class LocalBinder : Binder() {
        val service: HidMouseService get() = this@HidMouseService
    }

    private val binder = LocalBinder()
    lateinit var btMouse: BluetoothHidMouse
        private set
    lateinit var headTracker: HeadTracker
        private set
    private val mainHandler = Handler(Looper.getMainLooper())

    // Batched mouse accumulation (from phone app pattern)
    private var pendingDx = 0f
    private var pendingDy = 0f
    private var pendingScroll = 0
    private var pendingButtons = 0
    private var mouseDirty = false
    var isTracking = false
        private set

    // Stats
    private var rawEventCount = 0
    private var flushCount = 0
    private var lastStatsTime = System.currentTimeMillis()

    private val flushRunnable = Runnable { flushMouseBatch() }

    // Intercept Rokid OS long-press broadcast (priority 1000 beats listener's 999)
    // Physical DPAD long press fires ACTION_AI_START, NOT onKeyDown/onKeyUp
    private val longPressReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.d(TAG, "Rokid broadcast intercepted: ${intent.action}")
            abortBroadcast()
            if (intent.action == ACTION_AI_START) {
                mainHandler.post { toggleTracking() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID, "Glasses Mouse", NotificationManager.IMPORTANCE_MIN
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Glasses Mouse")
            .setContentText("HID mouse active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        startForeground(NOTIFICATION_ID, notification)

        btMouse = BluetoothHidMouse(this)
        btMouse.listener = this
        btMouse.init()

        headTracker = HeadTracker(this)
        headTracker.listener = this

        // Suppress Rokid long-press broadcast (priority 1000 > listener's 999)
        val filter = IntentFilter().apply {
            addAction(ACTION_LONG_PRESS)
            addAction(ACTION_AI_START)
            addAction(ACTION_BUTTON_UP)
            priority = 1000
        }
        registerReceiver(longPressReceiver, filter)

        Log.i(TAG, "HidMouseService started")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        unregisterReceiver(longPressReceiver)
        if (isTracking) headTracker.stop()
        mainHandler.removeCallbacks(flushRunnable)
        btMouse.destroy()
        Log.i(TAG, "HidMouseService stopped")
        super.onDestroy()
    }

    // -- BluetoothHidMouse.Listener --

    override fun onRegistered(success: Boolean) {
        Log.i(TAG, "HID registered=$success")
        broadcastStatus()
    }

    override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
        broadcastStatus()
    }

    // -- HeadTracker.Listener --

    override fun onHeadMove(dx: Float, dy: Float) {
        if (!isTracking) return
        accumulateMove(dx, dy)
    }

    // -- Mouse movement accumulation --

    fun accumulateMove(dx: Float, dy: Float) {
        pendingDx += dx
        pendingDy += dy
        rawEventCount++
        scheduleFlush()
    }

    fun accumulateScroll(delta: Int) {
        pendingScroll += delta
        rawEventCount++
        scheduleFlush()
    }

    fun sendClick(button: Int) {
        // Flush pending movement with old button state first
        if (mouseDirty) {
            mainHandler.removeCallbacks(flushRunnable)
            flushMouseBatch()
        }
        // Press
        btMouse.sendMouseReport(button, 0, 0, 0)
        // Release after 50ms
        mainHandler.postDelayed({
            btMouse.sendMouseReport(0, 0, 0, 0)
        }, 50)
        Log.d(TAG, "Click button=$button")
    }

    private fun scheduleFlush() {
        if (!mouseDirty) {
            mouseDirty = true
            mainHandler.postDelayed(flushRunnable, BATCH_INTERVAL_MS)
        }
    }

    private fun flushMouseBatch() {
        if (!mouseDirty) return
        val dx = pendingDx.toInt()
        val dy = pendingDy.toInt()
        val scroll = pendingScroll
        // Carry float remainder
        pendingDx -= dx.toFloat()
        pendingDy -= dy.toFloat()
        pendingScroll = 0
        mouseDirty = false

        if (dx == 0 && dy == 0 && scroll == 0) return

        btMouse.sendMouseReport(pendingButtons, dx, dy, scroll)
        flushCount++

        // Stats every 2 seconds
        val now = System.currentTimeMillis()
        if (now - lastStatsTime >= 2000) {
            val elapsed = (now - lastStatsTime) / 1000.0
            Log.i(TAG, "[mouse] $rawEventCount raw -> $flushCount flush in ${String.format("%.1f", elapsed)}s (${String.format("%.1f", flushCount / elapsed)} flush/s)")
            rawEventCount = 0
            flushCount = 0
            lastStatsTime = now
        }
    }

    fun toggleTracking() {
        isTracking = !isTracking
        if (isTracking) {
            headTracker.start()
        } else {
            headTracker.stop()
            mainHandler.removeCallbacks(flushRunnable)
            pendingDx = 0f; pendingDy = 0f; pendingScroll = 0; mouseDirty = false
        }
        Log.i(TAG, "Tracking ${if (isTracking) "ON" else "OFF"}")
        broadcastStatus()
    }

    private fun broadcastStatus() {
        sendBroadcast(Intent(ACTION_STATUS).apply {
            putExtra(EXTRA_CONNECTED, btMouse.isConnected)
            putExtra(EXTRA_DEVICE_NAME, btMouse.deviceName ?: "")
            putExtra(EXTRA_REGISTERED, true)
            putExtra(EXTRA_TRACKING, isTracking)
            setPackage(packageName)
        })
    }
}
