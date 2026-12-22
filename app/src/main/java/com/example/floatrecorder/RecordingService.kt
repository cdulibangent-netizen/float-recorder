package com.example.floatrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    private var outputUri: Uri? = null
    private var isRecording = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startRecording(intent)
            ACTION_STOP -> stopRecording()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startRecording(intent: Intent) {
        if (isRecording) return

        startForeground(
            NOTIF_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        )

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }

        if (data == null) {
            failStart("Không nhận được dữ liệu quyền quay")
            return
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = try {
            mpm.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            failStart("Không lấy được quyền quay: ${e.message}")
            return
        }

        val projection = mediaProjection ?: run {
            failStart("MediaProjection rỗng")
            return
        }

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (isRecording) stopRecording()
            }
        }, Handler(Looper.getMainLooper()))

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val realMetrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(realMetrics)

        var w = realMetrics.widthPixels
        var h = realMetrics.heightPixels
        val maxDim = 1920
        if (w > maxDim || h > maxDim) {
            val scale = maxDim.toFloat() / maxOf(w, h)
            w = (w * scale).toInt()
            h = (h * scale).toInt()
        }
        w = w and 0xFFFFFFFE.toInt()
        h = h and 0xFFFFFFFE.toInt()
        val dpi = realMetrics.densityDpi

        val bitrate = calculateBitrate(w, h)
        val fps = 30

        val recorder = if (Build.VERSION.SDK_INT >= 31) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        mediaRecorder = recorder

        try {
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoSize(w, h)
            recorder.setVideoFrameRate(fps)
            recorder.setVideoEncodingBitRate(bitrate)

            val timestamp = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(Date())
            val fileName = "Man-hinh-$timestamp.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FloatRecorder")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("Không tạo được tệp video")
            outputUri = uri
            resolver.openFileDescriptor(uri, "w")!!.use { pfd ->
                recorder.setOutputFile(pfd.fileDescriptor)
            }

            recorder.prepare()
        } catch (e: Exception) {
            failStart("Không chuẩn bị được bộ ghi: ${e.message}")
            return
        }

        try {
            val surface = recorder.surface
            virtualDisplay = projection.createVirtualDisplay(
                "FloatRecorder",
                w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface, null, null
            )
            recorder.start()
            isRecording = true
            RecordingState.isRecording = true
            RecordingState.isBusy = false
            notifyFloating()
        } catch (e: Exception) {
            failStart("Không bắt đầu được ghi: ${e.message}")
        }
    }

    private fun failStart(message: String) {
        RecordingState.isRecording = false
        RecordingState.isBusy = false
        cleanup()
        outputUri?.let { runCatching { contentResolver.delete(it, null, null) } }
        outputUri = null
        notifyError(message)
        notifyFloating()
        stopSelf()
    }

    private fun calculateBitrate(w: Int, h: Int): Int {
        val pixels = w.toLong() * h
        val base = (pixels * 30 * 0.1).toLong()
        return base.toInt().coerceIn(2_000_000, 15_000_000)
    }

    private fun stopRecording() {
        if (!isRecording) {
            RecordingState.isBusy = false
            notifyFloating()
            stopSelf()
            return
        }
        isRecording = false
        RecordingState.isRecording = false
        RecordingState.isBusy = false

        var success = false
        try {
            mediaRecorder?.stop()
            success = true
        } catch (_: Exception) { }

        cleanup()

        outputUri?.let { uri ->
            if (success) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, values, null, null)
                val name = queryDisplayName(uri) ?: "video.mp4"
                notifySaved(name)
            } else {
                runCatching { contentResolver.delete(uri, null, null) }
                notifyError("Ghi thất bại, đã xóa tệp")
            }
        }
        outputUri = null
        notifyFloating()
        stopSelf()
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(
            uri,
            arrayOf(MediaStore.Video.Media.DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0)
        }
        return null
    }

    private fun cleanup() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
    }

    private fun notifyFloating() {
        val intent = Intent(this, FloatingService::class.java).apply {
            action = FloatingService.ACTION_STATE
        }
        startService(intent)
    }

    private fun notifySaved(name: String) {
        val nm = getSystemService(NotificationManager::class.java)
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Đã lưu video")
            .setContentText("$name trong Movies/FloatRecorder")
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        nm.notify(SAVED_NOTIF_ID, notif)
    }

    private fun notifyError(message: String) {
        val nm = getSystemService(NotificationManager::class.java)
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Lỗi ghi màn hình")
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .build()
        nm.notify(SAVED_NOTIF_ID, notif)
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Đang quay màn hình",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Float Recorder")
            .setContentText("Đang quay màn hình")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .addAction(0, "Dừng", stopPending)
            .build()
    }

    override fun onDestroy() {
        if (isRecording) stopRecording()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "recording_channel"
        const val NOTIF_ID = 1002
        const val SAVED_NOTIF_ID = 1003
        const val ACTION_START = "com.example.floatrecorder.RECORD_START"
        const val ACTION_STOP = "com.example.floatrecorder.RECORD_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "result_data"
    }
}
