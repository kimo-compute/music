package com.minimalmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.minimalmusic.app.data.AppSettings
import com.minimalmusic.app.data.ArtworkRepository
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.ui.theme.Error
import com.minimalmusic.app.ui.theme.SurfaceElevated
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary
import com.minimalmusic.app.ui.theme.TextTertiary

@Composable
fun LocalMusicPage(
    settings: AppSettings,
    tracks: List<Track>,
    scanState: LocalScanState,
    artworkRepository: ArtworkRepository,
    onSelectFolder: () -> Unit,
    onScan: () -> Unit,
    onPlay: (Track) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when {
            settings.localFolderUri == null -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = AppIcons.Folder,
                        contentDescription = null,
                        tint = TextTertiary,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "No music folder selected",
                        color = TextSecondary,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Choose a folder to index your music.",
                        color = TextTertiary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(20.dp))
                    PillButton(
                        text = "Select Folder",
                        onClick = onSelectFolder,
                    )
                }
            }

            scanState.permissionRevoked -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Folder access was revoked",
                        color = TextSecondary,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Select the folder again to continue.",
                        color = TextTertiary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(20.dp))
                    PillButton(
                        text = "Select Folder",
                        onClick = onSelectFolder,
                    )
                }
            }

            tracks.isEmpty() && scanState.isScanning -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = TextSecondary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (scanState.discovered > 0) "Scanning… ${scanState.discovered}" else "Scanning…",
                        color = TextSecondary,
                        fontSize = 14.sp,
                    )
                }
            }

            tracks.isEmpty() -> {
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "No music found",
                        color = TextSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Add music to the folder, then tap the scan button.",
                        color = TextTertiary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            else -> {
                LazyColumn(
                    state = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Top,
                    contentPadding = PaddingValues(bottom = 88.dp),
                ) {
                    itemsIndexed(
                        items = tracks,
                        key = { _, track -> track.id },
                        contentType = { _, _ -> "local-song" },
                    ) { index, track ->
                        SongRow(
                            track = track,
                            artworkRepository = artworkRepository,
                            onClick = { onPlay(track) },
                            showDivider = index < tracks.lastIndex,
                        )
                    }
                }
            }
        }

        if (scanState.isScanning) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 20.dp)
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(SurfaceElevated),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = TextSecondary,
                    strokeWidth = 2.dp,
                )
            }
        } else {
            CircularIconButton(
                icon = AppIcons.Refresh,
                contentDescription = "Scan folder",
                onClick = if (settings.localFolderUri == null || scanState.permissionRevoked) onSelectFolder else onScan,
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 20.dp),
                size = 54.dp,
                iconSize = 22.dp,
                background = SurfaceElevated,
                tint = TextPrimary,
            )
        }

        if (scanState.errorMessage != null &&
            !scanState.permissionRevoked &&
            !scanState.isScanning &&
            settings.localFolderUri != null
        ) {
            Text(
                text = scanState.errorMessage,
                color = Error,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}
