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
    val batchTotal = AtomicInteger(0)
    val batchDone = AtomicInteger(0)
    val batchFailed = AtomicInteger(0)
    val savedVersion = AtomicInteger(0)
    @Volatile private var lastNotifMs = 0L
    private const val NOTIF_ID_VIDEO = 4041
    @kotlinx.serialization.Serializable
    data class OfflineVideo(val id: String, val title: String, val author: String, val quality: String, val size: String, val thumb: String)
    data class DownloadJob(
        val jobId: String, val videoId: String, val title: String, val author: String,
        val kind: String, @Volatile var percent: Int = 0, @Volatile var status: String = "downloading",
        @Volatile var totalStr: String = "", @Volatile var error: String = ""
    )
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, DownloadJob>()
    private val jobSeq = AtomicInteger(0)

    private val bgExec = java.util.concurrent.Executors.newFixedThreadPool(2)
    @Volatile var isPaused: Boolean = false
    @Volatile var isVideoPaused: Boolean = false
    private val videoCancelGen = AtomicInteger(0)

    fun pauseVideoDownloads(ctx: Context) {
        isVideoPaused = true
        jobs.values.filter { it.kind == "video" && it.status == "downloading" }.forEach {
            notifyVideoProgress(ctx.applicationContext, "Paused: ${it.title}", it.percent, false)
        }
    }
    fun resumeVideoDownloads(ctx: Context) { isVideoPaused = false }
    fun cancelVideoDownloads(ctx: Context, jobId: String? = null) {
        if (jobId.isNullOrBlank()) {
            videoCancelGen.incrementAndGet()
            isVideoPaused = false
            jobs.values.filter { it.kind == "video" && (it.status == "downloading" || it.status == "queued") }.forEach { it.status = "cancelled" }
        } else {
            jobs[jobId]?.let { if (it.kind == "video") it.status = "cancelled" }
            if (activeJobs("video").isEmpty()) isVideoPaused = false
        }
        if (activeJobs("video").isEmpty()) runCatching { ensureChannel(ctx.applicationContext).cancel(NOTIF_ID_VIDEO) }
    }
    private val cancelGen = AtomicInteger(0)

    fun pauseDownloads(ctx: Context) {
        isPaused = true
        notifyProgress(ctx.applicationContext, "Paused (${batchDone.get()}/${batchTotal.get()})", 0, false, force = true)
    }
    fun resumeDownloads(ctx: Context) {
        isPaused = false
        notifyProgress(ctx.applicationContext, "Resuming...", 0, false, force = true)
    }
    fun cancelDownloads(ctx: Context) {
        cancelGen.incrementAndGet()
        isPaused = false
        jobs.values.filter { it.kind == "music" && (it.status == "downloading" || it.status == "queued") }.forEach { it.status = "cancelled" }
        activeCount.set(0); batchTotal.set(0); batchDone.set(0); batchFailed.set(0)
        runCatching { ensureChannel(ctx.applicationContext).cancel(NOTIF_ID) }
    }

    fun getJob(jobId: String): DownloadJob? = jobs[jobId]
    fun activeJobs(kind: String): List<DownloadJob> = jobs.values
        .filter { it.kind == kind && (it.status == "downloading" || it.status == "queued") }
        .sortedBy { if (it.status == "downloading") 0 else 1 }

    fun enqueueBatch(ctx: Context, tracks: List<Track>): Int {
        val appCtx = ctx.applicationContext
        val existingActive = jobs.values.filter { it.kind == "music" && (it.status == "downloading" || it.status == "queued") }.map { it.videoId }.toSet()
        val toQueue = tracks.distinctBy { it.id }.filter { it.id.isNotBlank() && getOfflineFile(appCtx, it.id) == null && it.id !in existingActive }
        if (toQueue.isEmpty()) return 0
        if (jobs.size > 200) jobs.entries.removeIf { it.value.status == "done" || it.value.status == "error" }
        if (activeCount.get() == 0) { batchTotal.set(0); batchDone.set(0); batchFailed.set(0) }
        activeCount.addAndGet(toQueue.size)
        batchTotal.addAndGet(toQueue.size)
        val queuedJobs = toQueue.map { t ->
            val mjId = "mj_" + jobSeq.incrementAndGet()
            val j = DownloadJob(mjId, t.id, t.title, t.artist, "music", 0, "queued")
            jobs[mjId] = j
            t to j
        }
        notifyProgress(appCtx, queuedJobs.first().first.title, 0, false, force = true)
        isPaused = false
        val myGen = cancelGen.get()
        queuedJobs.forEach { (t, j) ->
            bgExec.submit { kotlinx.coroutines.runBlocking { runQueuedTrack(appCtx, t, j, myGen) } }
        }
        return toQueue.size
    }

    private suspend fun runQueuedTrack(ctx: Context, track: Track, mJob: DownloadJob, myGen: Int) {
        while (isPaused && myGen == cancelGen.get()) { Thread.sleep(300) }
        if (myGen != cancelGen.get() || mJob.status == "cancelled") return
        mJob.status = "downloading"; mJob.percent = 2
        val tmp = File(offlineDir(ctx), "${track.id}.part")
        val dst = File(offlineDir(ctx), "${track.id}.m4a")
        var ok = false
        try {
            if (getOfflineFile(ctx, track.id) != null) {
                val withCov = ensureOfflineCover(ctx, track)
                val cur = listTracks(ctx)
                if (cur.none { it.id == track.id } || cur.any { it.id == track.id && it.thumb != withCov.thumb }) {
                    saveIndex(ctx, listOf(withCov) + cur.filterNot { it.id == track.id })
                }
                ok = true
            } else {
                val res = InnerTube.resolveAudioUrl(track.id)
                val url = res.url ?: throw Exception(res.error ?: "No stream URL")
                val ua = res.userAgent ?: "Mozilla/5.0"
                val chunkSize = 1024L * 1024L
                var offset = 0L; var totalBytes = -1L; var done = false
                val buf = ByteArray(32768)
                FileOutputStream(tmp).use { fos ->
                    while (!done && (totalBytes < 0 || offset < totalBytes)) {
                        while (isPaused && myGen == cancelGen.get()) { Thread.sleep(300) }
                        if (myGen != cancelGen.get()) throw Exception("Cancelled")
                        val end = if (totalBytes > 0) minOf(offset + chunkSize - 1, totalBytes - 1) else (offset + chunkSize - 1)
                        val req = Request.Builder().url(url).header("User-Agent", ua).header("Range", "bytes=$offset-$end").build()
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
                                    fos.write(buf, 0, n); offset += n; chunkRead += n
                                    val pct = if (totalBytes > 0) ((offset * 100L) / totalBytes).toInt() else -1
                                    if (pct >= 0) mJob.percent = pct.coerceIn(1, 99)
                                    notifyProgress(ctx, track.title, pct, false)
                                }
                            }
                            if (chunkRead == 0L || resp.code == 200) done = true
                        }
                    }
                }
                if (tmp.length() > 1024) {
                    tmp.renameTo(dst)
                    val withCov = ensureOfflineCover(ctx, track)
                    saveIndex(ctx, listOf(withCov) + listTracks(ctx).filterNot { it.id == track.id })
                    ok = true
                    LocalBridgeServer.log("Offline saved: ${track.title} (${dst.length() / 1024} KB)")
                } else tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete(); mJob.error = e.message ?: "Download failed"
            LocalBridgeServer.log("Offline error (${track.id}): ${mJob.error}")
        } finally {
            mJob.percent = if (ok) 100 else 0
            mJob.status = if (ok) "done" else "error"
            if (ok) { batchDone.incrementAndGet(); savedVersion.incrementAndGet() } else if (mJob.status != "cancelled") { batchFailed.incrementAndGet() }
            val rem = activeCount.decrementAndGet()
            if (rem <= 0) { notifyProgress(ctx, track.title, 100, true, force = true); activeCount.set(0) }
        }
    }

    fun offlineVideoDir(ctx: Context): File = File(ctx.filesDir, "offline_videos").apply { mkdirs() }
    private fun videoIndexFile(ctx: Context): File = File(ctx.filesDir, "offline_videos_index.json")

    fun getOfflineVideoFile(ctx: Context, vid: String): File? {
        val f = File(offlineVideoDir(ctx), "$vid.mp4")
        return if (f.exists() && f.length() > 4096) f else null
    }

    fun listOfflineVideos(ctx: Context): List<OfflineVideo> = synchronized(lock) {
        val f = videoIndexFile(ctx)
        if (!f.exists()) return emptyList()
        runCatching { json.decodeFromString<List<OfflineVideo>>(f.readText()) }.getOrDefault(emptyList())
            .filter { getOfflineVideoFile(ctx, it.id) != null }
    }

    private fun saveVideoIndex(ctx: Context, list: List<OfflineVideo>) = synchronized(lock) {
        videoIndexFile(ctx).writeText(json.encodeToString(list.distinctBy { it.id }))
    }

    fun deleteOfflineVideo(ctx: Context, vid: String): Boolean {
        File(offlineVideoDir(ctx), "$vid.mp4").delete()
        saveVideoIndex(ctx, listOfflineVideos(ctx).filterNot { it.id == vid })
        return true
    }

    private fun notifyVideoProgress(ctx: Context, title: String, pct: Int, done: Boolean, err: String? = null) {
        val nm = ensureChannel(ctx)
        val b = NotificationCompat.Builder(ctx, CH_ID).setOnlyAlertOnce(true)
            .setSmallIcon(if (done) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_download)
        when {
            err != null -> b.setContentTitle("Video download failed").setContentText("$title: $err").setOngoing(false).setAutoCancel(true)
            done -> b.setContentTitle("Downloaded video").setContentText(title).setOngoing(false).setAutoCancel(true).setProgress(0, 0, false)
            else -> b.setContentTitle("Downloading video ($pct%)").setContentText(title).setOngoing(true).setProgress(100, pct.coerceIn(0, 100), pct < 0)
        }
        runCatching { nm.notify(NOTIF_ID_VIDEO, b.build()) }
    }

    fun startVideoDownload(ctx: Context, videoId: String, title: String, author: String, quality: Int, target: String): String {
        val appCtx = ctx.applicationContext
        isVideoPaused = false
        val myVGen = videoCancelGen.get()
        val jid = "vj_" + jobSeq.incrementAndGet()
        val job = DownloadJob(jid, videoId, title, author, "video", 2, "downloading")
        jobs[jid] = job
        notifyVideoProgress(appCtx, title, 2, false)
        Thread {
            val tmp = File(offlineVideoDir(appCtx), "$videoId.part")
            val dst = File(offlineVideoDir(appCtx), "$videoId.mp4")
            try {
                val pb = kotlinx.coroutines.runBlocking { InnerTube.fetchVideoPlayback(videoId) }
                    ?: throw Exception("Could not resolve video")
                val picked = pb.qualities.filter { !it.adaptive }.maxByOrNull { it.height }
                    ?: pb.qualities.minByOrNull { kotlin.math.abs(it.height - quality) }
                    ?: pb.qualities.first()
                val chunkSize = 1024L * 1024L
                var offset = 0L; var totalBytes = -1L; var done = false
                var lastUi = 0L
                val buf = ByteArray(32768)
                FileOutputStream(tmp).use { fos ->
                    while (!done && (totalBytes < 0 || offset < totalBytes)) {
                        while (isVideoPaused && myVGen == videoCancelGen.get() && job.status != "cancelled") { Thread.sleep(300) }
                        if (myVGen != videoCancelGen.get() || job.status == "cancelled") throw Exception("__CANCELLED__")
                        val end = if (totalBytes > 0) minOf(offset + chunkSize - 1, totalBytes - 1) else (offset + chunkSize - 1)
                        val req = Request.Builder().url(picked.url).header("User-Agent", pb.ua).header("Range", "bytes=$offset-$end").build()
                        ReTubeApp.http.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build().newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful && resp.code != 206) throw Exception("HTTP ${resp.code}")
                            if (totalBytes < 0) {
                                val cr = resp.header("Content-Range") ?: ""
                                totalBytes = cr.substringAfter("/", "").toLongOrNull() ?: resp.body?.contentLength() ?: -1L
                                if (totalBytes > 0) job.totalStr = String.format(java.util.Locale.US, "%.1f MB", totalBytes / 1048576.0)
                            }
                            var readChunk = 0L
                            resp.body?.byteStream()?.use { ins ->
                                while (true) {
                                    while (isVideoPaused && myVGen == videoCancelGen.get() && job.status != "cancelled") { Thread.sleep(300) }
                                    if (myVGen != videoCancelGen.get() || job.status == "cancelled") throw Exception("__CANCELLED__")
                                    val n = ins.read(buf); if (n <= 0) break
                                    fos.write(buf, 0, n); offset += n; readChunk += n
                                    val pct = if (totalBytes > 0) ((offset * 100L) / totalBytes).toInt().coerceIn(1, 99) else 50
                                    job.percent = pct
                                    val now = System.currentTimeMillis()
                                    if (now - lastUi > 400L) { lastUi = now; notifyVideoProgress(appCtx, title, pct, false) }
                                }
                            }
                            if (readChunk == 0L || resp.code == 200) done = true
                        }
                    }
                }
                if (tmp.length() < 4096) throw Exception("Empty video file")
                tmp.renameTo(dst)
                val sizeMb = String.format(java.util.Locale.US, "%.1f MB", dst.length() / 1048576.0)
                saveVideoIndex(appCtx, listOf(OfflineVideo(videoId, title, author, picked.label, sizeMb, "https://i.ytimg.com/vi/$videoId/hqdefault.jpg")) + listOfflineVideos(appCtx))
                job.percent = 100; job.status = "done"; job.totalStr = sizeMb
                notifyVideoProgress(appCtx, title, 100, true)
                LocalBridgeServer.log("Offline video saved: $title ($sizeMb)")
            } catch (e: Exception) {
                tmp.delete()
                if (e.message == "__CANCELLED__" || job.status == "cancelled") {
                    job.status = "cancelled"
                    runCatching { ensureChannel(appCtx).cancel(NOTIF_ID_VIDEO) }
                    LocalBridgeServer.log("Offline video cancelled ($videoId)")
                } else {
                    job.status = "error"; job.error = e.message ?: "Download failed"
                    notifyVideoProgress(appCtx, title, 0, false, job.error)
                    LocalBridgeServer.log("Offline video error ($videoId): ${job.error}")
                }
            }
        }.start()
        return jid
    }

    fun offlineDir(ctx: Context): File = File(ctx.filesDir, "offline").apply { mkdirs() }
    private fun indexFile(ctx: Context): File = File(ctx.filesDir, "offline_index.json")

    private val audioExts = listOf("m4a", "mp3", "flac", "ogg", "wav", "opus")
    fun offlineCoverDir(ctx: Context): File = File(offlineDir(ctx), "covers").apply { mkdirs() }
    fun getOfflineCoverFile(ctx: Context, vid: String): File? {
        val f = File(offlineCoverDir(ctx), "$vid.jpg")
        return if (f.exists() && f.length() > 128) f else null
    }
    fun getOfflineFile(ctx: Context, vid: String): File? {
        val dir = offlineDir(ctx)
        for (ext in audioExts) {
            val f = File(dir, "$vid.$ext")
            if (f.exists() && f.length() > 1024) return f
        }
        return null
    }
    fun getOfflineMime(file: File): String = when (file.extension.lowercase()) {
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/mp4"
    }
    fun importLocalTrack(ctx: Context, fileName: String, bytes: ByteArray): Pair<Track?, String?> {
        if (bytes.size < 1024) return null to "File too small"
        val rawExt = fileName.substringAfterLast('.', "").lowercase()
        val ext = if (rawExt in audioExts) rawExt else "mp3"
        val id = "loc_" + System.currentTimeMillis().toString(36) + "_" + (100..999).random()
        val dst = File(offlineDir(ctx), "$id.$ext")
        return try {
            dst.writeBytes(bytes)
            val mmr = android.media.MediaMetadataRetriever()
            var title = fileName.substringBeforeLast('.').ifBlank { "Local Track" }
            var artist = "Local Audio"
            var durStr = ""
            var thumb = ""
            try {
                mmr.setDataSource(dst.absolutePath)
                mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim()?.takeIf { it.isNotBlank() }?.let { title = it }
                (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                    ?.trim()?.takeIf { it.isNotBlank() }?.let { artist = it }
                mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { ms ->
                    val sec = (ms / 1000L).coerceAtLeast(0L)
                    durStr = "${sec / 60}:${"%02d".format(sec % 60)}"
                }
                mmr.embeddedPicture?.takeIf { it.size > 128 }?.let { pic ->
                    File(offlineCoverDir(ctx), "$id.jpg").writeBytes(pic)
                    thumb = "/api/offline/cover/$id"
                }
            } catch (_: Exception) {
            } finally {
                runCatching { mmr.release() }
            }
            val tr = Track(id, title, artist, thumb, durStr)
            saveIndex(ctx, listOf(tr) + listTracks(ctx))
            savedVersion.incrementAndGet()
            LocalBridgeServer.log("Imported local track: $title — $artist ($ext, ${bytes.size / 1024} KB)")
            tr to null
        } catch (e: Exception) {
            dst.delete()
            null to (e.message ?: "Import failed")
        }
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
        audioExts.forEach { File(offlineDir(ctx), "$vid.$it").delete() }; File(offlineCoverDir(ctx), "$vid.jpg").delete()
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
            val failed = batchFailed.get()
            b.setContentTitle(if (total > 1) "Downloaded $finished/$total" + (if (failed > 0) " ($failed failed)" else "") else if (failed > 0) "Download failed: $title" else "Downloaded: $title")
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
            val withCov = ensureOfflineCover(ctx, track)
            val cur = listTracks(ctx)
            if (cur.none { it.id == track.id } || cur.any { it.id == track.id && it.thumb != withCov.thumb }) {
                saveIndex(ctx, listOf(withCov) + cur.filterNot { it.id == track.id })
            }
            return true to null
        }
        if (activeCount.getAndIncrement() == 0) {
            batchTotal.set(0); batchDone.set(0)
        }
        batchTotal.incrementAndGet()
        val mjId = "mj_" + jobSeq.incrementAndGet()
        val mJob = DownloadJob(mjId, track.id, track.title, track.artist, "music", 2, "downloading")
        jobs[mjId] = mJob
        notifyProgress(ctx, track.title, 0, false, force = true)
        val tmp = File(offlineDir(ctx), "${track.id}.part")
        val dst = File(offlineDir(ctx), "${track.id}.m4a")
        var ok = false
        var err: String? = null
        try {
            val res = InnerTube.resolveAudioUrl(track.id)
            val url = res.url ?: throw Exception(res.error ?: "No stream URL")
            val ua = res.userAgent ?: "Mozilla/5.0"
            val chunkSize = 1024L * 1024L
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
                                if (pct >= 0) mJob.percent = pct.coerceIn(1, 99)
                                notifyProgress(ctx, track.title, pct, false)
                            }
                        }
                        if (chunkRead == 0L || resp.code == 200) done = true
                    }
                }
            }
            if (tmp.length() > 1024) {
                tmp.renameTo(dst)
                val withCov = ensureOfflineCover(ctx, track)
                saveIndex(ctx, listOf(withCov) + listTracks(ctx).filterNot { it.id == track.id })
                ok = true
                LocalBridgeServer.log("Offline saved: ${track.title} (${dst.length() / 1024} KB)")
            } else {
                tmp.delete(); err = "Empty file"
            }
        } catch (e: Exception) {
            tmp.delete(); err = e.message ?: "Download failed"
            LocalBridgeServer.log("Offline error (${track.id}): $err")
        } finally {
            mJob.percent = if (ok) 100 else 0
            mJob.status = if (ok) "done" else "error"
            if (ok) batchDone.incrementAndGet()
            val rem = activeCount.decrementAndGet()
            if (rem <= 0) {
                notifyProgress(ctx, track.title, 100, true, force = true)
                activeCount.set(0)
            }
        }
        return ok to err
    }

    fun ensureOfflineCover(ctx: Context, track: Track): Track {
        if (getOfflineCoverFile(ctx, track.id) != null) {
            return track.copy(thumb = "/api/offline/cover/${track.id}")
        }
        val candidates = mutableListOf<String>()
        if (track.thumb.startsWith("http://") || track.thumb.startsWith("https://")) {
            candidates.add(track.thumb)
        }
        if (!track.id.startsWith("loc_")) {
            candidates.add("https://i.ytimg.com/vi/${track.id}/hqdefault.jpg")
            candidates.add("https://i.ytimg.com/vi/${track.id}/mqdefault.jpg")
        }
        val dst = File(offlineCoverDir(ctx), "${track.id}.jpg")
        for (u in candidates.distinct()) {
            try {
                val req = Request.Builder().url(u)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                    .build()
                ReTubeApp.http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val bytes = r.body?.bytes() ?: return@use
                    if (bytes.size > 128) {
                        val head = String(bytes, 0, minOf(bytes.size, 32), Charsets.ISO_8859_1).trim().lowercase()
                        if (!head.startsWith("<!doc") && !head.startsWith("<html")) {
                            dst.writeBytes(bytes)
                            return track.copy(thumb = "/api/offline/cover/${track.id}")
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        return track
    }

    fun isAudioFileHealthy(file: File): Boolean {
        if (!file.exists() || file.length() < 16384L) return false
        val ex = android.media.MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            var audioIdx = -1
            var durUs = -1L
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioIdx = i
                    if (fmt.containsKey(android.media.MediaFormat.KEY_DURATION)) {
                        durUs = fmt.getLong(android.media.MediaFormat.KEY_DURATION)
                    }
                    break
                }
            }
            if (audioIdx < 0) return false
            if (durUs in 0L..2_999_999L) return false
            ex.selectTrack(audioIdx)
            val buf = java.nio.ByteBuffer.allocate(16384)
            val s1 = ex.readSampleData(buf, 0)
            if (s1 <= 0) return false
            if (ex.advance()) {
                buf.clear()
                if (ex.readSampleData(buf, 0) <= 0) return false
            }
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { ex.release() }
        }
    }

    fun scanAndRepairOffline(ctx: Context): String {
        val appCtx = ctx.applicationContext
        val tracks = listTracks(appCtx)
        var coversFixed = 0
        val brokenTracks = mutableListOf<Track>()
        val healthyTracks = mutableListOf<Track>()

        for (t in tracks) {
            val hadCover = getOfflineCoverFile(appCtx, t.id) != null
            val withCov = if (!hadCover && !t.id.startsWith("loc_")) {
                val res = ensureOfflineCover(appCtx, t)
                if (getOfflineCoverFile(appCtx, t.id) != null) coversFixed++
                res
            } else if (hadCover && t.thumb != "/api/offline/cover/${t.id}") {
                t.copy(thumb = "/api/offline/cover/${t.id}")
            } else {
                t
            }

            val f = getOfflineFile(appCtx, t.id)
            val healthy = if (t.id.startsWith("loc_")) (f != null) else (f != null && isAudioFileHealthy(f))
            if (!healthy && !t.id.startsWith("loc_")) {
                audioExts.forEach { File(offlineDir(appCtx), "${t.id}.$it").delete() }
                brokenTracks.add(withCov)
                LocalBridgeServer.log("Repair: broken offline track detected -> ${t.title} (${t.id})")
            } else {
                healthyTracks.add(withCov)
            }
        }

        saveIndex(appCtx, healthyTracks)
        savedVersion.incrementAndGet()
        val requeued = if (brokenTracks.isNotEmpty()) enqueueBatch(appCtx, brokenTracks) else 0
        val titlesJson = brokenTracks.joinToString(",") { "\"" + it.title.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" }
        LocalBridgeServer.log("Repair scan done: scanned=${tracks.size}, broken=${brokenTracks.size}, requeued=$requeued, covers_fixed=$coversFixed")
        return """{"ok":true,"scanned":${tracks.size},"broken":${brokenTracks.size},"requeued":$requeued,"covers_fixed":$coversFixed,"broken_titles":[$titlesJson]}"""
    }
}
