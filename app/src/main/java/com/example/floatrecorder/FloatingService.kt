package com.example.floatrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import androidx.core.app.NotificationCompat

class FloatingService : Service() {
    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private var floatingView: View? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("float_recorder", MODE_PRIVATE)
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
        showFloatingWindow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STATE -> updateButton()
            ACTION_STOP -> stopSelf()
            else -> { /* initial start */ }
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Nút nổi",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, FloatingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 1, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Float Recorder")
            .setContentText("Nút nổi đang chạy")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "Tắt nút nổi", stopPending)
            .build()
    }

    private fun showFloatingWindow() {
        if (floatingView != null) return

        val view = LayoutInflater.from(this).inflate(R.layout.floating_window, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", 100)
            y = prefs.getInt("y", 300)
        }

        val toggle = view.findViewById<ImageButton>(R.id.toggle)
        val close = view.findViewById<ImageButton>(R.id.close)
        val grip = view.findViewById<View>(R.id.grip)

        toggle.setOnClickListener {
            if (RecordingState.isBusy) return@setOnClickListener
            if (RecordingState.isRecording) {
                RecordingState.isBusy = true
                val stop = Intent(this, RecordingService::class.java).apply {
                    action = RecordingService.ACTION_STOP
                }
                startService(stop)
            } else {
                RecordingState.isBusy = true
                val intent = Intent(this, ScreenCaptureActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(intent)
            }
        }

        close.setOnClickListener {
            if (RecordingState.isRecording || RecordingState.isBusy) {
                val stop = Intent(this, RecordingService::class.java).apply {
                    action = RecordingService.ACTION_STOP
                }
                startService(stop)
            }
            stopSelf()
        }

        var startX = 0
        var startY = 0
        var touchX = 0
        var touchY = 0
        grip.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX.toInt()
                    touchY = event.rawY.toInt()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX.toInt() - touchX)
                    params.y = startY + (event.rawY.toInt() - touchY)
                    windowManager.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    true
                }
                else -> false
            }
        }

        windowManager.addView(view, params)
        floatingView = view
        updateButton()
    }

    private fun updateButton() {
        val view = floatingView ?: return
        val toggle = view.findViewById<ImageButton>(R.id.toggle)
        if (RecordingState.isRecording) {
            toggle.setImageResource(R.drawable.ic_stop)
            toggle.setBackgroundResource(R.drawable.bg_button_active)
        } else {
            toggle.setImageResource(R.drawable.ic_record)
            toggle.setBackgroundResource(R.drawable.bg_button)
        }
    }

    override fun onDestroy() {
        floatingView?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
        }
        floatingView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "float_recorder_channel"
        const val NOTIF_ID = 1001
        const val ACTION_STATE = "com.example.floatrecorder.STATE"
        const val ACTION_STOP = "com.example.floatrecorder.STOP"
    }
}
