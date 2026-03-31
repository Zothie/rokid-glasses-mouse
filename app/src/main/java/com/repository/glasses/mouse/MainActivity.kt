package com.repository.glasses.mouse

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.repository.glasses.mouse.input.DpadInputHandler
import com.repository.glasses.mouse.service.HidMouseService
import com.repository.glasses.mouse.ui.Lum

class MainActivity : AppCompatActivity(), DpadInputHandler.Listener {

    companion object {
        private const val TAG = "GlassesMouse"
        private const val PERMISSION_REQUEST = 100
        private const val SCROLL_DELTA = 3
    }

    private var service: HidMouseService? = null
    private var bound = false
    private val dpadHandler = DpadInputHandler()

    private lateinit var connectionText: TextView
    private lateinit var controlsText: TextView

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as HidMouseService.LocalBinder).service
            bound = true
            Log.i(TAG, "Bound to HidMouseService")
            updateUI()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            bound = false
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == HidMouseService.ACTION_STATUS) {
                val tracking = intent.getBooleanExtra(HidMouseService.EXTRA_TRACKING, false)
                dpadHandler.trackingEnabled = tracking
                updateUI()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Lum.VOID)
            setPadding(24, 24, 24, 24)
            isFocusable = true
            isFocusableInTouchMode = true
            gravity = Gravity.BOTTOM
        }

        // Spacer to push everything to bottom
        val spacer = View(this).apply {
            setBackgroundColor(Lum.VOID)
        }
        root.addView(spacer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        // Connectivity status -- only visible when disconnected, centered
        connectionText = TextView(this).apply {
            text = "Disconnected"
            setTextColor(Lum.DIM)
            textSize = 12f
            setBackgroundColor(Lum.VOID)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(connectionText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })

        // Controls line -- icons: tap=click, double-tap=right-click, swipe=scroll
        // When not tracking: "Long-tap to start / pause tracking"
        controlsText = TextView(this).apply {
            text = "Long-tap to start / pause tracking"
            setTextColor(Lum.DIM)
            textSize = 12f
            setBackgroundColor(Lum.VOID)
            gravity = Gravity.CENTER
        }
        root.addView(controlsText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)

        window.addFlags(
            android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        root.requestFocus()
        dpadHandler.listener = this
        requestPermissions()
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(
            statusReceiver,
            IntentFilter(HidMouseService.ACTION_STATUS),
            RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        unregisterReceiver(statusReceiver)
        super.onStop()
    }

    override fun onDestroy() {
        dpadHandler.reset()
        if (bound) {
            unbindService(serviceConnection)
            bound = false
        }
        super.onDestroy()
    }

    private fun requestPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        perms.add(Manifest.permission.ACCESS_FINE_LOCATION)

        val needed = perms.filter {
            ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERMISSION_REQUEST)
        } else {
            startMouseService()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST) {
            startMouseService()
        }
    }

    private fun startMouseService() {
        val intent = Intent(this, HidMouseService::class.java)
        startForegroundService(intent)
        bindService(intent, serviceConnection, BIND_AUTO_CREATE)
    }

    private fun updateUI() {
        val svc = service ?: return
        val connected = svc.btMouse.isConnected
        val tracking = svc.isTracking

        // Connection status: only show when disconnected
        if (connected) {
            connectionText.visibility = View.GONE
        } else {
            connectionText.visibility = View.VISIBLE
            connectionText.text = "Disconnected"
        }

        // Controls: icons when tracking, hint when not
        if (tracking) {
            // U+261D = pointer, U+2195 = vertical double arrow
            controlsText.text = "\u261D LMB    \u261D\u261D RMB    \u2195 Scroll"
            controlsText.setTextColor(Lum.MID)
        } else {
            controlsText.text = "Long-tap to start / pause tracking"
            controlsText.setTextColor(Lum.DIM)
        }
    }

    // -- Key handling -> DpadInputHandler --

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        Log.d(TAG, "onKeyDown: keyCode=$keyCode action=${event?.action} repeat=${event?.repeatCount}")
        if (dpadHandler.onKeyDown(keyCode, event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        Log.d(TAG, "onKeyUp: keyCode=$keyCode")
        if (dpadHandler.onKeyUp(keyCode, event)) return true
        return super.onKeyUp(keyCode, event)
    }

    // -- DpadInputHandler.Listener --

    override fun onLeftClick() {
        Log.i(TAG, "Left click")
        service?.sendClick(0x01)
    }

    override fun onRightClick() {
        Log.i(TAG, "Right click")
        service?.sendClick(0x02)
    }

    override fun onToggleTracking() {
        service?.toggleTracking()
    }

    override fun onScrollUp() {
        service?.accumulateScroll(SCROLL_DELTA)
    }

    override fun onScrollDown() {
        service?.accumulateScroll(-SCROLL_DELTA)
    }

    override fun onScrollLeft() {
        service?.accumulateScroll(SCROLL_DELTA)
    }

    override fun onScrollRight() {
        service?.accumulateScroll(-SCROLL_DELTA)
    }
}
