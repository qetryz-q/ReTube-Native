package com.retube.nativeapp

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger

object OfflineManager {
    private const val CH_ID = "retube_downloads"
    private const val NOTIF_ID = 4040
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val activeCount = AtomicInteger(0)
    private val batchTotal = AtomicInteger(0)
    private val batchDone = AtomicInteger(0)
    @Volatile private var lastNotifMs = 0L

    fun offlineDir(ctx: Context): File = File(ctx.filesDir, "offline").apply { mkdirs() }
    private fun indexFile(ctx: Context): File = File(ctx.filesDir, "offline_index.json")

    fun getOfflineFile(ctx: Context, vid: String): File? {
        val f = File(offlineDir(ctx), "$vid.m4a")
        return if (f.exists() && f.length() > 1024) f else null
    }

    fun listTracks(ctx: Context): List<Track> = synchronized(lock) {
        val f = indexFile(ctx)
        if (!f.exists()) return emptyList()
        runCatching { json.decodeFromString<List<Track>>(f.readText()) }.getOrDefault(emptyList())
            .filter { getOfflineFile(ctx, it.id) != null }
    }

    private fun saveIndex(ctx: Context, list: List<Track>) = synchronized(lock) {
        indexFile(ctx).writeText(json.encodeToString(list.distinctBy { it.id }))
    }

    fun deleteTrack(ctx: Context, vid: String): Boolean {
        File(offlineDir(ctx), "$vid.m4a").delete()
        val cur = listTracks(ctx).filterNot { it.id == vid }
        saveIndex(ctx, cur)
        return true
    }

    private fun ensureChannel(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CH_ID, "Downloads", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        return nm
    }

    private fun notifyProgress(ctx: Context, title: String, pct: Int, done: Boolean, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && !done && now - lastNotifMs < 250L) return
        lastNotifMs = now
        val nm = ensureChannel(ctx)
        val total = batchTotal.get().coerceAtLeast(1)
        val finished = batchDone.get()
        val b = NotificationCompat.Builder(ctx, CH_ID)
            .setOnlyAlertOnce(true)
            .setSmallIcon(if (done) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
        if (done) {
            b.setContentTitle(if (total > 1) "Downloaded $finished/$total tracks" else "Downloaded: $title")
                .setContentText("Saved to Offline Library")
                .setOngoing(false).setAutoCancel(true).setProgress(0, 0, false)
        } else {
            val overall = if (total > 1) (((finished * 100) + pct) / total).coerceIn(0, 100) else pct.coerceIn(0, 100)
            val hdr = if (total > 1) "Downloading ${finished + 1}/$total ($overall%)" else "Downloading ($overall%)"
            b.setContentTitle(hdr).setContentText(title)
                .setOngoing(true).setProgress(100, overall, pct < 0)
        }
        runCatching { nm.notify(NOTIF_ID, b.build()) }
    }

    suspend fun downloadTrack(ctx: Context, track: Track): Pair<Boolean, String?> {
        if (getOfflineFile(ctx, track.id) != null) {
            val cur = listTracks(ctx)
            if (cur.none { it.id == track.id }) saveIndex(ctx, listOf(track) + cur)
            return true to null
        }
        if (activeCount.getAndIncrement() == 0) {
            batchTotal.set(0); batchDone.set(0)
        }
        batchTotal.incrementAndGet()
        notifyProgress(ctx, track.title, 0, false, force = true)
        val tmp = File(offlineDir(ctx), "${track.id}.part")
        val dst = File(offlineDir(ctx), "${track.id}.m4a")
        var ok = false
        var err: String? = null
        try {
            val res = InnerTube.resolveAudioUrl(track.id)
            val url = res.url ?: throw Exception(res.error ?: "No stream URL")
            val ua = res.userAgent ?: "Mozilla/5.0"
            val chunkSize = 2L * 1024L * 1024L
            var offset = 0L
            var totalBytes = -1L
            var done = false
            val buf = ByteArray(32768)
            FileOutputStream(tmp).use { fos ->
                while (!done && (totalBytes < 0 || offset < totalBytes)) {
                    val end = if (totalBytes > 0) minOf(offset + chunkSize - 1, totalBytes - 1) else (offset + chunkSize - 1)
                    val req = Request.Builder().url(url).header("User-Agent", ua)
                        .header("Range", "bytes=$offset-$end").build()
                    ReTubeApp.http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful && resp.code != 206) throw Exception("HTTP ${resp.code}")
                        if (totalBytes < 0) {
                            val cr = resp.header("Content-Range") ?: ""
                            totalBytes = cr.substringAfter("/", "").toLongOrNull() ?: resp.body?.contentLength() ?: -1L
                        }
                        val body = resp.body ?: throw Exception("Empty body")
                        var chunkRead = 0L
                        body.byteStream().use { ins ->
                            while (true) {
                                val n = ins.read(buf); if (n <= 0) break
                                fos.write(buf, 0, n)
                                offset += n; chunkRead += n
                                val pct = if (totalBytes > 0) ((offset * 100L) / totalBytes).toInt() else -1
                                notifyProgress(ctx, track.title, pct, false)
                            }
                        }
                        if (chunkRead == 0L || resp.code == 200) done = true
                    }
                }
            }
            if (tmp.length() > 1024) {
                tmp.renameTo(dst)
                saveIndex(ctx, listOf(track) + listTracks(ctx))
                ok = true
                LocalBridgeServer.log("Offline saved: ${track.title} (${dst.length() / 1024} KB)")
            } else {
                tmp.delete(); err = "Empty file"
            }
        } catch (e: Exception) {
            tmp.delete(); err = e.message ?: "Download failed"
            LocalBridgeServer.log("Offline error (${track.id}): $err")
        } finally {
            if (ok) batchDone.incrementAndGet()
            val rem = activeCount.decrementAndGet()
            if (rem <= 0) {
                notifyProgress(ctx, track.title, 100, true, force = true)
                activeCount.set(0)
            }
        }
        return ok to err
    }
}
