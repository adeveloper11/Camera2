package com.gt7pro.camera.mvi

import android.app.Application
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gt7pro.camera.core.camera.DualCameraSessionManager
import com.gt7pro.camera.core.camera.SubmersionSensorMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CameraViewModel @Inject constructor(
    application: Application
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val sessionManager = DualCameraSessionManager(application)
    private val submersionMonitor = SubmersionSensorMonitor(application)

    init {
        viewModelScope.launch {
            submersionMonitor.isSubmergedFlow().collect { submerged ->
                _uiState.update { state ->
                    state.copy(
                        isUnderwaterDetected = submerged,
                        activeMode = if (submerged) CaptureMode.SUBSURFACE_AI else state.activeMode
                    )
                }
            }
        }
    }

    fun onPermissionsGranted() {
        _uiState.update { it.copy(permissionsGranted = true) }
    }

    fun onPreviewSurfaceReady(surface: Surface) {
        if (!_uiState.value.permissionsGranted) return
        viewModelScope.launch {
            runCatching {
                sessionManager.startConcurrentSession(mainNativeSurface = surface)
            }
        }
    }

    fun onIntent(intent: CameraIntent) {
        when (intent) {
            is CameraIntent.SelectMode -> _uiState.update { it.copy(activeMode = intent.mode) }
            CameraIntent.ToggleRecording -> _uiState.update { it.copy(isRecording = !it.isRecording) }
        }
    }

    override fun onCleared() {
        sessionManager.close()
        super.onCleared()
    }
}
