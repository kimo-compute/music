package com.minimalmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minimalmusic.app.data.ArtworkRepository
import com.minimalmusic.app.playback.PlaybackUiState
import com.minimalmusic.app.ui.theme.Divider
import com.minimalmusic.app.ui.theme.Surface
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary

@Composable
fun MiniPlayer(
    state: PlaybackUiState,
    artworkRepository: ArtworkRepository,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    val track = state.currentTrack ?: return
    val density = LocalDensity.current
    val openThreshold = with(density) { 48.dp.toPx() }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val progress =
        if (state.durationMs > 0L) {
            (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = dragOffset }
                .background(Surface)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            val shouldOpen = dragOffset <= -openThreshold
                            dragOffset = 0f
                            if (shouldOpen) onOpen()
                        },
                        onDragCancel = { dragOffset = 0f },
                        onVerticalDrag = { change, dragAmount ->
                            if (dragAmount < 0f || dragOffset < 0f) {
                                change.consume()
                                dragOffset = (dragOffset + dragAmount).coerceAtMost(0f)
                            }
                        },
                    )
                }.clickable(onClick = onOpen),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(1.5.dp)
                    .background(Divider),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(progress)
                        .height(1.5.dp)
                        .background(TextPrimary),
            )
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                track = track,
                artworkRepository = artworkRepository,
                modifier = Modifier.size(44.dp),
                cornerRadius = 6.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistLabel,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                if (state.isLoading || state.isBuffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = TextSecondary,
                        strokeWidth = 1.5.dp,
                    )
                } else {
                    Icon(
                        imageVector = if (state.isPlaying) AppIcons.Pause else AppIcons.Play,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = TextPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Box(
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onNext),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Next,
                    contentDescription = "Next",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
