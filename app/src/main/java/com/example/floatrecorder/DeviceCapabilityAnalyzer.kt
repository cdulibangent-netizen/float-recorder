package com.example.floatrecorder

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.view.WindowManager
import java.io.File

/**
 * Conservative capability probe. It only reports capabilities exposed by public Android APIs;
 * it does not guess GPU throughput or promise a sustained frame rate.
 */
class DeviceCapabilityAnalyzer(private val context: Context) {
    data class CodecSupport(
        val mime: String,
        val name: String,
        val hardwareAccelerated: Boolean,
        val maxInstances: Int
    )

    data class Report(
        val cpuCores: Int,
        val availableRamBytes: Long,
        val availableStorageBytes: Long,
        val displayWidth: Int,
        val displayHeight: Int,
        val thermalStatus: Int?,
        val codecs: List<CodecSupport>,
        val recommended: RecorderConfig,
        val notes: List<String>
    )

    fun analyze(): Report {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val storage = StatFs(context.filesDir.absolutePath).availableBytes
        val (displayWidth, displayHeight) = displaySize()
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            power.currentThermalStatus
        } else null

        val codecs = findEncoders()
        val notes = mutableListOf<String>()
        if (thermal != null && thermal >= PowerManager.THERMAL_STATUS_SEVERE) {
            notes += "Thiết bị đang nóng; ưu tiên cấu hình nhẹ."
        }
        if (memory.availMem < 1_000_000_000L) notes += "RAM khả dụng thấp; ưu tiên 720p/30."
        if (storage < 1_000_000_000L) notes += "Dung lượng trống thấp; hãy giải phóng bộ nhớ trước khi quay."
        if (codecs.none { it.mime == "video/avc" && it.hardwareAccelerated }) {
            notes += "Không phát hiện encoder AVC phần cứng qua API; cần kiểm tra encoder tương thích."
        }

        val recommended = chooseStableConfig(
            displayWidth, displayHeight, memory.availMem, storage, thermal, codecs
        )
        return Report(
            Runtime.getRuntime().availableProcessors(),
            memory.availMem,
            storage,
            displayWidth,
            displayHeight,
            thermal,
            codecs,
            recommended,
            notes
        )
    }

    private fun findEncoders(): List<CodecSupport> {
        val result = mutableListOf<CodecSupport>()
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in codecList.codecInfos) {
            if (!info.isEncoder) continue
            for (mime in info.supportedTypes) {
                if (mime.equals("video/avc", true) || mime.equals("video/hevc", true)) {
                    val hardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isHardwareAccelerated
                    } else {
                        !info.name.startsWith("OMX.google.", true) &&
                            !info.name.startsWith("c2.android.", true)
                    }
                    val maxInstances = runCatching {
                        info.getCapabilitiesForType(mime).maxSupportedInstances
                    }.getOrDefault(1)
                    result += CodecSupport(mime.lowercase(), info.name, hardware, maxInstances)
                }
            }
        }
        return result.distinctBy { "${it.name}:${it.mime}" }
    }

    private fun chooseStableConfig(
        width: Int,
        height: Int,
        availableRam: Long,
        availableStorage: Long,
        thermalStatus: Int?,
        codecs: List<CodecSupport>
    ): RecorderConfig {
        val hardwareAvc = codecs.any { it.mime == "video/avc" && it.hardwareAccelerated }
        val hardwareHevc = codecs.any { it.mime == "video/hevc" && it.hardwareAccelerated }
        val mime = if (hardwareHevc) "video/hevc" else "video/avc"
        val encoderAvailable = if (mime == "video/hevc") hardwareHevc else hardwareAvc

        val constrained = availableRam < 1_000_000_000L ||
            availableStorage < 1_000_000_000L ||
            (thermalStatus != null && thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
        val candidates = if (constrained) listOf(720, 480) else listOf(1080, 720, 480)
        val maxShortSide = minOf(width, height)
        val chosenShortSide = candidates.firstOrNull { it <= maxShortSide } ?: 480
        val scale = chosenShortSide.toFloat() / maxShortSide.coerceAtLeast(1)
        val outWidth = even((width * scale).toInt())
        val outHeight = even((height * scale).toInt())
        val fps = 30
        val bitrate = when (chosenShortSide) {
            1080 -> 8_000_000
            720 -> 5_000_000
            else -> 2_500_000
        }
        return RecorderConfig(
            width = outWidth,
            height = outHeight,
            fps = fps,
            bitrate = bitrate,
            mime = if (encoderAvailable) mime else "video/avc",
            hardwareEncoderPreferred = true
        )
    }

    private fun displaySize(): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = context.resources.displayMetrics
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            even(bounds.width()) to even(bounds.height())
        } else {
            @Suppress("DEPRECATION")
            val display = wm.defaultDisplay
            @Suppress("DEPRECATION")
            val size = android.graphics.Point().also { display.getRealSize(it) }
            even(size.x) to even(size.y)
        }
    }

    private fun even(value: Int) = value.coerceAtLeast(2) and -2
}
