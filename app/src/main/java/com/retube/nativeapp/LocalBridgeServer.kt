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
        val server = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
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
                path == "/api/profile/upload_avatar" || path == "/api/stickers/upload" -> handleImageUpload(out, headers["content-type"] ?: "", bodyBytes)
                path.startsWith("/assets/") -> serveAsset(ctx, out, path.removePrefix("/assets/"), mimeFor(path))
                path.startsWith("/api/stream/") -> serveStream(ctx, out, path.removePrefix("/api/stream/"), headers["range"])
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

    private fun resolveCached(vid: String): Pair<String, String>? {
        val now = System.currentTimeMillis()
        streamCache[vid]?.let { (u, ua, exp) -> if (now < exp) return u to ua }
        val res = runBlocking { InnerTube.resolveAudioUrl(vid) }
        val u = res.url ?: return null
        val ua = res.userAgent ?: "Mozilla/5.0"
        streamCache[vid] = Triple(u, ua, now + 90L * 60L * 1000L)
        return u to ua
    }

    private fun serveStream(ctx: Context, out: OutputStream, vid: String, rangeHeader: String?) {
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
                    append("Content-Type: audio/mp4\r\nAccept-Ranges: bytes\r\nContent-Length: $chunk\r\n")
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
        val resolved = resolveCached(vid)
        if (resolved == null) { sendJson(out, 502, """{"error":"Stream resolve failed"}"""); return }
        val (url, ua) = resolved
        val rb = Request.Builder().url(url).header("User-Agent", ua)
        if (!rangeHeader.isNullOrBlank()) rb.header("Range", rangeHeader)
        try {
            ReTubeApp.http.newCall(rb.build()).execute().use { resp ->
                val status = resp.code
                val ct = resp.header("Content-Type") ?: "audio/mp4"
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
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = stream.read(buf); if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                out.flush()
            }
        } catch (_: Exception) {}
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
        val hdr = "HTTP/1.1 $code OK\r\nContent-Type: $mime\r\nContent-Length: ${data.size}\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n"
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

    private fun handleImageUpload(out: OutputStream, contentType: String, raw: ByteArray) {
        try {
            val boundary = Regex("boundary=([^;\\s]+)").find(contentType)?.groupValues?.get(1)?.trim('"')
                ?: throw Exception("Missing multipart boundary")
            val sep = "--$boundary".toByteArray(Charsets.ISO_8859_1)
            val filePart = extractMultipartFile(raw, sep) ?: throw Exception("No file in form-data")
            val (fileName, fileMime, fileBytes) = filePart
            val uploaded = uploadToPublicHost(fileName, fileMime, fileBytes)
                ?: throw Exception("Upload hosts unavailable")
            log("Image uploaded ($fileName) -> $uploaded")
            sendJson(out, 200, """{"ok":true,"url":"$uploaded"}""")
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

    private fun uploadToPublicHost(fileName: String, mime: String, bytes: ByteArray): String? {
        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("reqtype", "fileupload")
                .addFormDataPart("fileToUpload", fileName, bytes.toRequestBody(mime.toMediaType()))
                .build()
            val req = Request.Builder().url("https://catbox.moe/user/api.php").post(body)
                .header("User-Agent", "Mozilla/5.0").build()
            ReTubeApp.http.newCall(req).execute().use { r ->
                val txt = r.body?.string()?.trim() ?: ""
                if (r.isSuccessful && txt.startsWith("https://")) return txt
            }
        }
        runCatching {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("files[]", fileName, bytes.toRequestBody(mime.toMediaType()))
                .build()
            val req = Request.Builder().url("https://uguu.se/upload").post(body)
                .header("User-Agent", "Mozilla/5.0").build()
            ReTubeApp.http.newCall(req).execute().use { r ->
                val txt = r.body?.string() ?: ""
                val u = Regex("\"url\"\\s*:\\s*\"(https:[^\"]+)\"").find(txt)?.groupValues?.get(1)?.replace("\\/", "/")
                if (!u.isNullOrBlank()) return u
            }
        }
        return null
    }

}
