package com.retube.nativeapp

import android.content.Context
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object LocalBridgeServer {
    @Volatile var port: Int = 0
        private set
    @Volatile private var started = false
    private val pool = Executors.newCachedThreadPool()
    private val streamCache = ConcurrentHashMap<String, Triple<String, String, Long>>()
    private val videoCache = ConcurrentHashMap<String, Triple<String, String, Long>>()
    private val proxyMap = ConcurrentHashMap<String, Triple<String, String, String>>()
    private val proxySeq = java.util.concurrent.atomic.AtomicInteger(0)

    fun registerProxyUrl(url: String, ua: String, mime: String = "video/mp4"): String {
        val id = "p" + proxySeq.incrementAndGet()
        proxyMap[id] = Triple(url, ua, mime)
        if (proxyMap.size > 200) proxyMap.keys.take(50).forEach { proxyMap.remove(it) }
        return "/api/vproxy/$id"
    }
    private lateinit var api: BridgeApi
    private val logBuf = java.util.concurrent.ConcurrentLinkedDeque<String>()

    fun log(msg: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        logBuf.addLast("[$ts] $msg")
        while (logBuf.size > 500) logBuf.pollFirst()
    }

    fun dumpLogs(): String = if (logBuf.isEmpty()) "ReTube Native log is empty." else logBuf.joinToString("\n")


    @Synchronized
    fun ensureStarted(ctx: Context): Int {
        if (started && port > 0) return port
        val appCtx = ctx.applicationContext
        api = BridgeApi(appCtx)
        val server = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 19807), 64)
            }
        } catch (_: Exception) {
            ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        }
        port = server.localPort
        started = true
        Thread {
            while (true) {
                try {
                    val sock = server.accept()
                    pool.execute { handle(appCtx, sock) }
                } catch (_: Exception) {}
            }
        }.apply { isDaemon = true; start() }
        return port
    }

    fun onGoogleCookie(cookie: String) {
        if (::api.isInitialized) api.saveCookie(cookie)
    }

    private fun handle(ctx: Context, sock: Socket) {
        sock.use { s ->
            s.soTimeout = 20000
            val inp = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val reqLine = readLine(inp) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawTarget = parts[1]
            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
            val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(inp) ?: break
                if (line.isEmpty()) break
                val ci = line.indexOf(':')
                if (ci > 0) headers[line.substring(0, ci).trim().lowercase()] = line.substring(ci + 1).trim()
            }
            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
            val bodyBytes = if (contentLen > 0) readExact(inp, contentLen) else ByteArray(0)
            val bodyStr = String(bodyBytes, Charsets.UTF_8)

            when {
                path == "/" || path == "/index.html" -> serveAsset(ctx, out, "index.html", "text/html; charset=utf-8")
                path == "/video" -> serveAsset(ctx, out, "mytube.html", "text/html; charset=utf-8")
                path.startsWith("/mt/api/") -> {
                    val (code, json) = runBlocking { api.dispatchMyTube(method, path.removePrefix("/mt"), query, bodyStr) }
                    sendJson(out, code, json)
                }
                path.startsWith("/api/video/stream/") -> serveVideoStream(out, path.removePrefix("/api/video/stream/"), headers["range"])
                path.startsWith("/api/vproxy/") -> serveProxyUrl(out, path.removePrefix("/api/vproxy/"), headers["range"], method == "HEAD")
                path == "/api/profile/upload_avatar" -> handleImageUpload(out, headers["content-type"] ?: "", bodyBytes, isAvatar = true)
                path == "/api/stickers/upload" -> handleImageUpload(out, headers["content-type"] ?: "", bodyBytes, isAvatar = false)
                path == "/api/offline/import" -> handleLocalAudioImport(ctx, out, headers["content-type"] ?: "", bodyBytes)
                path.startsWith("/api/offline/cover/") -> {
                    val cid = path.removePrefix("/api/offline/cover/").substringBefore("?")
                    val cf = OfflineManager.getOfflineCoverFile(ctx, cid)
                    if (cf != null) sendBytes(out, 200, "image/jpeg", cf.readBytes()) else sendJson(out, 404, """{"error":"No cover"}""")
                }
                path.startsWith("/assets/") -> serveAsset(ctx, out, path.removePrefix("/assets/"), mimeFor(path))
                path.startsWith("/api/stream/") -> serveStream(ctx, out, path.removePrefix("/api/stream/"), headers["range"], method == "HEAD")
                path.startsWith("/api/prefetch/") -> {
                    val vid = path.removePrefix("/api/prefetch/")
                    pool.execute { resolveCached(vid) }
                    sendJson(out, 200, """{"ok":true}""")
                }
                path == "/api/img_proxy" -> serveImgProxy(out, query["url"] ?: "")
                path == "/api/debug/log" -> {
                    val data = dumpLogs().toByteArray(Charsets.UTF_8)
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Disposition: attachment; filename=\"retube_native_debug.log\"\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray(Charsets.UTF_8)); out.write(data); out.flush()
                }
                path.startsWith("/api/") -> {
                    val (code, json) = runBlocking { api.dispatch(method, path, query, bodyStr) }
                    sendJson(out, code, json)
                }
                else -> sendJson(out, 404, """{"error":"Not found"}""")
            }
        }
    }

    private val resolveLocks = ConcurrentHashMap<String, Any>()
    private val streamClientTag = ConcurrentHashMap<String, String>()

    private fun resolveCached(vid: String, forceFresh: Boolean = false, skipClients: Set<String> = emptySet()): Pair<String, String>? {
        val lock = resolveLocks.computeIfAbsent(vid) { Any() }
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (!forceFresh) { streamCache[vid]?.let { (u, ua, exp) -> if (now < exp) return u to ua } }
            val res = runBlocking { InnerTube.resolveAudioUrl(vid, skipClients) }
            val u = res.url ?: return null
            val ua = res.userAgent ?: "Mozilla/5.0"
            streamCache[vid] = Triple(u, ua, now + 90L * 60L * 1000L)
            res.error?.let { streamClientTag[vid] = it }
            return u to ua
        }
    }

    private fun serveStream(ctx: Context, out: OutputStream, vid: String, rangeHeader: String?, isHead: Boolean = false) {
        OfflineManager.getOfflineFile(ctx, vid)?.let { f ->
            try {
                val len = f.length()
                var start = 0L; var end = len - 1
                var partial = false
                if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
                    val parts = rangeHeader.removePrefix("bytes=").split("-")
                    start = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                    end = parts.getOrNull(1)?.toLongOrNull() ?: (len - 1)
                    if (end >= len) end = len - 1
                    partial = true
                }
                val chunk = (end - start + 1).coerceAtLeast(0)
                val hdr = buildString {
                    append("HTTP/1.1 ${if (partial) "206 Partial Content" else "200 OK"}\r\n")
                    append("Content-Type: ${OfflineManager.getOfflineMime(f)}\r\nAccept-Ranges: bytes\r\nContent-Length: $chunk\r\n")
                    if (partial) append("Content-Range: bytes $start-$end/$len\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(hdr.toByteArray(Charsets.UTF_8))
                java.io.RandomAccessFile(f, "r").use { raf ->
                    raf.seek(start)
                    val buf = ByteArray(16384); var left = chunk
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n); left -= n
                    }
                }
                out.flush()
                return
            } catch (_: Exception) {}
        }
        val triedClients = mutableSetOf<String>()
        for (attempt in 0..2) {
            val resolved = resolveCached(vid, forceFresh = (attempt > 0), skipClients = triedClients)
            if (resolved == null) break
            val (url, ua) = resolved
            val ok = streamChunkedUrl(out, "aud:$vid", url, ua, "audio/mp4", rangeHeader, isHead, 512L * 1024L, allowRetry = (attempt < 2))
            if (ok) return
            streamClientTag[vid]?.let { triedClients.add(it) }
            streamCache.remove(vid)
        }
        sendJson(out, 502, """{"error":"Stream resolve failed"}""")
    }

    private fun serveImgProxy(out: OutputStream, url: String) {
        if (!url.startsWith("http")) { sendJson(out, 400, """{"error":"bad url"}"""); return }
        try {
            val req = Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .build()
            ReTubeApp.http.newCall(req).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val ct = resp.header("Content-Type") ?: "image/png"
                sendBytes(out, resp.code, ct, bytes)
            }
        } catch (_: Exception) { sendJson(out, 502, """{"error":"proxy failed"}""") }
    }

    private fun serveAsset(ctx: Context, out: OutputStream, assetPath: String, mime: String) {
        try {
            val clean = URLDecoder.decode(assetPath, "UTF-8").trimStart('/')
            val bytes = ctx.assets.open(clean).use { it.readBytes() }
            sendBytes(out, 200, mime, bytes)
        } catch (_: Exception) { sendJson(out, 404, """{"error":"asset not found"}""") }
    }

    private fun sendJson(out: OutputStream, code: Int, json: String) = sendBytes(out, code, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))

    private fun sendBytes(out: OutputStream, code: Int, mime: String, data: ByteArray) {
        val hdr = "HTTP/1.1 $code OK\r\nContent-Type: $mime\r\nContent-Length: ${data.size}\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store, no-cache, must-revalidate\r\nConnection: close\r\n\r\n"
        out.write(hdr.toByteArray(Charsets.UTF_8)); out.write(data); out.flush()
    }

    private fun readLine(inp: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = inp.read(); if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("UTF-8")
    }

    private fun readExact(inp: BufferedInputStream, len: Int): ByteArray {
        val out = ByteArray(len); var off = 0
        while (off < len) { val n = inp.read(out, off, len - off); if (n <= 0) break; off += n }
        return out
    }

    private fun parseQuery(q: String): Map<String, String> = q.split("&").mapNotNull { kv ->
        val p = kv.split("=", limit = 2)
        if (p[0].isBlank()) null else URLDecoder.decode(p[0], "UTF-8") to URLDecoder.decode(p.getOrElse(1) { "" }, "UTF-8")
    }.toMap()

    private fun mimeFor(path: String): String = when (path.substringAfterLast('.').lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "js", "mjs" -> "application/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "jpg", "jpeg" -> "image/jpeg"
        "ico" -> "image/x-icon"
        "wav" -> "audio/wav"
        else -> "application/octet-stream"
    }

    private fun resolveVideoCached(vid: String): Pair<String, String>? {
        val now = System.currentTimeMillis()
        videoCache[vid]?.let { (u, ua, exp) -> if (now < exp) return u to ua }
        val res = runBlocking { InnerTube.resolveVideoUrl(vid) }
        val u = res.url ?: return null
        val ua = res.userAgent ?: "Mozilla/5.0"
        videoCache[vid] = Triple(u, ua, now + 90L * 60L * 1000L)
        return u to ua
    }

    private fun serveVideoStream(out: OutputStream, vid: String, rangeHeader: String?) {
        val resolved = resolveVideoCached(vid)
        if (resolved == null) { sendJson(out, 502, """{"error":"Video stream resolve failed"}"""); return }
        val (url, ua) = resolved
        val rb = Request.Builder().url(url).header("User-Agent", ua)
        if (!rangeHeader.isNullOrBlank()) rb.header("Range", rangeHeader)
        try {
            ReTubeApp.http.newCall(rb.build()).execute().use { resp ->
                val status = resp.code
                val ct = resp.header("Content-Type") ?: "video/mp4"
                val cl = resp.header("Content-Length")
                val cr = resp.header("Content-Range")
                val sb = StringBuilder()
                sb.append("HTTP/1.1 $status ${if (status == 206) "Partial Content" else "OK"}\r\n")
                sb.append("Content-Type: $ct\r\nAccept-Ranges: bytes\r\nConnection: close\r\n")
                if (cl != null) sb.append("Content-Length: $cl\r\n")
                if (cr != null) sb.append("Content-Range: $cr\r\n")
                sb.append("\r\n")
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
                resp.body?.byteStream()?.use { stream ->
                    val buf = ByteArray(32768)
                    while (true) { val n = stream.read(buf); if (n <= 0) break; out.write(buf, 0, n) }
                }
                out.flush()
            }
        } catch (_: Exception) {}
    }

    private val streamHttp by lazy {
        ReTubeApp.http.newBuilder()
            .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun serveProxyUrl(out: OutputStream, token: String, rangeHeader: String?, isHead: Boolean = false) {
        val item = proxyMap[token]
        if (item == null) { sendJson(out, 404, """{"error":"expired"}"""); return }
        val (url, ua, fallbackMime) = item
        streamChunkedUrl(out, token, url, ua, fallbackMime, rangeHeader, isHead, 4L * 1024L * 1024L)
    }

    private fun streamChunkedUrl(
        out: OutputStream,
        tag: String,
        url: String,
        ua: String,
        fallbackMime: String,
        rangeHeader: String?,
        isHead: Boolean,
        chunkSize: Long,
        allowRetry: Boolean = false
    ): Boolean {
        val clen = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        var start = 0L
        var reqEnd: Long? = null
        if (!rangeHeader.isNullOrBlank()) {
            val m = Regex("bytes=(\\d+)-(\\d*)").find(rangeHeader)
            if (m != null) {
                start = m.groupValues[1].toLongOrNull() ?: 0L
                reqEnd = m.groupValues[2].toLongOrNull()
            }
        }
        val isGv = url.contains("googlevideo.com/videoplayback", ignoreCase = true)

        fun buildHeaderRangeReq(from: Long, to: Long): Request {
            return Request.Builder().url(url)
                .header("User-Agent", ua)
                .header("Accept", "*/*")
                .header("Range", "bytes=$from-$to")
                .build()
        }

        if (isGv && clen > 0L && start < clen) {
            val finalEnd = if (reqEnd != null) minOf(reqEnd, clen - 1L) else (clen - 1L)
            val totalToSend = (finalEnd - start + 1L).coerceAtLeast(0L)
            try {
                val firstEnd = minOf(start + chunkSize - 1L, finalEnd)
                streamHttp.newCall(buildHeaderRangeReq(start, firstEnd)).execute().use { firstResp ->
                    if (firstResp.code !in 200..299) {
                        log("stream $tag chunk0 HTTP ${firstResp.code} (clen=$clen)")
                        if (tag.startsWith("aud:")) streamCache.remove(tag.removePrefix("aud:"))
                        if (allowRetry) return false
                        sendJson(out, firstResp.code, """{"error":"upstream ${firstResp.code}"}""")
                        return true
                    }
                    val ct = firstResp.header("Content-Type")?.takeIf { !it.startsWith("text/") } ?: fallbackMime
                    val isPartial = !rangeHeader.isNullOrBlank() || start > 0L || finalEnd < clen - 1L
                    val sb = StringBuilder()
                    sb.append("HTTP/1.1 ${if (isPartial) "206 Partial Content" else "200 OK"}\r\n")
                    sb.append("Content-Type: $ct\r\nAccept-Ranges: bytes\r\nAccess-Control-Allow-Origin: *\r\n")
                    sb.append("Content-Length: $totalToSend\r\n")
                    if (isPartial) sb.append("Content-Range: bytes $start-$finalEnd/$clen\r\n")
                    sb.append("Connection: close\r\n\r\n")
                    out.write(sb.toString().toByteArray(Charsets.UTF_8))
                    if (isHead) { out.flush(); return true }

                    val buf = ByteArray(65536)
                    var written = 0L
                    firstResp.body?.byteStream()?.use { stream ->
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            written += n
                        }
                    }
                    out.flush()

                    var pos = start + written
                    while (pos <= finalEnd) {
                        val cEnd = minOf(pos + chunkSize - 1L, finalEnd)
                        var got = 0L
                        streamHttp.newCall(buildHeaderRangeReq(pos, cEnd)).execute().use { cr ->
                            if (cr.code !in 200..299) {
                                log("stream $tag chunk@$pos HTTP ${cr.code}")
                                return true
                            }
                            cr.body?.byteStream()?.use { stream ->
                                while (true) {
                                    val n = stream.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    got += n
                                }
                            }
                        }
                        out.flush()
                        if (got <= 0L) break
                        pos += got
                    }
                }
                return true
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                if (!msg.contains("Broken pipe", true) && !msg.contains("Connection reset", true) && !msg.contains("Socket closed", true)) {
                    log("stream $tag err: $msg")
                }
                return true
            }
        }

        val rb = Request.Builder().url(url).header("User-Agent", ua).header("Accept", "*/*")
        if (!rangeHeader.isNullOrBlank()) rb.header("Range", rangeHeader)
        try {
            streamHttp.newCall(rb.build()).execute().use { r ->
                val rawCode = r.code
                if (rawCode !in 200..299 && allowRetry) return false
                val ct = r.header("Content-Type")?.takeIf { !it.startsWith("text/") } ?: fallbackMime
                val cl = r.header("Content-Length")
                val cr = r.header("Content-Range")
                val sb = StringBuilder()
                sb.append("HTTP/1.1 $rawCode ${if (rawCode == 206) "Partial Content" else "OK"}\r\n")
                sb.append("Content-Type: $ct\r\nAccept-Ranges: bytes\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n")
                if (cl != null) sb.append("Content-Length: $cl\r\n")
                if (cr != null) sb.append("Content-Range: $cr\r\n")
                sb.append("\r\n")
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
                if (!isHead && rawCode in 200..299) {
                    r.body?.byteStream()?.use { stream ->
                        val buf = ByteArray(65536)
                        while (true) { val n = stream.read(buf); if (n <= 0) break; out.write(buf, 0, n) }
                    }
                }
                out.flush()
            }
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            if (!msg.contains("Broken pipe", true) && !msg.contains("Connection reset", true)) {
                log("stream $tag fallback err: $msg")
            }
        }
        return true
    }

    private fun handleLocalAudioImport(ctx: Context, out: OutputStream, contentType: String, raw: ByteArray) {
        try {
            val boundary = Regex("boundary=([^;\\s]+)").find(contentType)?.groupValues?.get(1)?.trim('"')
                ?: throw Exception("Missing multipart boundary")
            val sep = "--$boundary".toByteArray(Charsets.ISO_8859_1)
            val filePart = extractMultipartFile(raw, sep) ?: throw Exception("No audio file")
            val (fileName, _, fileBytes) = filePart
            val (tr, err) = OfflineManager.importLocalTrack(ctx, fileName, fileBytes)
            if (tr == null) { sendJson(out, 400, """{"ok":false,"error":"${(err ?: "Import failed").replace("\"", "'")}"}"""); return }
            val j = kotlinx.serialization.json.buildJsonObject {
                put("ok", kotlinx.serialization.json.JsonPrimitive(true))
                put("track", kotlinx.serialization.json.buildJsonObject {
                    put("videoId", kotlinx.serialization.json.JsonPrimitive(tr.id))
                    put("title", kotlinx.serialization.json.JsonPrimitive(tr.title))
                    put("artists", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive(tr.artist)) }) })
                    put("thumbnails", kotlinx.serialization.json.buildJsonArray { if (tr.thumb.isNotBlank()) add(kotlinx.serialization.json.buildJsonObject { put("url", kotlinx.serialization.json.JsonPrimitive(tr.thumb)) }) })
                    put("duration", kotlinx.serialization.json.JsonPrimitive(tr.duration))
                    put("offline", kotlinx.serialization.json.JsonPrimitive(true))
                })
            }.toString()
            sendJson(out, 200, j)
        } catch (e: Exception) {
            sendJson(out, 500, """{"ok":false,"error":"${(e.message ?: "Import error").replace("\"", "'")}"}""")
        }
    }

    private fun handleImageUpload(out: OutputStream, contentType: String, raw: ByteArray, isAvatar: Boolean) {
        try {
            val boundary = Regex("boundary=([^;\\s]+)").find(contentType)?.groupValues?.get(1)?.trim('"')
                ?: throw Exception("Missing multipart boundary")
            val sep = "--$boundary".toByteArray(Charsets.ISO_8859_1)
            val filePart = extractMultipartFile(raw, sep) ?: throw Exception("No file in form-data")
            val (fileName, fileMime, fileBytes) = filePart
            val res = uploadToPublicHost(fileName, fileMime, fileBytes)
                ?: throw Exception("All upload hosts failed (check internet/VPN)")
            val (uploaded, hostName) = res
            log("Image uploaded ($fileName via $hostName) -> $uploaded")
            if (isAvatar && ::api.isInitialized) {
                val profJson = runBlocking { api.saveAvatarToCloud(uploaded) }
                if (profJson != null) {
                    sendJson(out, 200, """{"ok":true,"url":"$uploaded","host":"$hostName","profile":$profJson}""")
                    return
                }
            }
            sendJson(out, 200, """{"ok":true,"url":"$uploaded","host":"$hostName"}""")
        } catch (e: Exception) {
            log("Image upload failed: ${e.message}")
            sendJson(out, 500, """{"ok":false,"error":"${(e.message ?: "Upload failed").replace("\"", "'")}"}""")
        }
    }

    private fun indexOfBytes(data: ByteArray, pattern: ByteArray, from: Int): Int {
        outer@ for (i in from..(data.size - pattern.size)) {
            for (j in pattern.indices) if (data[i + j] != pattern[j]) continue@outer
            return i
        }
        return -1
    }

    private fun extractMultipartFile(raw: ByteArray, sep: ByteArray): Triple<String, String, ByteArray>? {
        val headerEnd = "\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        var pos = indexOfBytes(raw, sep, 0)
        while (pos >= 0) {
            val partStart = pos + sep.size
            if (partStart + 2 <= raw.size && raw[partStart] == '-'.code.toByte() && raw[partStart + 1] == '-'.code.toByte()) break
            val next = indexOfBytes(raw, sep, partStart)
            if (next < 0) break
            val hEnd = indexOfBytes(raw, headerEnd, partStart)
            if (hEnd in partStart until next) {
                val hdr = String(raw, partStart, hEnd - partStart, Charsets.UTF_8)
                val fn = Regex("filename=\"([^\"]+)\"").find(hdr)?.groupValues?.get(1)
                if (!fn.isNullOrBlank()) {
                    val ct = Regex("Content-Type:\\s*([^\\r\\n]+)", RegexOption.IGNORE_CASE).find(hdr)?.groupValues?.get(1)?.trim() ?: "image/png"
                    val bodyStart = hEnd + 4
                    val bodyEnd = if (next >= 2 && raw[next - 2] == '\r'.code.toByte() && raw[next - 1] == '\n'.code.toByte()) next - 2 else next
                    return Triple(fn, ct, raw.copyOfRange(bodyStart, bodyEnd))
                }
            }
            pos = next
        }
        return null
    }

    private fun verifyDirectImage(client: okhttp3.OkHttpClient, url: String, ua: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        return runCatching {
            val headReq = Request.Builder().url(url).header("User-Agent", ua).head().build()
            client.newCall(headReq).execute().use { r ->
                val ct = (r.header("Content-Type") ?: "").lowercase()
                if (r.code in 200..299 && (ct.startsWith("image/") || ct.contains("octet-stream"))) return@runCatching true
            }
            val getReq = Request.Builder().url(url).header("User-Agent", ua).get().build()
            client.newCall(getReq).execute().use { r ->
                val ct = (r.header("Content-Type") ?: "").lowercase()
                (r.code in 200..299) && (ct.startsWith("image/") || ct.contains("octet-stream"))
            }
        }.getOrDefault(false)
    }

    private fun uploadToPublicHost(fileName: String, mime: String, bytes: ByteArray): Pair<String, String>? {
        val mt = mime.toMediaType()
        val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
        val ext = when {
            mime.contains("gif", ignoreCase = true) || fileName.endsWith(".gif", ignoreCase = true) -> "gif"
            mime.contains("webp", ignoreCase = true) || fileName.endsWith(".webp", ignoreCase = true) -> "webp"
            mime.contains("jpeg", ignoreCase = true) || mime.contains("jpg", ignoreCase = true) || fileName.endsWith(".jpg", ignoreCase = true) -> "jpg"
            else -> "png"
        }
        val safeName = "avatar.$ext"
        val upClient = ReTubeApp.http.newBuilder()
            .connectTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        log("Uploading $safeName (${bytes.size / 1024} KB, $mime)...")

        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("key", "6d207e02198a847aa98d0a2a901485a5")
                .addFormDataPart("action", "upload").addFormDataPart("format", "json")
                .addFormDataPart("source", safeName, bytes.toRequestBody(mt)).build()
            upClient.newCall(Request.Builder().url("https://freeimage.host/api/1/upload").post(body).header("User-Agent", ua).build()).execute().use { r ->
                val txt = r.body?.string() ?: ""
                val u = Regex("\"url\"\\s*:\\s*\"(https:[^\"]+iili\\.io[^\"]+)\"").find(txt)?.groupValues?.get(1)?.replace("\\/", "/")
                    ?: Regex("\"display_url\"\\s*:\\s*\"(https:[^\"]+)\"").find(txt)?.groupValues?.get(1)?.replace("\\/", "/")
                if (!u.isNullOrBlank() && verifyDirectImage(upClient, u, ua)) return u to "freeimage.host"
                log("freeimage.host skipped: HTTP ${r.code} ${txt.take(120)}")
            }
        }.onFailure { log("freeimage.host err: ${it.message}") }

        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("files[]", safeName, bytes.toRequestBody(mt)).build()
            upClient.newCall(Request.Builder().url("https://pomf2.lain.la/upload.php").post(body).header("User-Agent", ua).build()).execute().use { r ->
                val txt = r.body?.string() ?: ""
                val u = Regex("\"url\"\\s*:\\s*\"(https:[^\"]+)\"").find(txt)?.groupValues?.get(1)?.replace("\\/", "/")
                if (!u.isNullOrBlank() && verifyDirectImage(upClient, u, ua)) return u to "pomf2.lain.la"
                log("pomf2.lain.la skipped: HTTP ${r.code} ${txt.take(120)}")
            }
        }.onFailure { log("pomf2.lain.la err: ${it.message}") }

        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("reqtype", "fileupload")
                .addFormDataPart("fileToUpload", safeName, bytes.toRequestBody(mt)).build()
            upClient.newCall(Request.Builder().url("https://catbox.moe/user/api.php").post(body).header("User-Agent", ua).build()).execute().use { r ->
                val txt = r.body?.string()?.trim() ?: ""
                if (r.isSuccessful && txt.startsWith("https://files.catbox.moe/") && verifyDirectImage(upClient, txt, ua)) {
                    return txt to "catbox.moe"
                }
                log("catbox.moe skipped: HTTP ${r.code} ${txt.take(120)}")
            }
        }.onFailure { log("catbox.moe err: ${it.message}") }

        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("files[]", safeName, bytes.toRequestBody(mt)).build()
            upClient.newCall(Request.Builder().url("https://uguu.se/upload").post(body).header("User-Agent", ua).build()).execute().use { r ->
                val txt = r.body?.string() ?: ""
                val u = Regex("\"url\"\\s*:\\s*\"(https:[^\"]+)\"").find(txt)?.groupValues?.get(1)?.replace("\\/", "/")
                if (!u.isNullOrBlank() && verifyDirectImage(upClient, u, ua)) return u to "uguu.se"
                log("uguu.se skipped: HTTP ${r.code} ${txt.take(120)}")
            }
        }.onFailure { log("uguu.se err: ${it.message}") }

        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", safeName, bytes.toRequestBody(mt)).build()
            upClient.newCall(Request.Builder().url("https://tmpfiles.org/api/v1/upload").post(body).header("User-Agent", ua).build()).execute().use { r ->
                val txt = r.body?.string() ?: ""
                val rawUrl = Regex("\"url\"\\s*:\\s*\"(https:[^\"]+)\"").find(txt)?.groupValues?.get(1)?.replace("\\/", "/")
                val direct = rawUrl?.replace("tmpfiles.org/", "tmpfiles.org/dl/")
                if (!direct.isNullOrBlank() && verifyDirectImage(upClient, direct, ua)) return direct to "tmpfiles.org"
                log("tmpfiles.org skipped: HTTP ${r.code} ${txt.take(120)}")
            }
        }.onFailure { log("tmpfiles.org err: ${it.message}") }

        return null
    }
}
