package com.retube.nativeapp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray

@OptIn(UnstableApi::class)
class PlayerService : MediaSessionService() {
    companion object {
        @Volatile var instance: PlayerService? = null
        @Volatile var onEvent: ((String) -> Unit)? = null
        @Volatile var onTrackChanged: ((Int, String) -> Unit)? = null
        @Volatile var snapPlaying: Boolean = false
        @Volatile var snapPaused: Boolean = true
        @Volatile var snapEnded: Boolean = false
        @Volatile var snapPosSec: Double = 0.0
        @Volatile var snapDurSec: Double = 0.0
        @Volatile var snapVolume: Float = 1.0f
        @Volatile var snapLoop: Boolean = false
        @Volatile var snapShuffle: Boolean = false
        @Volatile var snapIndex: Int = -1
        @Volatile var snapMediaId: String = ""
        @Volatile var snapSrc: String = ""
        @Volatile var snapNormEnabled: Boolean = false
        @Volatile var snapSkipSilence: Boolean = false
        @Volatile var snapSpeed: Float = 1.0f

        private val mainHandler = Handler(Looper.getMainLooper())
        private val pendingActions = mutableListOf<(PlayerService) -> Unit>()

        fun ensureAndRun(ctx: Context, action: (PlayerService) -> Unit) {
            mainHandler.post {
                val svc = instance
                if (svc != null) {
                    runCatching { action(svc) }.onFailure {
                        LocalBridgeServer.log("PlayerService action err: ${it.message}")
                    }
                } else {
                    pendingActions.add(action)
                    try {
                        ctx.applicationContext.startService(
                            Intent(ctx.applicationContext, PlayerService::class.java)
                        )
                    } catch (e: Exception) {
                        LocalBridgeServer.log("PlayerService startService err: ${e.message}")
                    }
                }
            }
        }

        fun runIfRunning(action: (PlayerService) -> Unit) {
            mainHandler.post {
                val svc = instance ?: return@post
                runCatching { action(svc) }.onFailure {
                    LocalBridgeServer.log("PlayerService runIfRunning err: ${it.message}")
                }
            }
        }

        fun stateJson(): String {
            val mid = org.json.JSONObject.quote(snapMediaId)
            val speed = snapSpeed.toDouble()
            return """{"playing":$snapPlaying,"paused":$snapPaused,"ended":$snapEnded,"currentTime":$snapPosSec,"duration":$snapDurSec,"volume":$snapVolume,"loop":$snapLoop,"shuffle":$snapShuffle,"index":$snapIndex,"videoId":$mid,"speed":$speed,"norm":$snapNormEnabled,"skipSilence":$snapSkipSilence}"""
        }
    }

    private var mediaSession: MediaSession? = null
    private var exo: ExoPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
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
        snapShuffle = p.shuffleModeEnabled
        snapIndex = p.currentMediaItemIndex
        snapMediaId = p.currentMediaItem?.mediaId ?: ""
    }

    private fun emit(ev: String) {
        syncSnapshot()
        runCatching { onEvent?.invoke(ev) }
    }

    private fun applyLoudness() {
        val p = exo ?: return
        try {
            if (!snapNormEnabled) {
                loudnessEnhancer?.enabled = false
                return
            }
            if (loudnessEnhancer == null && p.audioSessionId != C.AUDIO_SESSION_ID_UNSET) {
                loudnessEnhancer = LoudnessEnhancer(p.audioSessionId)
            }
            loudnessEnhancer?.apply {
                setTargetGain(320)
                enabled = true
            }
        } catch (e: Exception) {
            LocalBridgeServer.log("LoudnessEnhancer err: ${e.message}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        val okFactory = OkHttpDataSource.Factory(ReTubeApp.http)
            .setUserAgent("ReTube-Native-Media3/2.0")
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 60_000, 1_500, 3_000)
            .build()
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(okFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.volume = snapVolume.coerceIn(0f, 1f)
        player.repeatMode = if (snapLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.shuffleModeEnabled = snapShuffle
        player.skipSilenceEnabled = snapSkipSilence
        player.playbackParameters = PlaybackParameters(snapSpeed.coerceIn(0.25f, 4.0f))

        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                runCatching { loudnessEnhancer?.release() }
                loudnessEnhancer = null
                applyLoudness()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncSnapshot()
                if (mediaItem != null) {
                    val idx = player.currentMediaItemIndex
                    runCatching { onTrackChanged?.invoke(idx, mediaItem.mediaId) }
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                    ) {
                        emit("loadedmetadata")
                    }
                }
            }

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
                        applyLoudness()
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
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    player.play()
                } else {
                    emit("error")
                }
            }
        })

        val launchPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        exo = player
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(launchPi)
            .build()
        instance = this

        val queued = pendingActions.toList()
        pendingActions.clear()
        queued.forEach { act ->
            runCatching { act(this) }.onFailure {
                LocalBridgeServer.log("PlayerService queued err: ${it.message}")
            }
        }
    }

    /** Resolves artwork urls the WebView can hand us: absolute http(s), or
     *  relative app paths (offline covers, bundled assets) rewritten to the
     *  loopback bridge so the media notification / lock screen gets artwork too. */
    private fun absoluteArtworkUrl(raw: String): String? = when {
        raw.startsWith("http://") || raw.startsWith("https://") -> raw
        raw.startsWith("/") -> {
            val p = if (LocalBridgeServer.port > 0) LocalBridgeServer.port
            else runCatching { LocalBridgeServer.ensureStarted(applicationContext) }.getOrDefault(0)
            if (p > 0) "http://127.0.0.1:$p$raw" else null
        }
        else -> null
    }

    private fun buildMediaItem(id: String, url: String, title: String, artist: String, artworkUrl: String): MediaItem {
        val metaB = MediaMetadata.Builder()
            .setTitle(title.ifBlank { "ReTube Music" })
            .setArtist(artist.ifBlank { "ReTube" })
        absoluteArtworkUrl(artworkUrl)?.let { metaB.setArtworkUri(Uri.parse(it)) }
        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(Uri.parse(url))
            .setMediaMetadata(metaB.build())
            .build()
    }

    private fun parseQueueItems(itemsJson: String): List<MediaItem> {
        val arr = JSONArray(itemsJson)
        val items = ArrayList<MediaItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id", "")
            val url = o.optString("url", "")
            if (url.isBlank()) continue
            items.add(
                buildMediaItem(
                    id, url,
                    o.optString("title", "ReTube Music"),
                    o.optString("artist", "ReTube"),
                    o.optString("thumb", "")
                )
            )
        }
        return items
    }

    fun setQueueAndPlay(itemsJson: String, startIndex: Int) {
        val p = exo ?: return
        try {
            val items = parseQueueItems(itemsJson)
            if (items.isEmpty()) return
            val safeIdx = startIndex.coerceIn(0, items.lastIndex)
            p.setMediaItems(items, safeIdx, 0L)
            p.prepare()
            p.playWhenReady = true
            p.play()
            syncSnapshot()
            emit("loadstart")
        } catch (e: Exception) {
            LocalBridgeServer.log("setQueueAndPlay err: ${e.message}")
        }
    }

    /** Appends tracks to the end of the running queue without restarting playback. */
    fun queueAppend(itemsJson: String) {
        val p = exo ?: return
        try {
            val items = parseQueueItems(itemsJson)
            if (items.isEmpty()) return
            p.addMediaItems(items)
            syncSnapshot()
        } catch (e: Exception) {
            LocalBridgeServer.log("queueAppend err: ${e.message}")
        }
    }

    /** Inserts tracks right after the current item ("Play next") without restarting playback. */
    fun queueInsertNext(itemsJson: String) {
        val p = exo ?: return
        try {
            val items = parseQueueItems(itemsJson)
            if (items.isEmpty()) return
            val at = (p.currentMediaItemIndex + 1).coerceIn(0, p.mediaItemCount)
            p.addMediaItems(at, items)
            syncSnapshot()
        } catch (e: Exception) {
            LocalBridgeServer.log("queueInsertNext err: ${e.message}")
        }
    }

    fun setSpeed(speed: Float) {
        val s = speed.coerceIn(0.25f, 4.0f)
        snapSpeed = s
        exo?.playbackParameters = PlaybackParameters(s)
        syncSnapshot()
    }

    fun playUrl(url: String, title: String, artist: String, artworkUrl: String) {
        val p = exo ?: return
        snapSrc = url
        val id = url.substringAfterLast("/").substringBefore("?")
        p.setMediaItem(buildMediaItem(id, url, title, artist, artworkUrl))
        p.prepare()
        p.playWhenReady = true
        p.play()
        syncSnapshot()
        emit("loadstart")
    }

    fun skipNext() {
        val p = exo ?: return
        if (p.hasNextMediaItem()) {
            p.seekToNextMediaItem()
            p.prepare()
            p.play()
        } else if (p.mediaItemCount > 0) {
            p.seekTo(0, 0L)
            p.prepare()
            p.play()
        }
        syncSnapshot()
    }

    fun skipPrev() {
        val p = exo ?: return
        if (p.currentPosition > 4000L) {
            p.seekTo(0L)
        } else if (p.hasPreviousMediaItem()) {
            p.seekToPreviousMediaItem()
            p.prepare()
            p.play()
        }
        syncSnapshot()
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

    fun setShuffle(enabled: Boolean) {
        exo?.shuffleModeEnabled = enabled
        snapShuffle = enabled
    }

    fun setNormalizer(enabled: Boolean) {
        snapNormEnabled = enabled
        applyLoudness()
    }

    fun setSkipSilence(enabled: Boolean) {
        snapSkipSilence = enabled
        exo?.skipSilenceEnabled = enabled
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = exo
        if (p == null || !p.playWhenReady) stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(tickRunnable)
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        instance = null
        mediaSession?.release()
        mediaSession = null
        exo?.release()
        exo = null
        super.onDestroy()
    }
}
