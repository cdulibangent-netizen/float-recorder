package com.example.floatrecorder

object RecordingState {
    @Volatile
    var isRecording: Boolean = false

    @Volatile
    var isBusy: Boolean = false
}
