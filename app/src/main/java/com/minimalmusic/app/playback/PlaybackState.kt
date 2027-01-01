package com.minimalmusic.app.playback

import com.minimalmusic.app.model.Track

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val errorMessage: String? = null,
)

internal enum class PlaybackMode {
    NONE,
    YOUTUBE,
    LOCAL,
}
