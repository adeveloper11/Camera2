package com.gt7pro.camera.mvi

enum class CaptureMode(val label: String) {
    NIGHT_VIDEO_4K60("Night 4K60"),
    ACTION_BURST_8K30("8K Action"),
    SUBSURFACE_AI("Sub-Surface"),
    CINEMATIC_PORTRAIT("Portrait 4K"),
    DIRECTORS_CUT("Director's Cut")
}

data class CameraUiState(
    val activeMode: CaptureMode = CaptureMode.DIRECTORS_CUT,
    val isRecording: Boolean = false,
    val isUnderwaterDetected: Boolean = false,
    val permissionsGranted: Boolean = false,
    val npuLatencyMs: Double = 0.0
)

sealed interface CameraIntent {
    data class SelectMode(val mode: CaptureMode) : CameraIntent
    data object ToggleRecording : CameraIntent
}
