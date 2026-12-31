package com.minimalmusic.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.minimalmusic.app.AppContainer
import com.minimalmusic.app.data.AppSettings
import com.minimalmusic.app.model.Track
import com.minimalmusic.app.model.TrackSource
import com.minimalmusic.app.playback.PlaybackCommands
import com.minimalmusic.app.playback.PlaybackUiState
import com.minimalmusic.app.ui.theme.Background
import com.minimalmusic.app.ui.theme.Divider
import com.minimalmusic.app.ui.theme.Error
import com.minimalmusic.app.ui.theme.SurfaceElevated
import com.minimalmusic.app.ui.theme.TextPrimary
import com.minimalmusic.app.ui.theme.TextSecondary
import com.minimalmusic.app.ui.theme.TextTertiary
import kotlinx.coroutines.launch

private class SimpleViewModelFactory<T : ViewModel>(
    private val create: () -> T,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = create() as VM
}

@Composable
fun MinimalMusicApp(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val searchViewModel: SearchViewModel =
        viewModel(
            factory =
                remember {
                    SimpleViewModelFactory {
                        SearchViewModel(container.youTubeRepository)
                    }
                },
        )
    val localViewModel: LocalMusicViewModel =
        viewModel(
            factory =
                remember {
                    SimpleViewModelFactory {
                        LocalMusicViewModel(container.localMusicRepository, container.settingsRepository)
                    }
                },
        )

    val playback by container.playbackState.collectAsStateWithLifecycle()
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val searchState by searchViewModel.state.collectAsStateWithLifecycle()
    val localTracks by localViewModel.tracks.collectAsStateWithLifecycle()
    val scanState by localViewModel.scanState.collectAsStateWithLifecycle()

    var showNowPlaying by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val pagerState = rememberPagerState(pageCount = { 2 })

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    val ensureNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val localFolderLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val name = folderName(context, uri)
                scope.launch {
                    container.settingsRepository.setLocalFolder(uri.toString(), name)
                    container.localMusicRepository.clear()
                    localViewModel.scan()
                }
            }
        }

    val downloadFolderLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, flags)
                }
                val name = folderName(context, uri)
                scope.launch {
                    container.settingsRepository.setDownloadFolder(uri.toString(), name)
                }
            }
        }

    val playTrack: (Track) -> Unit = { track ->
        ensureNotificationPermission()
        when (track.source) {
            TrackSource.YOUTUBE -> PlaybackCommands.playYouTube(context, track)
            TrackSource.LOCAL -> PlaybackCommands.playLocal(context, track)
        }
    }

    LaunchedEffect(playback.currentTrack) {
        if (playback.currentTrack == null) showNowPlaying = false
    }

    BackHandler(enabled = showNowPlaying) { showNowPlaying = false }
    BackHandler(enabled = showSettings && !showNowPlaying) { showSettings = false }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Background),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
        ) {
            if (searchState.isOpen) {
                YouTubeSearchScreen(
                    state = searchState,
                    artworkRepository = container.artworkRepository,
                    onBack = searchViewModel::close,
                    onQueryChange = searchViewModel::onQueryChange,
                    onSubmit = searchViewModel::submit,
                    onSuggestionSelected = searchViewModel::onSuggestionSelected,
                    onPlay = playTrack,
                    modifier = Modifier.weight(1f),
                )
            } else {
                AppTopBar(
                    currentPage = pagerState.currentPage,
                    scanning = scanState.isScanning,
                    canScan = settings.localFolderUri != null && !scanState.permissionRevoked,
                    onScan = localViewModel::scan,
                    onSettings = { showSettings = true },
                )
                PageIndicator(currentPage = pagerState.currentPage)
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f),
                ) { page ->
                    when (page) {
                        0 -> {
                            YouTubeHomePage(
                                artworkRepository = container.artworkRepository,
                                onOpenSearch = searchViewModel::open,
                            )
                        }

                        1 -> {
                            LocalMusicPage(
                                settings = settings,
                                tracks = localTracks,
                                scanState = scanState,
                                artworkRepository = container.artworkRepository,
                                onSelectFolder = { localFolderLauncher.launch(null) },
                                onScan = localViewModel::scan,
                                onPlay = playTrack,
                            )
                        }
                    }
                }
            }
            if (playback.errorMessage != null && !showNowPlaying) {
                Text(
                    text = playback.errorMessage.orEmpty(),
                    color = Error,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            if (playback.currentTrack != null) {
                MiniPlayer(
                    state = playback,
                    artworkRepository = container.artworkRepository,
                    onOpen = { showNowPlaying = true },
                    onToggle = { PlaybackCommands.toggle(context) },
                )
            }
        }

        AnimatedVisibility(
            visible = showNowPlaying && playback.currentTrack != null,
            enter = fadeIn() + slideInVertically { height -> height / 10 },
            exit = fadeOut() + slideOutVertically { height -> height / 10 },
        ) {
            playback.currentTrack?.let { track ->
                NowPlayingScreen(
                    state = playback,
                    track = track,
                    artworkRepository = container.artworkRepository,
                    onClose = { showNowPlaying = false },
                    onToggle = { PlaybackCommands.toggle(context) },
                    onSeek = { position -> PlaybackCommands.seek(context, position) },
                    onNext = { PlaybackCommands.next(context) },
                    onPrevious = { PlaybackCommands.previous(context) },
                )
            }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn() + slideInVertically { height -> height / 10 },
            exit = fadeOut() + slideOutVertically { height -> height / 10 },
        ) {
            SettingsScreen(
                settings = settings,
                onClose = { showSettings = false },
                onSelectLocalFolder = { localFolderLauncher.launch(null) },
                onSelectDownloadFolder = { downloadFolderLauncher.launch(null) },
                onRestoreDefaultDownload = {
                    scope.launch { container.settingsRepository.clearDownloadFolder() }
                },
            )
        }
    }
}

@Composable
private fun AppTopBar(
    currentPage: Int,
    scanning: Boolean,
    canScan: Boolean,
    onScan: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (currentPage == 0) "Music" else "Local Music",
            color = TextPrimary,
            fontSize = 17.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            letterSpacing = (-0.1).sp,
        )
        if (currentPage == 1) {
            Spacer(Modifier.size(8.dp))
            if (scanning) {
                Box(
                    modifier = Modifier.size(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = TextSecondary,
                        strokeWidth = 1.5.dp,
                    )
                }
            } else {
                CircularIconButton(
                    icon = AppIcons.Refresh,
                    contentDescription = "Scan folder",
                    onClick = onScan,
                    size = 28.dp,
                    iconSize = 15.dp,
                    background = Color.Transparent,
                    tint = TextSecondary,
                    enabled = canScan,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        CircularIconButton(
            icon = AppIcons.Settings,
            contentDescription = "Settings",
            onClick = onSettings,
            size = 36.dp,
            iconSize = 18.dp,
            background = Color.Transparent,
            tint = TextSecondary,
        )
    }
}

@Composable
private fun PageIndicator(currentPage: Int) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(2) { index ->
            val selected = currentPage == index
            Box(
                modifier =
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(width = if (selected) 14.dp else 5.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(if (selected) TextPrimary else Divider),
            )
        }
    }
}

@Composable
private fun YouTubeHomePage(
    artworkRepository: com.minimalmusic.app.data.ArtworkRepository,
    onOpenSearch: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Icon(
            imageVector = AppIcons.MusicNote,
            contentDescription = null,
            tint = Color(0xFF1F1F21),
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .size(28.dp),
        )
        CircularIconButton(
            icon = AppIcons.Search,
            contentDescription = "Search YouTube Music",
            onClick = onOpenSearch,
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
}

private fun folderName(
    context: android.content.Context,
    uri: android.net.Uri,
): String =
    runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.takeIf { it.isNotBlank() }
        ?: "Selected folder"
