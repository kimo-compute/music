package com.minimalmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minimalmusic.app.data.ArtworkRepository
import com.minimalmusic.app.data.DownloadState
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import com.minimalmusic.app.playback.PlaybackUiState
import com.minimalmusic.app.ui.theme.Background
import com.minimalmusic.app.ui.theme.Divider
import com.minimalmusic.app.ui.theme.Error
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary
import com.minimalmusic.app.ui.theme.TextTertiary

@Composable
fun NowPlayingScreen(
    state: PlaybackUiState,
    track: Track,
    artworkRepository: ArtworkRepository,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    downloadState: DownloadState? = null,
    onDownload: ((Track) -> Unit)? = null,
) {
    var sliderValue by remember(track.id) { mutableFloatStateOf(state.positionMs.toFloat()) }
    var dragging by remember(track.id) { mutableStateOf(false) }
    val density = LocalDensity.current
    val closeThreshold = with(density) { 72.dp.toPx() }
    var dragOffset by remember(track.id) { mutableFloatStateOf(0f) }
    var downloadNotice by remember(track.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.positionMs, dragging) {
        if (!dragging) sliderValue = state.positionMs.toFloat()
    }
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val sliderMax = durationMs.coerceAtLeast(1L).toFloat()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = dragOffset }
                .background(Background)
                .pointerInput(track.id) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            val shouldClose = dragOffset >= closeThreshold
                            dragOffset = 0f
                            if (shouldClose) onClose()
                        },
                        onDragCancel = { dragOffset = 0f },
                        onVerticalDrag = { change, dragAmount ->
                            if (dragAmount > 0f || dragOffset > 0f) {
                                change.consume()
                                dragOffset = (dragOffset + dragAmount).coerceAtLeast(0f)
                            }
                        },
                    )
                }.systemBarsPadding()
                .padding(horizontal = 24.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = "Close player",
                    tint = TextSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            val canDownload = track.source == TrackSource.YOUTUBE && onDownload != null
            val downloadRunning = downloadState is DownloadState.Running
            CircularIconButton(
                icon = AppIcons.Download,
                contentDescription = "Download",
                onClick = {
                    if (canDownload) {
                        downloadNotice = null
                        onDownload?.invoke(track)
                    } else {
                        downloadNotice =
                            if (track.source == TrackSource.LOCAL) {
                                "This song is already in your local library."
                            } else {
                                "Downloads are not available for this track."
                            }
                    }
                },
                enabled = !downloadRunning,
                size = 40.dp,
                iconSize = 20.dp,
                background = Color.Transparent,
                tint =
                    when {
                        downloadState is DownloadState.Completed -> TextSecondary
                        canDownload -> TextPrimary
                        else -> TextSecondary
                    },
            )
        }
        val notice =
            when (downloadState) {
                is DownloadState.Running ->
                    downloadState.fraction?.let { "Downloading… ${(it * 100).toInt()}%" } ?: "Downloading…"

                DownloadState.Completed -> "Saved to downloads"
                is DownloadState.Failed -> downloadState.message
                null -> downloadNotice
            }
        if (notice != null) {
            Text(
                text = notice,
                color = if (downloadState is DownloadState.Failed) Error else TextTertiary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
            )
        }
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
        ) {
            val artworkSize = minOf(maxWidth, maxHeight * 0.50f)
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Artwork(
                    track = track,
                    artworkRepository = artworkRepository,
                    modifier = Modifier.size(artworkSize),
                    cornerRadius = 12.dp,
                    iconSize = 56.dp,
                )
                Spacer(Modifier.height(28.dp))
                Text(
                    text = track.title,
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 28.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = track.artistLabel,
                    color = TextSecondary,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.errorMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = state.errorMessage,
                        color = Error,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(20.dp))
                Slider(
                    value = sliderValue.coerceIn(0f, sliderMax),
                    onValueChange = { value ->
                        dragging = true
                        sliderValue = value
                    },
                    onValueChangeFinished = {
                        dragging = false
                        onSeek(sliderValue.toLong())
                    },
                    valueRange = 0f..sliderMax,
                    enabled = durationMs > 0L,
                    colors =
                        SliderDefaults.colors(
                            thumbColor = TextPrimary,
                            activeTrackColor = TextPrimary,
                            inactiveTrackColor = Divider,
                            disabledThumbColor = TextTertiary,
                            disabledActiveTrackColor = Divider,
                            disabledInactiveTrackColor = Divider,
                        ),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(32.dp),
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatTime(sliderValue.toLong()),
                        color = TextTertiary,
                        fontSize = 12.sp,
                    )
                    Text(
                        text = formatTime(durationMs),
                        color = TextTertiary,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TransportButton(
                        icon = AppIcons.Previous,
                        contentDescription = "Previous",
                        onClick = onPrevious,
                        enabled = true,
                    )
                    Spacer(Modifier.width(28.dp))
                    Box(
                        modifier =
                            Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(TextPrimary)
                                .clickable(onClick = onToggle),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isLoading || state.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = Background,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isPlaying) AppIcons.Pause else AppIcons.Play,
                                contentDescription = if (state.isPlaying) "Pause" else "Play",
                                tint = Background,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(28.dp))
                    TransportButton(
                        icon = AppIcons.Next,
                        contentDescription = "Next",
                        onClick = onNext,
                        enabled = state.hasNext || track.source == TrackSource.YOUTUBE,
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    Box(
        modifier =
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) TextPrimary else TextTertiary,
            modifier = Modifier.size(28.dp),
        )
    }
}
