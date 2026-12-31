package com.minimalmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minimalmusic.app.data.ArtworkRepository
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.ui.theme.Divider
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary
import com.minimalmusic.app.ui.theme.TextTertiary

@Composable
fun SongRow(
    track: Track,
    artworkRepository: ArtworkRepository,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showDivider: Boolean = true,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick)
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                track = track,
                artworkRepository = artworkRepository,
                modifier = Modifier.size(40.dp),
                cornerRadius = 5.dp,
                iconSize = 16.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.artistLabel,
                    color = TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (track.durationMs > 0L) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = formatTime(track.durationMs),
                    color = TextTertiary,
                    fontSize = 12.sp,
                )
            }
        }
        if (showDivider) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 72.dp, end = 20.dp)
                        .height(0.5.dp)
                        .background(Divider),
            )
        }
    }
}
