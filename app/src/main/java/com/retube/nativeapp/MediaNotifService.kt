package com.retube.nativeapp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import okhttp3.Request
import java.util.concurrent.Executors

class MediaNotifService : Service() {
    private var mediaSession: MediaSession? = null
    private val artExec = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile private var curTitle: String = "ReTube"
    @Volatile private var curArtist: String = ""
    @Volatile private var curCoverUrl: String = ""
    @Volatile private var curArt: Bitmap? = null
    @Volatile private var curPlaying: Boolean = false
    @Volatile private var curDurationMs: Long = 0L
    @Volatile private var curPosMs: Long = 0L
    @Volatile private var startedFg: Boolean = false

    private val detachRunnable = Runnable {
        if (!curPlaying) {
            releaseWakeLock()
            if (startedFg) {
                stopForegroundCompat(false)
                startedFg = false
                isRunningFg = false
            }
            mediaSession?.let { notifyOnly(buildNotification(it)) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReTube:MediaPlayback").apply {
                setReferenceCounted(false)
            }
        } catch (_: Throwable) {}
        mediaSession = MediaSession(this, "ReTubeMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { MainActivity.dispatchMediaCommand("play") }
                override fun onPause() { MainActivity.dispatchMediaCommand("pause") }
                override fun onSkipToNext() { MainActivity.dispatchMediaCommand("next") }
                override fun onSkipToPrevious() { MainActivity.dispatchMediaCommand("prev") }
                override fun onSeekTo(pos: Long) { MainActivity.dispatchMediaCommand("seek", pos) }
                override fun onStop() {
                    mainHandler.removeCallbacks(detachRunnable)
                    releaseWakeLock()
                    MainActivity.dispatchMediaCommand("pause")
                    stopForegroundCompat(true)
                    startedFg = false
                    isRunningFg = false
                    stopSelf()
                }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PREV -> { MainActivity.dispatchMediaCommand("prev"); return START_STICKY }
            ACTION_TOGGLE -> { MainActivity.dispatchMediaCommand("toggle"); return START_STICKY }
            ACTION_NEXT -> { MainActivity.dispatchMediaCommand("next"); return START_STICKY }
            ACTION_STOP -> {
                mainHandler.removeCallbacks(detachRunnable)
                releaseWakeLock()
                MainActivity.dispatchMediaCommand("pause")
                stopForegroundCompat(true)
                startedFg = false
                isRunningFg = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val t = intent.getStringExtra("title")?.takeIf { it.isNotBlank() } ?: curTitle
                val a = intent.getStringExtra("artist") ?: curArtist
                val c = intent.getStringExtra("cover") ?: ""
                val p = intent.getBooleanExtra("playing", false)
                val d = intent.getLongExtra("duration", 0L).coerceAtLeast(0L)
                val pos = intent.getLongExtra("position", 0L).coerceAtLeast(0L)
                curTitle = t
                curArtist = a
                curPlaying = p
                curDurationMs = d
                curPosMs = pos
                if (c.isNotBlank() && c != curCoverUrl) {
                    curCoverUrl = c
                    loadCoverAsync(c)
                }
                pushSessionAndNotification()
            }
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        try {
            val wl = wakeLock ?: return
            if (!wl.isHeld) wl.acquire(4L * 60L * 60L * 1000L)
        } catch (_: Throwable) {}
    }

    private fun releaseWakeLock() {
        try {
            val wl = wakeLock ?: return
            if (wl.isHeld) wl.release()
        } catch (_: Throwable) {}
    }

    private fun loadCoverAsync(url: String) {
        artExec.execute {
            val bmp = try {
                val bytes = when {
                    url.startsWith("/api/offline/cover/") -> {
                        val cid = url.removePrefix("/api/offline/cover/").substringBefore("?")
                        OfflineManager.getOfflineCoverFile(applicationContext, cid)?.readBytes()
                    }
                    url.startsWith("http://") || url.startsWith("https://") -> {
                        val req = Request.Builder().url(url)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                            .build()
                        ReTubeApp.http.newCall(req).execute().use { r ->
                            if (r.isSuccessful) r.body?.bytes() else null
                        }
                    }
                    else -> null
                }
                if (bytes != null) {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                } else null
            } catch (_: Throwable) { null }
            if (bmp != null && curCoverUrl == url) {
                curArt = bmp
                mainHandler.post { pushSessionAndNotification() }
            }
        }
    }

    private fun pushSessionAndNotification() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { pushSessionAndNotification() }
            return
        }
        val ms = mediaSession ?: return
        if (!ms.isActive) ms.isActive = true

        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, curTitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, curArtist.ifBlank { "ReTube Music" })
            .putLong(MediaMetadata.METADATA_KEY_DURATION, curDurationMs)
            .apply { curArt?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
            .build()
        ms.setMetadata(meta)

        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP
        val stateCode = if (curPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val speed = if (curPlaying) 1.0f else 0.0f
        ms.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, curPosMs, speed)
                .build()
        )

        val notif = buildNotification(ms)
        if (curPlaying) {
            mainHandler.removeCallbacks(detachRunnable)
            acquireWakeLock()
            if (!startedFg) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                    } else {
                        startForeground(NOTIF_ID, notif)
                    }
                    startedFg = true
                    isRunningFg = true
                } catch (_: Throwable) {
                    notifyOnly(notif)
                }
            } else {
                notifyOnly(notif)
            }
        } else {
            notifyOnly(notif)
            mainHandler.removeCallbacks(detachRunnable)
            mainHandler.postDelayed(detachRunnable, 15_000L)
        }
    }

    private fun notifyOnly(notif: Notification) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notif)
        } catch (_: Throwable) {}
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat(remove: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(if (remove) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH)
            } else {
                stopForeground(remove)
            }
        } catch (_: Throwable) {}
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(ms: MediaSession): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(this, 10, openIntent, piFlags)
        val prevPi = PendingIntent.getService(this, 11, Intent(this, MediaNotifService::class.java).setAction(ACTION_PREV), piFlags)
        val togglePi = PendingIntent.getService(this, 12, Intent(this, MediaNotifService::class.java).setAction(ACTION_TOGGLE), piFlags)
        val nextPi = PendingIntent.getService(this, 13, Intent(this, MediaNotifService::class.java).setAction(ACTION_NEXT), piFlags)

        val playIcon = if (curPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playLabel = if (curPlaying) "Pause" else "Play"

        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        b.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(curTitle)
            .setContentText(curArtist.ifBlank { "ReTube Music" })
            .setContentIntent(openPi)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(curPlaying)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "Previous", prevPi).build())
            .addAction(Notification.Action.Builder(playIcon, playLabel, togglePi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "Next", nextPi).build())
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(ms.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        curArt?.let { b.setLargeIcon(it) }
        return b.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(CHANNEL_ID, "Now Playing", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Media playback controls on lock screen & notification shade"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mainHandler.removeCallbacks(detachRunnable)
        releaseWakeLock()
        isRunningFg = false
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        artExec.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "retube_now_playing"
        private const val NOTIF_ID = 4207
        @Volatile private var isRunningFg: Boolean = false
        const val ACTION_UPDATE = "com.retube.nativeapp.MEDIA_UPDATE"
        const val ACTION_PREV = "com.retube.nativeapp.MEDIA_PREV"
        const val ACTION_TOGGLE = "com.retube.nativeapp.MEDIA_TOGGLE"
        const val ACTION_NEXT = "com.retube.nativeapp.MEDIA_NEXT"
        const val ACTION_STOP = "com.retube.nativeapp.MEDIA_STOP"

        fun update(ctx: Context, title: String, artist: String, cover: String, playing: Boolean, durationMs: Long, posMs: Long) {
            try {
                val i = Intent(ctx, MediaNotifService::class.java).apply {
                    action = ACTION_UPDATE
                    putExtra("title", title)
                    putExtra("artist", artist)
                    putExtra("cover", cover)
                    putExtra("playing", playing)
                    putExtra("duration", durationMs)
                    putExtra("position", posMs)
                }
                if (playing && !isRunningFg && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(i)
                } else {
                    try {
                        ctx.startService(i)
                    } catch (_: Throwable) {
                        if (playing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            ctx.startForegroundService(i)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
    }
}
