package com.minimalmusic.app.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.minimalmusic.app.MainActivity
import com.minimalmusic.app.MusicApplication
import com.minimalmusic.app.R

class PlaybackService : MediaSessionService() {
    private var engine: PlaybackEngine? = null
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val container = (application as MusicApplication).container
        val notificationProvider =
            DefaultMediaNotificationProvider
                .Builder(this)
                .setChannelId(CHANNEL_ID)
                .setChannelName(R.string.playback_channel_name)
                .build()
        notificationProvider.setSmallIcon(R.drawable.ic_notification)
        setMediaNotificationProvider(notificationProvider)
        val playbackEngine = PlaybackEngine(this, container)
        engine = playbackEngine
        val sessionActivity =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        session =
            MediaSession
                .Builder(this, playbackEngine.player)
                .setId(SESSION_ID)
                .setSessionActivity(sessionActivity)
                .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action?.startsWith(ACTION_PREFIX) == true) {
            engine?.handleIntent(intent)
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        session?.release()
        session = null
        engine?.release()
        engine = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val SESSION_ID = "minimal_music"
        private const val ACTION_PREFIX = "com.minimalmusic.app.action."
    }
}
