package com.example.floatrecorder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private lateinit var startButton: Button
    private lateinit var optimizationResult: TextView

    private val notifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val overlayPermission = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { updateState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        statusText = findViewById(R.id.status)
        startButton = findViewById(R.id.start_button)
        optimizationResult = findViewById(R.id.optimization_result)

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        findViewById<Button>(R.id.auto_optimize_button).setOnClickListener {
            runAutoOptimize()
        }

        startButton.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermission.launch(intent)
            } else {
                startFloatingService()
            }
        }
    }

    private fun runAutoOptimize() {
        optimizationResult.text = "Đang phân tích khả năng thiết bị…"
        Thread {
            val report = runCatching { DeviceCapabilityAnalyzer(applicationContext).analyze() }
            runOnUiThread {
                report.onSuccess { result ->
                    val config = result.recommended
                    val codec = if (result.codecs.any {
                            it.mime == config.mime && it.hardwareAccelerated
                        }) "Hardware encoder detected" else "Encoder fallback must be validated"
                    optimizationResult.text = buildString {
                        append("Cấu hình đề xuất: ${config.resolutionLabel} • ${config.fps} FPS\n")
                        append("${config.codecLabel} • ${config.bitrate / 1_000_000} Mbps • $codec\n")
                        append("CPU: ${result.cpuCores} nhân • RAM trống: ${result.availableRamBytes / 1_000_000} MB\n")
                        append("Bộ nhớ trống: ${result.availableStorageBytes / 1_000_000_000} GB")
                        result.notes.forEach { append("\n• ").append(it) }
                        append("\n\nCấu hình khởi điểm; hiệu năng duy trì cần được xác minh khi quay thực tế.")
                    }
                }.onFailure {
                    optimizationResult.text = "Không thể phân tích thiết bị: ${it.localizedMessage ?: "lỗi không xác định"}"
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        updateState()
    }

    private fun updateState() {
        val canOverlay = Settings.canDrawOverlays(this)
        statusText.text = if (canOverlay) "Đã có quyền nút nổi" else "Chưa có quyền nút nổi"
        startButton.isEnabled = canOverlay
    }

    private fun startFloatingService() {
        val intent = Intent(this, FloatingService::class.java)
        ContextCompat.startForegroundService(this, intent)
        finish()
    }
}
