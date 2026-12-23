package com.example.floatrecorder

data class RecorderConfig(
    val width: Int,
    val height: Int,
    val fps: Int = 30,
    val bitrate: Int,
    val mime: String = "video/avc",
    val hardwareEncoderPreferred: Boolean = true
) {
    val resolutionLabel: String
        get() = "${width}×${height}"

    val codecLabel: String
        get() = if (mime == "video/hevc") "H.265 / HEVC" else "H.264 / AVC"
}
