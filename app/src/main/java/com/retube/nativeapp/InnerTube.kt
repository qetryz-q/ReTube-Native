package com.retube.nativeapp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest

@Serializable
data class Track(val id: String, val title: String, val artist: String, val thumb: String, val duration: String = "", val setVideoId: String = "")

data class StreamResult(val url: String? = null, val userAgent: String? = null, val error: String? = null)

@Serializable
data class YtPlaylist(val id: String, val title: String, val subtitle: String = "", val thumb: String = "")
data class HomeItem(val title: String, val subtitle: String, val thumb: String, val videoId: String? = null, val playlistId: String? = null, val browseId: String? = null)
data class HomeShelf(val title: String, val items: List<HomeItem>)
data class YtVideo(val id: String, val title: String, val author: String, val views: String, val duration: String, val thumb: String, val avatar: String = "", val channelId: String = "")
data class VideoQuality(val label: String, val height: Int, val fps: Int, val url: String, val adaptive: Boolean, val mime: String)
data class VideoAudioTrack(val label: String, val url: String, val mime: String, val isDefault: Boolean)
data class VideoPlayback(val id: String, val title: String, val author: String, val channelId: String, val views: String, val description: String, val ua: String, val qualities: List<VideoQuality>, val audioUrls: List<Pair<String, String>>, val audioTracks: List<VideoAudioTrack> = emptyList())
data class WatchDetails(val avatar: String = "", val subscribers: String = "", val published: String = "", val likes: String = "")
data class YtComment(val author: String, val avatar: String, val text: String, val published: String, val likes: String)
data class YtChannelPlaylist(val id: String, val title: String, val thumb: String, val count: String = "")
data class YtChannelCard(val id: String, val title: String, val handle: String, val avatar: String, val subscribers: String, val videosCount: String = "")
data class YtChannelProfile(
    val id: String,
    val title: String,
    val handle: String,
    val avatar: String,
    val banner: String,
    val subscribers: String,
    val description: String,
    val isSubscribed: Boolean,
    val videos: List<YtVideo>,
    val shorts: List<YtVideo>,
    val playlists: List<YtChannelPlaylist>
)

object InnerTube {
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON_MT = "application/json; charset=utf-8".toMediaType()
    private val YTM_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    @Volatile private var visitorData: String = ""
    @Volatile var authCookie: String = ""

    private fun sapisidAuth(cookie: String, origin: String): String? {
        val map = cookie.split(";").mapNotNull { val p = it.trim().split("=", limit = 2); if (p.size == 2) p[0] to p[1] else null }.toMap()
        val ts = System.currentTimeMillis() / 1000
        fun h(v: String) = MessageDigest.getInstance("SHA-1").digest("$ts $v $origin".toByteArray()).joinToString("") { "%02x".format(it) }
        val parts = mutableListOf<String>()
        (map["SAPISID"] ?: map["__Secure-3PAPISID"])?.let { parts.add("SAPISIDHASH ${ts}_${h(it)}") }
        map["__Secure-1PAPISID"]?.let { parts.add("SAPISID1PHASH ${ts}_${h(it)}") }
        map["__Secure-3PAPISID"]?.let { parts.add("SAPISID3PHASH ${ts}_${h(it)}") }
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    suspend fun fetchGoogleAccount(): Triple<String, String, String>? {
        if (authCookie.isBlank()) return null
        val body = buildJsonObject { put("context", webRemixCtx()) }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        if (root == null) return null
        fun findHeader(el: JsonElement): JsonObject? {
            if (el is JsonObject) {
                (el["activeAccountHeaderRenderer"] as? JsonObject)?.let { return it }
                for (v in el.values) findHeader(v)?.let { return it }
            } else if (el is JsonArray) for (v in el) findHeader(v)?.let { return it }
            return null
        }
        val h = findHeader(root) ?: return null
        val name = runsText(h["accountName"] as? JsonObject).ifBlank { "Google User" }
        val handle = runsText(h["channelHandle"] as? JsonObject)
        val avatar = bestThumb(h["accountPhoto"] as? JsonObject)
        return Triple(name, handle, avatar)
    }

    private fun webRemixCtx() = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB_REMIX")
            put("clientVersion", "1.20241201.01.00")
            put("hl", "en")
            put("gl", "US")
            if (visitorData.isNotBlank()) put("visitorData", visitorData)
        })
    }

    private suspend fun postJson(
        url: String, body: JsonObject, ua: String = YTM_UA,
        origin: String = "https://music.youtube.com",
        clientNameId: String? = null, clientVersion: String? = null
    ): Pair<JsonObject?, String?> = withContext(Dispatchers.IO) {
        try {
            val rb = Request.Builder().url(url)
                .header("User-Agent", ua)
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .post(body.toString().toRequestBody(JSON_MT))
            if (clientNameId != null) rb.header("X-YouTube-Client-Name", clientNameId)
            if (clientVersion != null) rb.header("X-YouTube-Client-Version", clientVersion)
            if (visitorData.isNotBlank()) rb.header("X-Goog-Visitor-Id", visitorData)
            if (authCookie.isNotBlank() && (clientNameId == "1" || clientNameId == "67")) {
                rb.header("Cookie", authCookie)
                rb.header("X-Origin", origin)
                rb.header("X-Goog-AuthUser", "0")
                sapisidAuth(authCookie, origin)?.let { rb.header("Authorization", it) }
            }
            ReTubeApp.http.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null to "HTTP ${resp.code}"
                val txt = resp.body?.string() ?: return@withContext null to "Empty body"
                val obj = json.parseToJsonElement(txt) as? JsonObject ?: return@withContext null to "Invalid JSON"
                val vd = ((obj["responseContext"] as? JsonObject)?.get("visitorData") as? JsonPrimitive)?.contentOrNull
                if (!vd.isNullOrBlank()) visitorData = vd
                obj to null
            }
        } catch (e: Exception) { null to (e.message ?: "Network error") }
    }

    private suspend fun ensureVisitorData() {
        if (visitorData.isNotBlank()) return
        val body = buildJsonObject {
            put("context", buildJsonObject {
                put("client", buildJsonObject {
                    put("clientName", "WEB"); put("clientVersion", "2.20260114.00.00")
                    put("hl", "en"); put("gl", "US")
                })
            })
        }
        postJson("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false", body, YTM_UA, "https://www.youtube.com", "1", "2.20260114.00.00")
    }

    suspend fun fetchHome(): List<Track> {
        val body = buildJsonObject { put("context", webRemixCtx()); put("browseId", "FEmusic_home") }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        return if (root == null) emptyList() else extractTracks(root).distinctBy { it.id }.take(40)
    }

    suspend fun searchMusic(query: String): List<Track> {
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("query", query)
        }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/search?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        val merged = mutableListOf<Track>()
        if (root != null) merged.addAll(extractTracks(root))
        if (merged.distinctBy { it.id }.size < 15) {
            val vids = runCatching { fetchVideoFeed(query) }.getOrDefault(emptyList())
            vids.forEach { v ->
                if (v.id.length == 11) {
                    merged.add(Track(v.id, v.title, v.author.ifBlank { "YouTube" }, v.thumb, v.duration))
                }
            }
        }
        return merged.distinctBy { it.id }.take(35)
    }

    private fun findFirstNode(el: JsonElement?, key: String): JsonElement? {
        when (el) {
            is JsonObject -> {
                el[key]?.let { return it }
                for (v in el.values) findFirstNode(v, key)?.let { return it }
            }
            is JsonArray -> for (v in el) findFirstNode(v, key)?.let { return it }
            else -> {}
        }
        return null
    }

    private fun findCommandContinuation(el: JsonElement?): String? {
        when (el) {
            is JsonObject -> {
                val cmd = el["continuationCommand"] as? JsonObject
                val tok = (cmd?.get("token") as? JsonPrimitive)?.contentOrNull
                if (!tok.isNullOrBlank()) return tok
                val ncd = el["nextContinuationData"] as? JsonObject
                val tok2 = (ncd?.get("continuation") as? JsonPrimitive)?.contentOrNull
                if (!tok2.isNullOrBlank()) return tok2
                for (v in el.values) findCommandContinuation(v)?.let { return it }
            }
            is JsonArray -> for (v in el) findCommandContinuation(v)?.let { return it }
            else -> {}
        }
        return null
    }

    private suspend fun browseTracksPaged(browseId: String, maxPages: Int = 8): List<Track> {
        val body = buildJsonObject { put("context", webRemixCtx()); put("browseId", browseId) }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        if (root == null) return emptyList()
        val shelf = findFirstNode(root, "musicPlaylistShelfRenderer") ?: findFirstNode(root, "musicShelfRenderer") ?: root
        val all = mutableListOf<Track>()
        all.addAll(extractTracks(shelf))
        var cont = findCommandContinuation(shelf)
        var pages = 1
        while (!cont.isNullOrBlank() && pages < maxPages) {
            pages++
            val cBody = buildJsonObject { put("context", webRemixCtx()); put("continuation", cont) }
            val (nextRoot, _) = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", cBody, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
            if (nextRoot == null) break
            val items = findFirstNode(nextRoot, "continuationItems") ?: findFirstNode(nextRoot, "musicPlaylistShelfContinuation") ?: nextRoot
            val added = extractTracks(items)
            if (added.isEmpty()) break
            all.addAll(added)
            cont = findCommandContinuation(items)
        }
        return all.distinctBy { it.id }
    }

    suspend fun fetchLikedSongs(): List<Track> {
        if (authCookie.isBlank()) return emptyList()
        for (bid in listOf("FEmusic_liked_videos", "VLLM")) {
            val list = browseTracksPaged(bid, 5)
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    suspend fun fetchLibraryPlaylists(): List<YtPlaylist> {
        if (authCookie.isBlank()) return emptyList()
        val body = buildJsonObject { put("context", webRemixCtx()); put("browseId", "FEmusic_liked_playlists") }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        if (root == null) return emptyList()
        val out = mutableListOf<YtPlaylist>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonArray -> el.forEach(::walk)
                is JsonObject -> {
                    (el["musicTwoRowItemRenderer"] as? JsonObject)?.let { r ->
                        val bid = (((r["navigationEndpoint"] as? JsonObject)?.get("browseEndpoint") as? JsonObject)?.get("browseId") as? JsonPrimitive)?.contentOrNull
                        val title = runsText(r["title"] as? JsonObject)
                        if (!bid.isNullOrBlank() && title.isNotBlank() && (bid.startsWith("VL") || bid.startsWith("FE") || bid.startsWith("MPRE"))) {
                            val sub = runsText(r["subtitle"] as? JsonObject)
                            val thumb = bestThumb(((r["thumbnailRenderer"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
                            out.add(YtPlaylist(bid, title, sub, thumb))
                        }
                    }
                    el.values.forEach(::walk)
                }
                else -> {}
            }
        }
        walk(root)
        return out.distinctBy { it.id }
    }

    suspend fun fetchPlaylistTracks(browseId: String): List<Track> {
        val bid = if (browseId.startsWith("VL") || browseId.startsWith("FE") || browseId.startsWith("MPRE")) browseId else "VL$browseId"
        return browseTracksPaged(bid, 6)
    }

    suspend fun fetchRadio(videoId: String): List<Track> {
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId"); put("isAudioOnly", true)
        }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/next?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        return if (root == null) emptyList() else extractTracks(root).filter { it.id != videoId }.distinctBy { it.id }.take(20)
    }

    private data class PlayerClient(val label: String, val id: String, val version: String, val ua: String, val clientObj: JsonObject, val params: String? = null)

    private fun fullStreamClients(): List<PlayerClient> = listOf(
        PlayerClient(
            "ANDROID_2AMB", "3", "20.10.38",
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            buildJsonObject {
                put("clientName", "ANDROID"); put("clientVersion", "20.10.38")
                put("androidSdkVersion", 34); put("osName", "Android"); put("osVersion", "14")
                put("hl", "en"); put("gl", "US")
                if (visitorData.isNotBlank()) put("visitorData", visitorData)
            },
            params = "2AMB"
        ),
        PlayerClient(
            "IOS_2AMB", "5", "20.10.4",
            "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)",
            buildJsonObject {
                put("clientName", "IOS"); put("clientVersion", "20.10.4")
                put("deviceMake", "Apple"); put("deviceModel", "iPhone16,2")
                put("osName", "iPhone"); put("osVersion", "18.3.1.22D72")
                put("hl", "en"); put("gl", "US")
                if (visitorData.isNotBlank()) put("visitorData", visitorData)
            },
            params = "2AMB"
        ),
        PlayerClient(
            "ANDROID_SDKLESS", "3", "20.10.38",
            "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            buildJsonObject {
                put("clientName", "ANDROID"); put("clientVersion", "20.10.38")
                put("osName", "Android"); put("osVersion", "14")
                put("hl", "en"); put("gl", "US")
                if (visitorData.isNotBlank()) put("visitorData", visitorData)
            },
            params = "CgIQBg=="
        ),
        PlayerClient(
            "ANDROID_VR", "28", "1.65.10",
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            buildJsonObject {
                put("clientName", "ANDROID_VR"); put("clientVersion", "1.65.10")
                put("androidSdkVersion", 32); put("deviceMake", "Oculus"); put("deviceModel", "Quest 3")
                put("osName", "Android"); put("osVersion", "12L")
                put("hl", "en"); put("gl", "US")
                if (visitorData.isNotBlank()) put("visitorData", visitorData)
            }
        )
    )

    private suspend fun probeStreamTail(url: String, ua: String): Int = withContext(Dispatchers.IO) {
        val clen = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val rangeVal = if (clen > 1_200_000L) "bytes=${clen - 4096}-${clen - 1}" else "bytes=0-4095"
        runCatching {
            val pr = Request.Builder().url(url).header("User-Agent", ua).header("Range", rangeVal).build()
            ReTubeApp.http.newCall(pr).execute().use { it.code }
        }.getOrDefault(0)
    }

    suspend fun resolveAudioUrl(videoId: String, skipClients: Set<String> = emptySet()): StreamResult {
        ensureVisitorData()
        val clients = fullStreamClients().filterNot { it.label in skipClients }
        val errors = mutableListOf<String>()
        for (c in clients) {
            val body = buildJsonObject {
                put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
                if (!c.params.isNullOrBlank()) put("params", c.params)
                put("context", buildJsonObject { put("client", c.clientObj) })
            }
            val (root, err) = postJson(
                "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                body, c.ua, "https://www.youtube.com", c.id, c.version
            )
            if (root == null) { errors.add("${c.label}:$err"); continue }
            val ps = root["playabilityStatus"] as? JsonObject
            val status = (ps?.get("status") as? JsonPrimitive)?.contentOrNull ?: "UNKNOWN"
            val sd = root["streamingData"] as? JsonObject
            val allFormats = buildList {
                (sd?.get("adaptiveFormats") as? JsonArray)?.forEach { (it as? JsonObject)?.let(::add) }
                (sd?.get("formats") as? JsonArray)?.forEach { (it as? JsonObject)?.let(::add) }
            }
            val audioCandidates = allFormats
                .filter { ((it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "").startsWith("audio/") }
                .filter { !(it["url"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank() }
            // Keep the default (usually original) audio track: on multi-language
            // videos a raw max-bitrate pick can silently select an AI dub.
            val preferredAudio = audioCandidates.filter {
                val at = it["audioTrack"] as? JsonObject
                at == null || (at["audioIsDefault"] as? JsonPrimitive)?.booleanOrNull == true
            }.ifEmpty { audioCandidates }
            val orderedUrls = buildList {
                preferredAudio.filter { ((it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "").contains("mp4", true) }
                    .maxByOrNull { (it["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0 }
                    ?.let { (it["url"] as? JsonPrimitive)?.contentOrNull }?.let(::add)
                preferredAudio.filter { !((it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "").contains("mp4", true) }
                    .maxByOrNull { (it["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0 }
                    ?.let { (it["url"] as? JsonPrimitive)?.contentOrNull }?.let(::add)
                allFormats.firstOrNull { !(it["url"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank() }
                    ?.let { (it["url"] as? JsonPrimitive)?.contentOrNull }?.let(::add)
            }.distinct()
            for (url in orderedUrls) {
                val probeCode = probeStreamTail(url, c.ua)
                if (probeCode in 200..299) {
                    LocalBridgeServer.log("Audio ${c.label} OK ($videoId, tail=$probeCode)")
                    return StreamResult(url = url, userAgent = c.ua, error = c.label)
                }
                LocalBridgeServer.log("Audio ${c.label} tail-probe HTTP $probeCode ($videoId), trying next")
                errors.add("${c.label}:HTTP $probeCode")
            }
            if (orderedUrls.isEmpty()) {
                val reason = (ps?.get("reason") as? JsonPrimitive)?.contentOrNull ?: "no direct url"
                errors.add("${c.label}:$status($reason)")
            }
        }
        return StreamResult(error = errors.joinToString(" | "))
    }
    private fun extractTracks(el: JsonElement, out: MutableList<Track> = mutableListOf()): List<Track> {
        when (el) {
            is JsonArray -> el.forEach { extractTracks(it, out) }
            is JsonObject -> {
                (el["musicCardShelfRenderer"] as? JsonObject)?.let { parseCardShelf(it)?.let(out::add) }
                (el["musicResponsiveListItemRenderer"] as? JsonObject)?.let { parseResponsive(it)?.let(out::add) }
                (el["musicTwoRowItemRenderer"] as? JsonObject)?.let { parseTwoRow(it)?.let(out::add) }
                (el["playlistPanelVideoRenderer"] as? JsonObject)?.let { parsePanel(it)?.let(out::add) }
                el.values.forEach { extractTracks(it, out) }
            }
            else -> {}
        }
        return out
    }

    internal fun runsText(obj: JsonObject?): String =
        (obj?.get("runs") as? JsonArray)?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }?.joinToString("")
            ?.ifBlank { (obj["simpleText"] as? JsonPrimitive)?.contentOrNull ?: "" }
            ?: (obj?.get("simpleText") as? JsonPrimitive)?.contentOrNull ?: ""

    internal fun bestThumb(obj: JsonObject?): String =
        (((obj?.get("thumbnails") as? JsonArray)?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""

    private fun findSetVideoId(el: JsonElement?): String? {
        if (el is JsonObject) {
            val v = (el["playlistSetVideoId"] as? JsonPrimitive)?.contentOrNull ?: (el["setVideoId"] as? JsonPrimitive)?.contentOrNull
            if (!v.isNullOrBlank()) return v
            for (c in el.values) findSetVideoId(c)?.let { return it }
        } else if (el is JsonArray) {
            for (c in el) findSetVideoId(c)?.let { return it }
        }
        return null
    }

    internal fun findVideoId(el: JsonElement?): String? {
        if (el is JsonObject) {
            val v = (el["videoId"] as? JsonPrimitive)?.contentOrNull
            if (v != null && v.length == 11) return v
            for (c in el.values) findVideoId(c)?.let { return it }
        } else if (el is JsonArray) {
            for (c in el) findVideoId(c)?.let { return it }
        }
        return null
    }

    private fun parseResponsive(r: JsonObject): Track? {
        val vid = findVideoId(r["playlistItemData"]) ?: findVideoId(r["overlay"]) ?: findVideoId(r) ?: return null
        val cols = r["flexColumns"] as? JsonArray ?: return null
        val title = runsText(((cols.getOrNull(0) as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)?.get("text") as? JsonObject)
        if (title.isBlank()) return null
        val sub = runsText(((cols.getOrNull(1) as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)?.get("text") as? JsonObject)
        val subParts = sub.split("•").map { it.trim() }.filter { it.isNotBlank() }
        val typeLabels = setOf("song", "video", "видео", "композиция", "трек", "single", "ep", "album", "альбом", "сингл", "podcast", "episode")
        val artist = subParts.firstOrNull { it.lowercase() !in typeLabels && !Regex("^\\d+:\\d+").matches(it) }
            ?: subParts.firstOrNull().orEmpty().ifBlank { "YouTube Music" }
        val thumb = bestThumb(((r["thumbnail"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
            .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
        val svid = findSetVideoId(r["playlistItemData"]) ?: findSetVideoId(r["menu"]) ?: ""
        return Track(vid, title, artist, thumb, "", svid)
    }

    private fun parseCardShelf(r: JsonObject): Track? {
        val vid = findVideoId(r["title"]) ?: findVideoId(r["onTap"]) ?: findVideoId(r["buttons"]) ?: return null
        val title = runsText(r["title"] as? JsonObject)
        if (title.isBlank()) return null
        val sub = runsText(r["subtitle"] as? JsonObject)
        val subParts = sub.split("•").map { it.trim() }.filter { it.isNotBlank() }
        val typeLabels = setOf("song", "video", "видео", "композиция", "трек", "single", "ep", "album")
        val artist = subParts.firstOrNull { it.lowercase() !in typeLabels && !Regex("^\\d+:\\d+").matches(it) }
            ?: subParts.firstOrNull().orEmpty().ifBlank { "YouTube Music" }
        val thumb = bestThumb(((r["thumbnail"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
            .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
        return Track(vid, title, artist, thumb)
    }

    private fun parseTwoRow(r: JsonObject): Track? {
        val vid = findVideoId(r["navigationEndpoint"]) ?: return null
        val title = runsText(r["title"] as? JsonObject)
        if (title.isBlank()) return null
        val artist = runsText(r["subtitle"] as? JsonObject).split("•").firstOrNull()?.trim().orEmpty().ifBlank { "YouTube Music" }
        val thumb = bestThumb(((r["thumbnailRenderer"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
            .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
        return Track(vid, title, artist, thumb)
    }

    private fun parsePanel(r: JsonObject): Track? {
        val vid = (r["videoId"] as? JsonPrimitive)?.contentOrNull ?: return null
        val title = runsText(r["title"] as? JsonObject)
        if (title.isBlank()) return null
        val artist = runsText(r["shortBylineText"] as? JsonObject).ifBlank { "YouTube Music" }
        val thumb = bestThumb(r["thumbnail"] as? JsonObject).ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
        val dur = runsText(r["lengthText"] as? JsonObject)
        return Track(vid, title, artist, thumb, dur)
    }

    suspend fun fetchHomeShelves(): List<HomeShelf> {
        val shelves = mutableListOf<HomeShelf>()
        val body = buildJsonObject { put("context", webRemixCtx()); put("browseId", "FEmusic_home") }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        if (root == null) return emptyList()
        collectShelves(root, shelves)
        var cont = findContinuation(root)
        var pages = 0
        while (!cont.isNullOrBlank() && pages < 2 && shelves.size < 10) {
            pages++
            val enc = java.net.URLEncoder.encode(cont, "UTF-8")
            val cBody = buildJsonObject { put("context", webRemixCtx()) }
            val (nextRoot, _) = postJson(
                "https://music.youtube.com/youtubei/v1/browse?ctoken=$enc&continuation=$enc&type=next&prettyPrint=false",
                cBody, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00"
            )
            if (nextRoot == null) break
            collectShelves(nextRoot, shelves)
            cont = findContinuation(nextRoot)
        }
        return shelves.filter { it.items.isNotEmpty() }
    }

    private fun findContinuation(el: JsonElement?): String? {
        when (el) {
            is JsonObject -> {
                val ncd = el["nextContinuationData"] as? JsonObject
                val tok = (ncd?.get("continuation") as? JsonPrimitive)?.contentOrNull
                if (!tok.isNullOrBlank()) return tok
                for (v in el.values) findContinuation(v)?.let { return it }
            }
            is JsonArray -> for (v in el) findContinuation(v)?.let { return it }
            else -> {}
        }
        return null
    }

    private fun collectShelves(el: JsonElement, out: MutableList<HomeShelf>) {
        when (el) {
            is JsonArray -> el.forEach { collectShelves(it, out) }
            is JsonObject -> {
                val carousel = el["musicCarouselShelfRenderer"] as? JsonObject
                if (carousel != null) {
                    val hdr = (carousel["header"] as? JsonObject)?.get("musicCarouselShelfBasicHeaderRenderer") as? JsonObject
                    val title = runsText(hdr?.get("title") as? JsonObject).ifBlank { "Recommended" }
                    val items = parseShelfContents(carousel["contents"] as? JsonArray)
                    if (items.isNotEmpty()) out.add(HomeShelf(title, items))
                    return
                }
                val shelf = el["musicShelfRenderer"] as? JsonObject
                if (shelf != null) {
                    val title = runsText(shelf["title"] as? JsonObject).ifBlank { "Quick picks" }
                    val items = parseShelfContents(shelf["contents"] as? JsonArray)
                    if (items.isNotEmpty()) out.add(HomeShelf(title, items))
                    return
                }
                el.values.forEach { collectShelves(it, out) }
            }
            else -> {}
        }
    }

    private fun parseShelfContents(arr: JsonArray?): List<HomeItem> {
        if (arr == null) return emptyList()
        val out = mutableListOf<HomeItem>()
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            (obj["musicResponsiveListItemRenderer"] as? JsonObject)?.let { r ->
                parseResponsive(r)?.let { t ->
                    out.add(HomeItem(t.title, t.artist, t.thumb, videoId = t.id))
                }
            }
            (obj["musicTwoRowItemRenderer"] as? JsonObject)?.let { r ->
                val title = runsText(r["title"] as? JsonObject)
                if (title.isBlank()) return@let
                val sub = runsText(r["subtitle"] as? JsonObject)
                val thumb = bestThumb(((r["thumbnailRenderer"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
                val nav = r["navigationEndpoint"] as? JsonObject
                val watchVid = ((nav?.get("watchEndpoint") as? JsonObject)?.get("videoId") as? JsonPrimitive)?.contentOrNull
                val watchPl = ((nav?.get("watchPlaylistEndpoint") as? JsonObject)?.get("playlistId") as? JsonPrimitive)?.contentOrNull
                val browseId = ((nav?.get("browseEndpoint") as? JsonObject)?.get("browseId") as? JsonPrimitive)?.contentOrNull
                val overlayPl = findPlaylistId(r["thumbnailOverlay"])
                when {
                    !watchVid.isNullOrBlank() && browseId.isNullOrBlank() ->
                        out.add(HomeItem(title, sub.split("•").firstOrNull()?.trim().orEmpty(), thumb.ifBlank { "https://i.ytimg.com/vi/$watchVid/hqdefault.jpg" }, videoId = watchVid))
                    !watchPl.isNullOrBlank() ->
                        out.add(HomeItem(title, sub, thumb, playlistId = watchPl))
                    !browseId.isNullOrBlank() -> {
                        val pid = if (browseId.startsWith("VL")) browseId.removePrefix("VL") else overlayPl
                        if (!browseId.startsWith("UC")) out.add(HomeItem(title, sub, thumb, playlistId = pid, browseId = browseId))
                    }
                    !overlayPl.isNullOrBlank() ->
                        out.add(HomeItem(title, sub, thumb, playlistId = overlayPl))
                }
            }
        }
        return out
    }

    private fun findPlaylistId(el: JsonElement?): String? {
        if (el is JsonObject) {
            val v = (el["playlistId"] as? JsonPrimitive)?.contentOrNull
            if (!v.isNullOrBlank()) return v
            for (c in el.values) findPlaylistId(c)?.let { return it }
        } else if (el is JsonArray) {
            for (c in el) findPlaylistId(c)?.let { return it }
        }
        return null
    }


    private fun webYtCtx() = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB"); put("clientVersion", "2.20241201.00.00")
            put("hl", "en"); put("gl", "US")
            if (visitorData.isNotBlank()) put("visitorData", visitorData)
        })
    }

    suspend fun fetchVideoFeed(query: String? = null, browseId: String = "FEwhat_to_watch"): List<YtVideo> {
        ensureVisitorData()
        val url = if (query.isNullOrBlank()) "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"
        else "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
        val body = buildJsonObject {
            put("context", webYtCtx())
            if (query.isNullOrBlank()) put("browseId", browseId) else put("query", query)
        }
        val (root, _) = postJson(url, body, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
        val out = mutableListOf<YtVideo>()
        if (root != null) extractVideos(root, out)
        if (out.isEmpty() && query.isNullOrBlank() && browseId == "FEwhat_to_watch") {
            val fbBody = buildJsonObject { put("context", webYtCtx()); put("query", "music gaming tech trending") }
            val (fbRoot, _) = postJson("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", fbBody, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
            if (fbRoot != null) extractVideos(fbRoot, out)
        }
        return out.distinctBy { it.id }.take(36)
    }

    suspend fun fetchVideoNext(videoId: String): Pair<JsonObject?, List<YtVideo>> {
        val body = buildJsonObject { put("context", webYtCtx()); put("videoId", videoId) }
        val (root, _) = postJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", body, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
        val rel = mutableListOf<YtVideo>()
        if (root != null) extractVideos(root, rel)
        return root to rel.filter { it.id != videoId }.distinctBy { it.id }.take(20)
    }

    fun extractWatchDetails(root: JsonObject?): WatchDetails {
        if (root == null) return WatchDetails()
        var avatar = ""; var subs = ""; var published = ""; var likes = ""
        fun walk(el: JsonElement) {
            when (el) {
                is JsonArray -> el.forEach { walk(it) }
                is JsonObject -> {
                    (el["videoPrimaryInfoRenderer"] as? JsonObject)?.let { p1 ->
                        if (published.isBlank()) published = runsText(p1["dateText"] as? JsonObject)
                        if (likes.isBlank()) {
                            val btns = (p1["videoActions"] as? JsonObject)?.get("menuRenderer")?.let { (it as? JsonObject)?.get("topLevelButtons") as? JsonArray }
                            btns?.forEach { b ->
                                val bo = b as? JsonObject ?: return@forEach
                                val seg = bo["segmentedLikeDislikeButtonViewModel"] as? JsonObject
                                val lt = (((seg?.get("likeButtonViewModel") as? JsonObject)?.get("likeButtonViewModel") as? JsonObject)
                                    ?.get("toggleButtonViewModel") as? JsonObject)?.get("toggleButtonViewModel")?.let { (it as? JsonObject)?.get("defaultButtonViewModel") as? JsonObject }
                                    ?.get("buttonViewModel")?.let { (it as? JsonObject)?.get("title") as? JsonPrimitive }?.contentOrNull
                                if (!lt.isNullOrBlank() && likes.isBlank()) likes = lt
                            }
                        }
                    }
                    (el["videoSecondaryInfoRenderer"] as? JsonObject)?.let { p2 ->
                        val ow = (p2["owner"] as? JsonObject)?.get("videoOwnerRenderer") as? JsonObject
                        if (ow != null) {
                            if (avatar.isBlank()) avatar = bestThumb(ow["thumbnail"] as? JsonObject)
                            if (subs.isBlank()) subs = runsText(ow["subscriberCountText"] as? JsonObject)
                        }
                    }
                    el.values.forEach { walk(it) }
                }
                else -> {}
            }
        }
        walk(root)
        return WatchDetails(avatar, subs, published, likes)
    }

    private fun extractVideos(el: JsonElement, out: MutableList<YtVideo>) {
        when (el) {
            is JsonArray -> el.forEach { extractVideos(it, out) }
            is JsonObject -> {
                for (key in listOf("videoRenderer", "compactVideoRenderer", "gridVideoRenderer", "playlistVideoRenderer")) {
                    (el[key] as? JsonObject)?.let { v ->
                        val id = (v["videoId"] as? JsonPrimitive)?.contentOrNull ?: return@let
                        val title = runsText(v["title"] as? JsonObject)
                        if (title.isBlank()) return@let
                        val author = runsText(v["ownerText"] as? JsonObject)
                            .ifBlank { runsText(v["shortBylineText"] as? JsonObject) }
                            .ifBlank { runsText(v["longBylineText"] as? JsonObject) }
                        val views = runsText(v["shortViewCountText"] as? JsonObject).ifBlank { runsText(v["viewCountText"] as? JsonObject) }
                        val dur = runsText(v["lengthText"] as? JsonObject)
                        val thumb = bestThumb(v["thumbnail"] as? JsonObject).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
                        val chRend = (v["channelThumbnailSupportedRenderers"] as? JsonObject)?.get("channelThumbnailWithLinkRenderer") as? JsonObject
                        val av = bestThumb(chRend?.get("thumbnail") as? JsonObject).ifBlank { bestThumb(v["channelThumbnail"] as? JsonObject) }
                        val chId = (((chRend?.get("navigationEndpoint") as? JsonObject)?.get("browseEndpoint") as? JsonObject)?.get("browseId") as? JsonPrimitive)?.contentOrNull ?: ""
                        out.add(YtVideo(id, title, author.ifBlank { "YouTube" }, views, dur, thumb, av, chId))
                    }
                }
                (el["lockupViewModel"] as? JsonObject)?.let { lv ->
                    val id = (lv["contentId"] as? JsonPrimitive)?.contentOrNull ?: return@let
                    if (id.length != 11) return@let
                    val meta = ((lv["metadata"] as? JsonObject)?.get("lockupMetadataViewModel") as? JsonObject)
                    val title = ((meta?.get("title") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: return@let
                    val rows = ((meta["metadata"] as? JsonObject)?.get("contentMetadataViewModel") as? JsonObject)?.get("metadataRows") as? JsonArray
                    val author = ((((rows?.getOrNull(0) as? JsonObject)?.get("metadataParts") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("text") as? JsonObject)?.get("content")?.jsonPrimitive?.contentOrNull ?: "YouTube"
                    val views = ((((rows?.getOrNull(1) as? JsonObject)?.get("metadataParts") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("text") as? JsonObject)?.get("content")?.jsonPrimitive?.contentOrNull ?: ""
                    val srcs = ((((meta["image"] as? JsonObject)?.get("decoratedAvatarViewModel") as? JsonObject)?.get("avatar") as? JsonObject)?.get("avatarViewModel") as? JsonObject)?.get("image")?.let { (it as? JsonObject)?.get("sources") as? JsonArray }
                    val av = ((srcs?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""
                    out.add(YtVideo(id, title, author, views, "", "https://i.ytimg.com/vi/$id/hqdefault.jpg", av, ""))
                }
                el.values.forEach { extractVideos(it, out) }
            }
            else -> {}
        }
    }

    suspend fun resolveVideoUrl(videoId: String): StreamResult {
        ensureVisitorData()
        val clients = listOf(
            Triple("ANDROID", "19.29.37", "com.google.android.youtube/19.29.37 (Linux; U; Android 14; en_US) gzip"),
            Triple("IOS", "19.29.1", "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)")
        )
        var lastErr = "No playable video stream"
        for ((name, ver, ua) in clients) {
            val body = buildJsonObject {
                put("videoId", videoId)
                put("contentCheckOk", true); put("racyCheckOk", true)
                put("context", buildJsonObject {
                    put("client", buildJsonObject {
                        put("clientName", name); put("clientVersion", ver)
                        put("hl", "en"); put("gl", "US")
                        if (name == "ANDROID") put("androidSdkVersion", 34)
                        if (visitorData.isNotBlank()) put("visitorData", visitorData)
                    })
                })
            }
            val (root, err) = postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", body, ua, "https://www.youtube.com", if (name == "ANDROID") "3" else "5", ver)
            if (root == null) { lastErr = err ?: lastErr; continue }
            val sd = root["streamingData"] as? JsonObject ?: continue
            val fmts = (sd["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val best = fmts.filter { (it["url"] as? JsonPrimitive)?.contentOrNull != null }
                .sortedByDescending { (it["height"] as? JsonPrimitive)?.intOrNull ?: 0 }
                .firstOrNull()
            val direct = (best?.get("url") as? JsonPrimitive)?.contentOrNull
            if (!direct.isNullOrBlank()) return StreamResult(direct, ua, null)
            val hls = (sd["hlsManifestUrl"] as? JsonPrimitive)?.contentOrNull
            if (!hls.isNullOrBlank()) return StreamResult(hls, ua, null)
        }
        return StreamResult(null, null, lastErr)
    }

    suspend fun createPlaylist(title: String): Boolean {
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("title", title); put("privacyStatus", "PRIVATE")
        }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/playlist/create?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        return root != null && root["playlistId"] != null
    }

    suspend fun addTrackToPlaylist(playlistId: String, videoId: String): Boolean {
        val pid = playlistId.removePrefix("VL")
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("playlistId", pid)
            put("actions", buildJsonArray {
                add(buildJsonObject { put("action", "ACTION_ADD_VIDEO"); put("addedVideoId", videoId) })
            })
        }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/browse/edit_playlist?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        return root != null && (root["status"] as? JsonPrimitive)?.contentOrNull == "STATUS_SUCCEEDED"
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, videoId: String, setVideoId: String? = null): Boolean {
        val pid = playlistId.removePrefix("VL")
        var svid = setVideoId?.trim().orEmpty()
        if (svid.isBlank()) {
            svid = fetchPlaylistTracks(pid).firstOrNull { it.id == videoId && it.setVideoId.isNotBlank() }?.setVideoId.orEmpty()
        }
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("playlistId", pid)
            put("actions", buildJsonArray {
                if (svid.isNotBlank()) {
                    add(buildJsonObject { put("action", "ACTION_REMOVE_VIDEO"); put("removedVideoId", videoId); put("setVideoId", svid) })
                } else {
                    add(buildJsonObject { put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID"); put("removedVideoId", videoId) })
                }
            })
        }
        val (root, _) = postJson("https://music.youtube.com/youtubei/v1/browse/edit_playlist?prettyPrint=false", body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00")
        return root != null && (root["status"] as? JsonPrimitive)?.contentOrNull == "STATUS_SUCCEEDED"
    }


    private val videoPbCache = java.util.concurrent.ConcurrentHashMap<String, Pair<VideoPlayback, Long>>()

    suspend fun fetchVideoPlayback(videoId: String): VideoPlayback? {
        val now = System.currentTimeMillis()
        videoPbCache[videoId]?.let { (pb, exp) -> if (now < exp) return pb }
        ensureVisitorData()
        val clients = fullStreamClients()
        for (c in clients) {
            val body = buildJsonObject {
                put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
                if (!c.params.isNullOrBlank()) put("params", c.params)
                put("context", buildJsonObject { put("client", c.clientObj) })
            }
            val (root, err) = postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", body, c.ua, "https://www.youtube.com", c.id, c.version)
            val sd = root?.get("streamingData") as? JsonObject
            if (sd == null) {
                LocalBridgeServer.log("Video ${c.label} failed ($videoId): ${err ?: "no streamingData"}")
                continue
            }
            val vd = root["videoDetails"] as? JsonObject
            val title = (vd?.get("title") as? JsonPrimitive)?.contentOrNull ?: "YouTube Video"
            val author = (vd?.get("author") as? JsonPrimitive)?.contentOrNull ?: "YouTube"
            val chId = (vd?.get("channelId") as? JsonPrimitive)?.contentOrNull ?: ""
            val views = (vd?.get("viewCount") as? JsonPrimitive)?.contentOrNull?.let { "$it views" } ?: ""
            val desc = (vd?.get("shortDescription") as? JsonPrimitive)?.contentOrNull ?: ""

            val qualities = mutableListOf<VideoQuality>()
            val seenH = mutableSetOf<String>()
            val muxed = (sd["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
            val adaptive = (sd["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

            val audioOnly = adaptive.filter {
                val m = (it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: ""
                m.startsWith("audio/") && !(it["url"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()
            }
            // Prefer YouTube's default audio track so AI-dubbed renditions of
            // multi-language videos cannot hijack the primary stream.
            val defaultAudio = audioOnly.filter {
                val at = it["audioTrack"] as? JsonObject
                at == null || (at["audioIsDefault"] as? JsonPrimitive)?.booleanOrNull == true
            }
            val audios = (defaultAudio.ifEmpty { audioOnly }).sortedByDescending {
                val m = (it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: ""
                (if (m.contains("mp4a")) 1_000_000 else 0) + ((it["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0)
            }.mapNotNull {
                val u = (it["url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val m = (it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "audio/mp4"
                u to m
            }

            if (audios.isNotEmpty()) {
                val bestByTag = LinkedHashMap<String, Pair<Long, VideoQuality>>()
                adaptive.filter {
                    val m = (it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: ""
                    (m.startsWith("video/mp4") || m.startsWith("video/webm")) && !(it["url"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()
                }.forEach { f ->
                    val h = (f["height"] as? JsonPrimitive)?.intOrNull ?: return@forEach
                    val fps = (f["fps"] as? JsonPrimitive)?.intOrNull ?: 30
                    val u = (f["url"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    val m = (f["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "video/mp4"
                    val br = (f["bitrate"] as? JsonPrimitive)?.longOrNull ?: 0L
                    val codecBonus = when {
                        m.contains("avc1", true) && h <= 1080 -> 30_000_000L
                        m.contains("vp9", true) || m.contains("vp09", true) -> 20_000_000L
                        m.contains("avc1", true) -> 15_000_000L
                        m.contains("av01", true) -> 2_000_000L
                        else -> 10_000_000L
                    }
                    val score = codecBonus + br
                    val tag = if (h >= 2160) "2160p 4K" else if (h >= 1440) "1440p 2K" else if (fps >= 50) "${h}p${fps}" else "${h}p"
                    val prev = bestByTag[tag]
                    if (prev == null || score > prev.first) {
                        bestByTag[tag] = score to VideoQuality(tag, h, fps, u, true, m)
                    }
                }
                bestByTag.values.map { it.second }
                    .sortedWith(compareByDescending<VideoQuality> { it.height }.thenByDescending { it.fps })
                    .forEach { q ->
                        if (seenH.add(q.label)) qualities.add(q)
                    }
            }
            muxed.filter { !(it["url"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank() }
                .sortedByDescending { (it["height"] as? JsonPrimitive)?.intOrNull ?: 0 }
                .forEach { f ->
                    val h = (f["height"] as? JsonPrimitive)?.intOrNull ?: 360
                    val u = (f["url"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    val m = (f["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "video/mp4"
                    val tag = "${h}p (Muxed)"
                    if (seenH.add(tag)) qualities.add(VideoQuality(tag, h, 30, u, false, m))
                }

            if (qualities.isNotEmpty()) {
                val probeCode = probeStreamTail(qualities.first().url, c.ua)
                val audProbe = audios.firstOrNull()?.first?.let { probeStreamTail(it, c.ua) } ?: probeCode
                if ((probeCode !in 200..299 || audProbe !in 200..299) && c != clients.last()) {
                    LocalBridgeServer.log("Video ${c.label} tail-probe v=$probeCode a=$audProbe ($videoId), trying next")
                    continue
                }
                val topM = qualities.first().mime.substringAfter("codecs=", qualities.first().mime).take(22)
                LocalBridgeServer.log("Video ${c.label} OK ($videoId, probe=$probeCode): ${qualities.size} qualities (${qualities.first().label} [$topM]..${qualities.last().label})")
                val trackChoices = parseAudioTrackChoices(root, adaptive, muxed, videoId)
                val pb = VideoPlayback(videoId, title, author, chId, views, desc, c.ua, qualities, audios.take(2), trackChoices)
                videoPbCache[videoId] = pb to (System.currentTimeMillis() + 10L * 60L * 1000L)
                return pb
            }
        }
        return null
    }

    /**
     * Multi-language audio track choices (original + AI dubs) parsed from the
     * player response: captions.playerCaptionsTracklistRenderer.audioTracks
     * linked to per-track formats via audioTrack.id. Returns an empty list for
     * single-audio videos. If the current client only returned formats for the
     * default track, one extra WEB player call fills the remaining renditions.
     */
    private suspend fun parseAudioTrackChoices(
        root: JsonObject,
        adaptive: List<JsonObject>,
        muxed: List<JsonObject>,
        videoId: String
    ): List<VideoAudioTrack> {
        val renderer = ((root["captions"] as? JsonObject)?.get("playerCaptionsTracklistRenderer") as? JsonObject)
            ?: return emptyList()
        val meta = (renderer["audioTracks"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        if (meta.size <= 1) return emptyList()
        val defIdx = (renderer["defaultAudioTrackIndex"] as? JsonPrimitive)?.intOrNull ?: 0
        val capTracks = (renderer["captionTracks"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val langNames = (renderer["translationLanguages"] as? JsonArray)?.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val c = (o["languageCode"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val n = ((o["languageName"] as? JsonObject)?.get("simpleText") as? JsonPrimitive)?.contentOrNull
                ?: return@mapNotNull null
            c.lowercase() to n
        }?.toMap() ?: emptyMap()
        val defLang = ((root["videoDetails"] as? JsonObject)?.get("defaultAudioLanguage") as? JsonPrimitive)?.contentOrNull
        val base = { s: String -> s.lowercase().substringBefore('-').substringBefore('_') }

        fun rawId(entry: JsonObject): String? =
            (entry["audioTrackId"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

        fun langOf(entry: JsonObject, idx: Int): String? {
            rawId(entry)?.let { return it.substringBeforeLast('.') }
            val ci = ((entry["captionTrackIndices"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.intOrNull
            val cap = ci?.let { capTracks.getOrNull(it) } ?: return null
            return (cap["languageCode"] as? JsonPrimitive)?.contentOrNull
        }

        fun collect(list: List<JsonObject>, into: MutableMap<String, Pair<Long, Pair<String, String>>>) {
            for (f in list) {
                val id = ((f["audioTrack"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: continue
                val u = (f["url"] as? JsonPrimitive)?.contentOrNull ?: continue
                val m = (f["mimeType"] as? JsonPrimitive)?.contentOrNull ?: continue
                val audioOnly = m.startsWith("audio/")
                if (!audioOnly && !m.startsWith("video/")) continue
                val br = (f["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0
                val score = (if (audioOnly) 1_000_000L else 0L) + br
                val prev = into[id]
                if (prev == null || score > prev.first) into[id] = score to (u to m)
            }
        }
        val urlById = mutableMapOf<String, Pair<Long, Pair<String, String>>>()
        collect(adaptive, urlById)
        collect(muxed, urlById)

        val haveLangs = urlById.keys.map { base(it.substringBeforeLast('.')) }.toSet()
        val needWeb = meta.filterIndexed { i, t ->
            if (i == defIdx) return@filterIndexed false
            val bl = langOf(t, i)?.let(base) ?: return@filterIndexed false
            bl !in haveLangs
        }.isNotEmpty()
        if (needWeb) {
            runCatching {
                val body = buildJsonObject {
                    put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
                    put("context", buildJsonObject {
                        put("client", buildJsonObject {
                            put("clientName", "WEB"); put("clientVersion", "2.20241201.01.00")
                            put("hl", "en"); put("gl", "US")
                            if (visitorData.isNotBlank()) put("visitorData", visitorData)
                        })
                    })
                }
                val (wroot, _) = postJson(
                    "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                    body, YTM_UA, "https://www.youtube.com", "1", "2.20241201.01.00"
                )
                val wsd = wroot?.get("streamingData") as? JsonObject ?: return@runCatching
                collect((wsd["adaptiveFormats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList(), urlById)
                collect((wsd["formats"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList(), urlById)
            }.onFailure { LocalBridgeServer.log("audio-tracks WEB fill failed ($videoId): ${it.message}") }
        }

        fun display(lang: String): String {
            val l = lang.lowercase()
            return langNames[l] ?: langNames[l.substringBefore('-')]
                ?: lang.replaceFirstChar { c -> c.uppercase() }
        }

        val out = mutableListOf<VideoAudioTrack>()
        meta.forEachIndexed { i, entry ->
            val lang = langOf(entry, i) ?: return@forEachIndexed
            val rid = rawId(entry)
            val hit = (rid?.let { urlById[it] })
                ?: urlById.entries.firstOrNull { base(it.key.substringBeforeLast('.')) == base(lang) }?.value
                ?: return@forEachIndexed
            val isDefault = i == defIdx || (defLang != null && base(lang) == base(defLang))
            val isOriginal = defLang?.let { base(lang) == base(it) } ?: (i == defIdx)
            val label = display(lang) + if (isOriginal) " (Original)" else ""
            out.add(VideoAudioTrack(label, hit.second.first, hit.second.second, isDefault))
        }
        out.sortWith(
            compareByDescending<VideoAudioTrack> { it.isDefault }
                .thenByDescending { it.label.contains("(Original)") }
        )
        return out
    }

    suspend fun fetchComments(videoId: String): Pair<String, List<YtComment>> {
        val body1 = buildJsonObject { put("context", webYtCtx()); put("videoId", videoId) }
        val (root1, _) = postJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", body1, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
        if (root1 == null) return "" to emptyList()
        var token = ""
        var countTxt = ""
        fun findTok(el: JsonElement) {
            if (token.isNotBlank()) return
            when (el) {
                is JsonArray -> el.forEach { findTok(it) }
                is JsonObject -> {
                    (el["engagementPanelSectionListRenderer"] as? JsonObject)?.let { ep ->
                        val pid = (ep["panelIdentifier"] as? JsonPrimitive)?.contentOrNull ?: ""
                        if (pid.contains("comment", true)) {
                            if (countTxt.isBlank()) {
                                countTxt = runsText(((ep["header"] as? JsonObject)?.get("engagementPanelTitleHeaderRenderer") as? JsonObject)?.get("contextualInfo") as? JsonObject)
                            }
                            fun scanEp(x: JsonElement) {
                                if (token.isNotBlank()) return
                                when (x) {
                                    is JsonArray -> x.forEach { scanEp(it) }
                                    is JsonObject -> {
                                        val cc = (x["continuationCommand"] as? JsonObject)?.get("token")?.jsonPrimitive?.contentOrNull
                                        if (!cc.isNullOrBlank()) { token = cc; return }
                                        x.values.forEach { scanEp(it) }
                                    }
                                    else -> {}
                                }
                            }
                            scanEp(ep)
                        }
                    }
                    el.values.forEach { findTok(it) }
                }
                else -> {}
            }
        }
        findTok(root1)
        if (token.isBlank()) return countTxt to emptyList()
        val body2 = buildJsonObject { put("context", webYtCtx()); put("continuation", token) }
        val (root2, _) = postJson("https://www.youtube.com/youtubei/v1/next?prettyPrint=false", body2, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
        if (root2 == null) return countTxt to emptyList()
        val out = mutableListOf<YtComment>()
        fun parseCm(el: JsonElement) {
            when (el) {
                is JsonArray -> el.forEach { parseCm(it) }
                is JsonObject -> {
                    (el["commentEntityPayload"] as? JsonObject)?.let { cp ->
                        val props = cp["properties"] as? JsonObject
                        val auth = cp["author"] as? JsonObject
                        val tb = cp["toolbar"] as? JsonObject
                        val text = ((props?.get("content") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: ""
                        if (text.isNotBlank()) {
                            val author = (auth?.get("displayName") as? JsonPrimitive)?.contentOrNull ?: "User"
                            val av = (auth?.get("avatarThumbnailUrl") as? JsonPrimitive)?.contentOrNull ?: ""
                            val pub = (props?.get("publishedTime") as? JsonPrimitive)?.contentOrNull ?: ""
                            val lk = (tb?.get("likeCountNotliked") as? JsonPrimitive)?.contentOrNull
                                ?: (tb?.get("likeCountLiked") as? JsonPrimitive)?.contentOrNull ?: ""
                            out.add(YtComment(author, av, text, pub, lk))
                        }
                    }
                    (el["commentRenderer"] as? JsonObject)?.let { cr ->
                        val text = runsText(cr["contentText"] as? JsonObject)
                        if (text.isNotBlank()) {
                            val author = runsText(cr["authorText"] as? JsonObject).ifBlank { "User" }
                            val av = bestThumb(cr["authorThumbnail"] as? JsonObject)
                            val pub = runsText(cr["publishedTimeText"] as? JsonObject)
                            val lk = runsText(cr["voteCount"] as? JsonObject)
                            out.add(YtComment(author, av, text, pub, lk))
                        }
                    }
                    el.values.forEach { parseCm(it) }
                }
                else -> {}
            }
        }
        parseCm(root2)
        return countTxt to out.take(40)
    }


    private fun extractSearchChannels(el: JsonElement, out: MutableList<YtChannelCard>) {
        when (el) {
            is JsonArray -> el.forEach { extractSearchChannels(it, out) }
            is JsonObject -> {
                (el["channelRenderer"] as? JsonObject)?.let { ch ->
                    val id = (ch["channelId"] as? JsonPrimitive)?.contentOrNull ?: return@let
                    val title = runsText(ch["title"] as? JsonObject)
                    if (title.isBlank()) return@let
                    val av = bestThumb(ch["thumbnail"] as? JsonObject)
                    val s1 = runsText(ch["subscriberCountText"] as? JsonObject)
                    val s2 = runsText(ch["videoCountText"] as? JsonObject)
                    val handle = if (s1.startsWith("@")) s1 else ""
                    val subs = if (s1.startsWith("@")) s2 else s1
                    val vidsCnt = if (s1.startsWith("@")) "" else s2
                    out.add(YtChannelCard(id, title, handle, av, subs, vidsCnt))
                }
                el.values.forEach { extractSearchChannels(it, out) }
            }
            else -> {}
        }
    }

    suspend fun searchVideoFeedWithChannels(query: String): Pair<List<YtVideo>, List<YtChannelCard>> {
        ensureVisitorData()
        val url = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
        val body = buildJsonObject {
            put("context", webYtCtx())
            put("query", query)
        }
        val (root, _) = postJson(url, body, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
        val vids = mutableListOf<YtVideo>()
        val chs = mutableListOf<YtChannelCard>()
        if (root != null) {
            extractVideos(root, vids)
            extractSearchChannels(root, chs)
        }
        return vids.distinctBy { it.id } to chs.distinctBy { it.id }.take(5)
    }

    /**
     * Music search for albums / playlists (drives the Albums & Playlists chips
     * of the Library search screen). Albums are MPRE browse ids, playlists are
     * PL/OL/VL ids; results are capped at 20 entries.
     */
    suspend fun searchCollections(query: String, albums: Boolean): List<YtPlaylist> {
        if (query.isBlank()) return emptyList()
        ensureVisitorData()
        val body = buildJsonObject {
            put("context", webRemixCtx())
            put("query", query)
        }
        val (root, _) = postJson(
            "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
            body, YTM_UA, "https://music.youtube.com", "67", "1.20241201.01.00"
        )
        if (root == null) return emptyList()
        val out = mutableListOf<YtPlaylist>()

        fun consider(rawId: String?, title: String, thumb: String, sub: String) {
            val id = rawId?.removePrefix("VL")?.trim().orEmpty()
            if (id.isBlank() || title.isBlank() || id.startsWith("UC")) return
            val isAlbum = id.startsWith("MPRE")
            if (isAlbum != albums) return
            out.add(YtPlaylist(id, title, sub, thumb))
        }

        fun thumbOf(r: JsonObject): String {
            val direct = bestThumb(((r["thumbnailRenderer"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
            if (direct.isNotBlank()) return direct
            return bestThumb(r["thumbnail"] as? JsonObject)
                .ifBlank { "https://i.ytimg.com/vi/hqdefault.jpg" }
        }

        fun walk(el: JsonElement) {
            when (el) {
                is JsonArray -> el.forEach(::walk)
                is JsonObject -> {
                    (el["musicTwoRowItemRenderer"] as? JsonObject)?.let { r ->
                        val nav = (r["navigationEndpoint"] as? JsonObject)?.get("browseEndpoint") as? JsonObject
                        val bid = (nav?.get("browseId") as? JsonPrimitive)?.contentOrNull
                        consider(bid, runsText(r["title"] as? JsonObject), thumbOf(r), runsText(r["subtitle"] as? JsonObject))
                    }
                    (el["musicCardShelfRenderer"] as? JsonObject)?.let { r ->
                        val nav = (r["onTap"] as? JsonObject)?.get("browseEndpoint") as? JsonObject
                        val bid = (nav?.get("browseId") as? JsonPrimitive)?.contentOrNull
                        val title = runsText(r["title"] as? JsonObject)
                        val thumb = bestThumb(((r["thumbnail"] as? JsonObject)?.get("musicThumbnailRenderer") as? JsonObject)?.get("thumbnail") as? JsonObject)
                        consider(bid, title, thumb, runsText(r["subtitle"] as? JsonObject))
                    }
                    (el["playlistRenderer"] as? JsonObject)?.let { r ->
                        val pid = (r["playlistId"] as? JsonPrimitive)?.contentOrNull
                        consider(pid, runsText(r["title"] as? JsonObject), thumbOf(r), runsText(r["videoCountText"] as? JsonObject))
                    }
                    (el["lockupViewModel"] as? JsonObject)?.let { lv ->
                        val ct = (lv["contentType"] as? JsonPrimitive)?.contentOrNull ?: ""
                        val id = (lv["contentId"] as? JsonPrimitive)?.contentOrNull ?: ""
                        val isAlb = ct == "LOCKUP_CONTENT_TYPE_ALBUM" || id.startsWith("MPRE")
                        val isPl = ct == "LOCKUP_CONTENT_TYPE_PLAYLIST" || id.startsWith("PL") || id.startsWith("OL")
                        if ((albums && isAlb) || (!albums && isPl)) {
                            val meta = (lv["metadata"] as? JsonObject)?.get("lockupMetadataViewModel") as? JsonObject
                            val title = ((meta?.get("title") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: ""
                            val imgObj = lv["contentImage"] as? JsonObject
                            val col = (imgObj?.get("collectionThumbnailViewModel") as? JsonObject)?.get("primaryThumbnail") as? JsonObject
                            val tvm = (col?.get("thumbnailViewModel") as? JsonObject) ?: (imgObj?.get("thumbnailViewModel") as? JsonObject)
                            val srcs = (tvm?.get("image") as? JsonObject)?.get("sources") as? JsonArray
                            val thumb = ((srcs?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""
                            val sub = ((meta?.get("metadata") as? JsonObject)?.get("contentMetadataViewModel") as? JsonObject)
                                ?.get("metadataRows") as? JsonArray
                            val subTxt = ((sub?.getOrNull(0) as? JsonObject)?.get("metadataParts") as? JsonArray)
                                ?.firstOrNull()?.let { (((it as? JsonObject)?.get("text") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull } ?: ""
                            consider(id, title, thumb, subTxt)
                        }
                    }
                    el.values.forEach(::walk)
                }
                else -> {}
            }
        }
        walk(root)
        return out.distinctBy { it.id }.take(20)
    }

    private fun extractShorts(el: JsonElement, out: MutableList<YtVideo>, fallbackAuthor: String, fallbackAvatar: String, fallbackChId: String) {
        when (el) {
            is JsonArray -> el.forEach { extractShorts(it, out, fallbackAuthor, fallbackAvatar, fallbackChId) }
            is JsonObject -> {
                (el["shortsLockupViewModel"] as? JsonObject)?.let { s ->
                    val id = (((s["onTap"] as? JsonObject)?.get("innertubeCommand") as? JsonObject)
                        ?.get("reelWatchEndpoint") as? JsonObject)?.get("videoId")?.let { (it as? JsonPrimitive)?.contentOrNull } ?: return@let
                    val ov = s["overlayMetadata"] as? JsonObject
                    val title = ((ov?.get("primaryText") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: ""
                    if (title.isBlank()) return@let
                    val views = ((ov?.get("secondaryText") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: ""
                    val srcs = (s["thumbnail"] as? JsonObject)?.get("sources") as? JsonArray
                    val thumb = ((srcs?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                        ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
                    out.add(YtVideo(id, title, fallbackAuthor, views, "Shorts", thumb, fallbackAvatar, fallbackChId))
                }
                (el["reelItemRenderer"] as? JsonObject)?.let { r ->
                    val id = (r["videoId"] as? JsonPrimitive)?.contentOrNull ?: return@let
                    val title = runsText(r["headline"] as? JsonObject)
                    if (title.isBlank()) return@let
                    val views = runsText(r["viewCountText"] as? JsonObject)
                    val thumb = bestThumb(r["thumbnail"] as? JsonObject).ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
                    out.add(YtVideo(id, title, fallbackAuthor, views, "Shorts", thumb, fallbackAvatar, fallbackChId))
                }
                el.values.forEach { extractShorts(it, out, fallbackAuthor, fallbackAvatar, fallbackChId) }
            }
            else -> {}
        }
    }

    private fun extractChannelPlaylists(el: JsonElement, out: MutableList<YtChannelPlaylist>) {
        when (el) {
            is JsonArray -> el.forEach { extractChannelPlaylists(it, out) }
            is JsonObject -> {
                (el["gridPlaylistRenderer"] as? JsonObject)?.let { p ->
                    val id = (p["playlistId"] as? JsonPrimitive)?.contentOrNull ?: return@let
                    val title = runsText(p["title"] as? JsonObject)
                    if (title.isBlank()) return@let
                    val cnt = runsText(p["videoCountShortText"] as? JsonObject).ifBlank { runsText(p["videoCountText"] as? JsonObject) }
                    val thumb = bestThumb(p["thumbnail"] as? JsonObject)
                    out.add(YtChannelPlaylist(id, title, thumb, cnt))
                }
                (el["lockupViewModel"] as? JsonObject)?.let { lv ->
                    val ct = (lv["contentType"] as? JsonPrimitive)?.contentOrNull ?: ""
                    val id = (lv["contentId"] as? JsonPrimitive)?.contentOrNull ?: return@let
                    if (ct == "LOCKUP_CONTENT_TYPE_PLAYLIST" || id.startsWith("PL") || id.startsWith("OL")) {
                        val meta = (lv["metadata"] as? JsonObject)?.get("lockupMetadataViewModel") as? JsonObject
                        val title = ((meta?.get("title") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: return@let
                        val imgObj = lv["contentImage"] as? JsonObject
                        val col = (imgObj?.get("collectionThumbnailViewModel") as? JsonObject)?.get("primaryThumbnail") as? JsonObject
                        val tvm = (col?.get("thumbnailViewModel") as? JsonObject) ?: (imgObj?.get("thumbnailViewModel") as? JsonObject)
                        val srcs = (tvm?.get("image") as? JsonObject)?.get("sources") as? JsonArray
                        val thumb = ((srcs?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""
                        var cnt = ""
                        val overlays = tvm?.get("overlays") as? JsonArray
                        overlays?.forEach { ov ->
                            val badges = ((ov as? JsonObject)?.get("thumbnailOverlayBadgeViewModel") as? JsonObject)?.get("thumbnailBadges") as? JsonArray
                            badges?.forEach { b ->
                                val t = (((b as? JsonObject)?.get("thumbnailBadgeViewModel") as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull
                                if (!t.isNullOrBlank() && cnt.isBlank()) cnt = t
                            }
                        }
                        out.add(YtChannelPlaylist(id, title, thumb, cnt))
                    }
                }
                el.values.forEach { extractChannelPlaylists(it, out) }
            }
            else -> {}
        }
    }

    suspend fun fetchChannelProfile(rawId: String, rawName: String): YtChannelProfile? {
        ensureVisitorData()
        var chId = rawId.trim()
        if (chId.isBlank() && rawName.isNotBlank()) {
            val (_, chs) = searchVideoFeedWithChannels(rawName.trim())
            chId = chs.firstOrNull()?.id ?: ""
        }
        if (chId.isBlank()) return null

        val browseUrl = "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"
        suspend fun browseTab(params: String?): JsonObject? {
            val body = buildJsonObject {
                put("context", webYtCtx())
                put("browseId", chId)
                if (!params.isNullOrBlank()) put("params", params)
            }
            return postJson(browseUrl, body, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00").first
        }

        val (videosRoot, shortsRoot, playlistsRoot) = coroutineScope {
            val vDef = async(Dispatchers.IO) { browseTab("EgZ2aWRlb3PyBgQKAjoA") ?: browseTab(null) }
            val sDef = async(Dispatchers.IO) { browseTab("EgZzaG9ydHPyBgUKA5oBAA==") }
            val pDef = async(Dispatchers.IO) { browseTab("EglwbGF5bGlzdHPyBgQKAkIA") }
            Triple(vDef.await(), sDef.await(), pDef.await())
        }
        val mainRoot = videosRoot ?: shortsRoot ?: playlistsRoot ?: return null

        val meta = (mainRoot["metadata"] as? JsonObject)?.get("channelMetadataRenderer") as? JsonObject
        var title = (meta?.get("title") as? JsonPrimitive)?.contentOrNull ?: rawName.ifBlank { "Channel" }
        val desc = (meta?.get("description") as? JsonPrimitive)?.contentOrNull ?: ""
        var avatar = bestThumb(meta?.get("avatar") as? JsonObject)
        var banner = ""
        var handle = ""
        var subs = ""
        var isSub = false

        fun parseHeader(el: JsonElement?) {
            when (el) {
                is JsonArray -> el.forEach { parseHeader(it) }
                is JsonObject -> {
                    (el["c4TabbedHeaderRenderer"] as? JsonObject)?.let { h ->
                        if (title == "Channel") (h["title"] as? JsonPrimitive)?.contentOrNull?.let { if (it.isNotBlank()) title = it }
                        if (avatar.isBlank()) avatar = bestThumb(h["avatar"] as? JsonObject)
                        if (banner.isBlank()) banner = bestThumb(h["banner"] as? JsonObject)
                        if (handle.isBlank()) handle = runsText(h["channelHandleText"] as? JsonObject)
                        if (subs.isBlank()) subs = runsText(h["subscriberCountText"] as? JsonObject)
                    }
                    (el["pageHeaderRenderer"] as? JsonObject)?.let { phr ->
                        val pt = (phr["pageTitle"] as? JsonPrimitive)?.contentOrNull
                        if (!pt.isNullOrBlank() && title == "Channel") title = pt
                        val vm = (phr["content"] as? JsonObject)?.get("pageHeaderViewModel") as? JsonObject
                        if (banner.isBlank()) {
                            val srcs = (((vm?.get("banner") as? JsonObject)?.get("imageBannerViewModel") as? JsonObject)
                                ?.get("image") as? JsonObject)?.get("sources") as? JsonArray
                            banner = ((srcs?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""
                        }
                        if (avatar.isBlank()) {
                            val srcs = ((((vm?.get("image") as? JsonObject)?.get("decoratedAvatarViewModel") as? JsonObject)
                                ?.get("avatar") as? JsonObject)?.get("avatarViewModel") as? JsonObject)
                                ?.get("image")?.let { (it as? JsonObject)?.get("sources") as? JsonArray }
                            avatar = ((srcs?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""
                        }
                        val rows = ((vm?.get("metadata") as? JsonObject)?.get("contentMetadataViewModel") as? JsonObject)?.get("metadataRows") as? JsonArray
                        rows?.forEach { row ->
                            val parts = (row as? JsonObject)?.get("metadataParts") as? JsonArray
                            parts?.forEach { part ->
                                val txt = (((part as? JsonObject)?.get("text") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull ?: ""
                                if (txt.startsWith("@") && handle.isBlank()) handle = txt
                                else if ((txt.contains("subscriber", true) || txt.contains("подпис", true)) && subs.isBlank()) subs = txt
                            }
                        }
                    }
                    (el["subscribeButtonRenderer"] as? JsonObject)?.let { sb ->
                        if ((sb["subscribed"] as? JsonPrimitive)?.booleanOrNull == true) isSub = true
                    }
                    (el["subscribeButtonViewModel"] as? JsonObject)?.let { sb ->
                        val sc = sb["subscribeButtonContent"] as? JsonObject
                        if ((sc?.get("subscribed") as? JsonPrimitive)?.booleanOrNull == true) isSub = true
                    }
                    el.values.forEach { parseHeader(it) }
                }
                else -> {}
            }
        }
        parseHeader(mainRoot["header"])

        val rawVideos = mutableListOf<YtVideo>()
        if (videosRoot != null) extractVideos(videosRoot, rawVideos)
        val videos = rawVideos.distinctBy { it.id }.map { v ->
            v.copy(
                author = if (v.author.isBlank() || v.author == "YouTube") title else v.author,
                avatar = v.avatar.ifBlank { avatar },
                channelId = v.channelId.ifBlank { chId }
            )
        }
        val rawShorts = mutableListOf<YtVideo>()
        if (shortsRoot != null) extractShorts(shortsRoot, rawShorts, title, avatar, chId)
        val shorts = rawShorts.distinctBy { it.id }

        val rawPlaylists = mutableListOf<YtChannelPlaylist>()
        if (playlistsRoot != null) extractChannelPlaylists(playlistsRoot, rawPlaylists)
        val playlists = rawPlaylists.distinctBy { it.id }

        return YtChannelProfile(chId, title, handle, avatar, banner, subs, desc, isSub, videos, shorts, playlists)
    }

    suspend fun fetchYtPlaylist(playlistId: String): Pair<String, List<YtVideo>> {
        ensureVisitorData()
        val bid = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val url = "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"
        val body = buildJsonObject {
            put("context", webYtCtx())
            put("browseId", bid)
        }
        val (root, _) = postJson(url, body, YTM_UA, "https://www.youtube.com", "1", "2.20241201.00.00")
        if (root == null) return "Playlist" to emptyList()
        val title = (((root["metadata"] as? JsonObject)?.get("playlistMetadataRenderer") as? JsonObject)?.get("title") as? JsonPrimitive)?.contentOrNull
            ?: runsText((((root["header"] as? JsonObject)?.get("playlistHeaderRenderer") as? JsonObject)?.get("title") as? JsonObject))
            .ifBlank { "Playlist" }
        val vids = mutableListOf<YtVideo>()
        extractVideos(root, vids)
        return title to vids.distinctBy { it.id }
    }

}
