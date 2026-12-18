package com.retube.nativeapp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@OptIn(UnstableApi::class)
class PlayerService : MediaSessionService() {
    companion object {
        @Volatile var instance: PlayerService? = null
        @Volatile var onEvent: ((String) -> Unit)? = null
        @Volatile var snapPlaying: Boolean = false
        @Volatile var snapPaused: Boolean = true
        @Volatile var snapEnded: Boolean = false
        @Volatile var snapPosSec: Double = 0.0
        @Volatile var snapDurSec: Double = 0.0
        @Volatile var snapVolume: Float = 1.0f
        @Volatile var snapLoop: Boolean = false
        @Volatile var snapSrc: String = ""

        private val mainHandler = Handler(Looper.getMainLooper())
        private val pendingActions = mutableListOf<(PlayerService) -> Unit>()

        fun ensureAndRun(ctx: Context, action: (PlayerService) -> Unit) {
            mainHandler.post {
                val svc = instance
                if (svc != null) {
                    action(svc)
                } else {
                    pendingActions.add(action)
                    try {
                        ContextCompat.startForegroundService(ctx.applicationContext, Intent(ctx.applicationContext, PlayerService::class.java))
                    } catch (e: Exception) {
                        LocalBridgeServer.log("PlayerService start err: ${e.message}")
                    }
                }
            }
        }

        fun stateJson(): String {
            return """{"playing":$snapPlaying,"paused":$snapPaused,"ended":$snapEnded,"currentTime":$snapPosSec,"duration":$snapDurSec,"volume":$snapVolume,"loop":$snapLoop}"""
        }
    }

    private var mediaSession: MediaSession? = null
    private var exo: ExoPlayer? = null
    private val tickRunnable = object : Runnable {
        override fun run() {
            syncSnapshot()
            if (snapPlaying) mainHandler.postDelayed(this, 250L)
        }
    }

    private fun syncSnapshot() {
        val p = exo ?: return
        val dur = p.duration
        val pos = p.currentPosition
        snapPlaying = p.isPlaying
        snapPaused = !p.playWhenReady
        snapEnded = p.playbackState == Player.STATE_ENDED
        snapPosSec = if (pos > 0L) pos / 1000.0 else 0.0
        snapDurSec = if (dur != C.TIME_UNSET && dur > 0L) dur / 1000.0 else 0.0
        snapVolume = p.volume
        snapLoop = p.repeatMode == Player.REPEAT_MODE_ONE
    }

    private fun emit(ev: String) {
        syncSnapshot()
        onEvent?.invoke(ev)
    }

    override fun onCreate() {
        super.onCreate()
        val okFactory = OkHttpDataSource.Factory(ReTubeApp.http)
            .setUserAgent("ReTube-Native-Media3/1.0")
        val cacheFactory = CacheDataSource.Factory()
            .setCache(ReTubeApp.mediaCache)
            .setUpstreamDataSourceFactory(okFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncSnapshot()
                mainHandler.removeCallbacks(tickRunnable)
                if (isPlaying) {
                    mainHandler.post(tickRunnable)
                    emit("playing")
                } else if (!player.playWhenReady) {
                    emit("pause")
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncSnapshot()
                emit(if (playWhenReady) "play" else "pause")
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncSnapshot()
                when (playbackState) {
                    Player.STATE_BUFFERING -> emit("waiting")
                    Player.STATE_READY -> {
                        emit("loadedmetadata")
                        emit("canplay")
                    }
                    Player.STATE_ENDED -> {
                        mainHandler.removeCallbacks(tickRunnable)
                        emit("ended")
                    }
                    else -> {}
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) emit("seeked")
            }

            override fun onPlayerError(error: PlaybackException) {
                LocalBridgeServer.log("Media3 error: ${error.errorCodeName} ${error.message}")
                emit("error")
            }
        })

        val forwarding = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun seekToNext() { emit("next") }
            override fun seekToNextMediaItem() { emit("next") }
            override fun seekToPrevious() { emit("prev") }
            override fun seekToPreviousMediaItem() { emit("prev") }
        }

        val launchPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        exo = player
        mediaSession = MediaSession.Builder(this, forwarding)
            .setSessionActivity(launchPi)
            .build()
        instance = this

        val queued = pendingActions.toList()
        pendingActions.clear()
        queued.forEach { it(this) }
    }

    fun playUrl(url: String, title: String, artist: String, artworkUrl: String) {
        val p = exo ?: return
        snapSrc = url
        val metaB = MediaMetadata.Builder()
            .setTitle(title.ifBlank { "ReTube Music" })
            .setArtist(artist.ifBlank { "ReTube" })
        if (artworkUrl.startsWith("http://") || artworkUrl.startsWith("https://")) {
            metaB.setArtworkUri(Uri.parse(artworkUrl))
        }
        val item = MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaMetadata(metaB.build())
            .build()
        p.setMediaItem(item)
        p.prepare()
        p.playWhenReady = true
        p.play()
        syncSnapshot()
        emit("loadstart")
    }

    fun pausePlayback() {
        exo?.pause()
        syncSnapshot()
    }

    fun resumePlayback() {
        val p = exo ?: return
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
        p.play()
        syncSnapshot()
    }

    fun stopPlayback() {
        val p = exo ?: return
        p.pause()
        p.seekTo(0L)
        syncSnapshot()
        emit("pause")
    }

    fun seekSec(sec: Double) {
        val p = exo ?: return
        p.seekTo((sec * 1000.0).toLong().coerceAtLeast(0L))
        syncSnapshot()
        emit("seeked")
    }

    fun setAudioVolume(vol: Float) {
        val v = vol.coerceIn(0f, 1f)
        exo?.volume = v
        snapVolume = v
    }

    fun setLooping(loop: Boolean) {
        exo?.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        snapLoop = loop
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = exo
        if (p == null || !p.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(tickRunnable)
        instance = null
        mediaSession?.release()
        mediaSession = null
        exo?.release()
        exo = null
        super.onDestroy()
    }
}
