package com.minimalmusic.app

import android.content.Context
import androidx.room.Room
import com.minimalmusic.app.data.ArtworkRepository
import com.minimalmusic.app.data.DownloadManager
import com.minimalmusic.app.data.SettingsRepository
import com.minimalmusic.app.data.local.LocalMusicDatabase
import com.minimalmusic.app.data.local.LocalMusicRepository
import com.minimalmusic.app.data.local.LocalScanner
import com.minimalmusic.app.data.youtube.YouTubeRepository
import com.minimalmusic.app.playback.PlaybackUiState
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json

class AppContainer(
    context: Context,
) {
    private val appContext = context.applicationContext

    val playbackState = MutableStateFlow(PlaybackUiState())

    val httpClient: HttpClient by lazy {
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                requestTimeoutMillis = 30_000L
                connectTimeoutMillis = 15_000L
                socketTimeoutMillis = 30_000L
            }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
    }

    val youTubeRepository: YouTubeRepository by lazy {
        YouTubeRepository.create(httpClient)
    }

    private val database: LocalMusicDatabase by lazy {
        Room
            .databaseBuilder(appContext, LocalMusicDatabase::class.java, "local_music.db")
            .build()
    }

    val localMusicRepository: LocalMusicRepository by lazy {
        LocalMusicRepository(database, LocalScanner(appContext))
    }

    val settingsRepository = SettingsRepository(appContext)

    val artworkRepository = ArtworkRepository(appContext)

    val downloadManager by lazy {
        DownloadManager(appContext, settingsRepository, youTubeRepository)
    }
}
