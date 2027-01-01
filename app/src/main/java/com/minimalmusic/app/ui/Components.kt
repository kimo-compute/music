package com.minimalmusic.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minimalmusic.app.data.ArtworkRepository
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import com.minimalmusic.app.ui.theme.SurfaceElevated
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary
import com.minimalmusic.app.ui.theme.TextTertiary

@Composable
fun Artwork(
    track: Track?,
    artworkRepository: ArtworkRepository,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    iconSize: Dp = 18.dp,
) {
    val localUri = track?.takeIf { it.source == TrackSource.LOCAL }?.contentUri
    val networkUrl = track?.takeIf { it.source == TrackSource.YOUTUBE }?.artworkUrl
    val cacheKey =
        when {
            localUri != null -> "local:$localUri"
            !networkUrl.isNullOrBlank() -> "net:$networkUrl"
            else -> null
        }
    val bitmap by produceState<Bitmap?>(
        initialValue = artworkRepository.peek(cacheKey),
        key1 = cacheKey,
    ) {
        value = artworkRepository.peek(cacheKey)
        if (value == null && track != null && cacheKey != null) {
            value = artworkRepository.load(url = networkUrl, localUri = localUri)
        }
    }
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(SurfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = AppIcons.MusicNote,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
fun CircularIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    background: androidx.compose.ui.graphics.Color = SurfaceElevated,
    tint: androidx.compose.ui.graphics.Color = TextPrimary,
    enabled: Boolean = true,
) {
    Box(
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else TextTertiary,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = true,
) {
    val background = if (filled) SurfaceElevated else androidx.compose.ui.graphics.Color.Transparent
    val textColor = if (enabled) TextPrimary else TextTertiary
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(10.dp))
                .background(background)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(PaddingValues(horizontal = 16.dp, vertical = 10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun EmptyMessage(
    text: String,
    modifier: Modifier = Modifier,
    secondary: String? = null,
) {
    Box(
        modifier = modifier.padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = text,
                color = TextSecondary,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
            if (secondary != null) {
                Text(
                    text = secondary,
                    color = TextTertiary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

fun formatTime(milliseconds: Long): String {
    if (milliseconds <= 0L) return "0:00"
    val totalSeconds = milliseconds / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
