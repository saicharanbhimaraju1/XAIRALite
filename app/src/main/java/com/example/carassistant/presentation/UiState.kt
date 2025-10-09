package com.example.carassistant.presentation


sealed class RecordingState {
    object Idle : RecordingState()
    object Recording : RecordingState()
    object Processing : RecordingState()
    object Playing : RecordingState()
}

data class MainScreenUiState(
    val recordingState: RecordingState = RecordingState.Idle,
    val currentGif: String = "hi",
    val buttonText: String = "Start Listening",
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)