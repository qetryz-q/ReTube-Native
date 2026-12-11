package com.retube.nativeapp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class Track(val id: String, val title: String, val artist: String, val thumb: String, val duration: String = "")

object InnerTube {
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON_MT = "application/json; charset=utf-8".toMediaType()
    private val YTM_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun webRemixCtx() = buildJsonObject {
        put("client", buildJsonObject {
            put("clientName", "WEB_REMIX")
            put("clientVersion", "1.20241201.01.00")
            put("hl", "en")
            put("gl", "US")
        })
    }

    private suspend fun postJson(url: String, body: JsonObject, ua: String = YTM_UA): JsonObject? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", ua)
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .post(body.toString().toRequestBody(JSON_MT))
                .build()
            ReTubeApp.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val txt = resp.body?.string() ?: return@withContext null
                json.parseToJsonElement(txt) as? JsonObject
            }
        } catch (_: Exception) { null }
    }

    suspend fun fetchHome(): List<Track> {
        val body = buildJsonObject { put("context", webRemixCtx()); put("browseId", "FEmusic_home") }
        val root = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", body) ?: return emptyList()
        return extractTracks(root).distinctBy { it.id }.take(40)
    }

    suspend fun searchMusic(query: String): List<Track> {
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("query", query)
            put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
        }
        val root = postJson("https://music.youtube.com/youtubei/v1/search?prettyPrint=false", body) ?: return emptyList()
        return extractTracks(root).distinctBy { it.id }.take(30)
    }

    suspend fun fetchRadio(videoId: String): List<Track> {
        val body = buildJsonObject {
            put("context", webRemixCtx()); put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId"); put("isAudioOnly", true)
        }
        val root = postJson("https://music.youtube.com/youtubei/v1/next?prettyPrint=false", body) ?: return emptyList()
        return extractTracks(root).filter { it.id != videoId }.distinctBy { it.id }.take(20)
    }

    suspend fun resolveAudioUrl(videoId: String): String? {
        val clients = listOf(
            buildJsonObject {
                put("clientName", "ANDROID_VR"); put("clientVersion", "1.60.19"); put("androidSdkVersion", 32)
                put("deviceMake", "Oculus"); put("deviceModel", "Quest 3"); put("osName", "Android"); put("osVersion", "12L")
                put("hl", "en"); put("gl", "US")
            } to "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; Quest 3 Build/SQ3A.220605.009.A1) gzip",
            buildJsonObject {
                put("clientName", "IOS"); put("clientVersion", "19.45.4"); put("deviceMake", "Apple")
                put("deviceModel", "iPhone16,2"); put("osName", "iPhone"); put("osVersion", "18.1.0.22B83")
                put("hl", "en"); put("gl", "US")
            } to "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)"
        )
        for ((client, ua) in clients) {
            val body = buildJsonObject {
                put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
                put("context", buildJsonObject { put("client", client) })
            }
            val root = postJson("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false", body, ua) ?: continue
            val formats = (root["streamingData"] as? JsonObject)?.get("adaptiveFormats") as? JsonArray ?: continue
            val best = formats.mapNotNull { it as? JsonObject }
                .filter { ((it["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "").startsWith("audio/") }
                .filter { !(it["url"] as? JsonPrimitive)?.contentOrNull.isNullOrBlank() }
                .maxByOrNull { (it["bitrate"] as? JsonPrimitive)?.intOrNull ?: 0 }
            val url = (best?.get("url") as? JsonPrimitive)?.contentOrNull
            if (!url.isNullOrBlank()) return url
        }
        return null
    }

    private fun extractTracks(el: JsonElement, out: MutableList<Track> = mutableListOf()): List<Track> {
        when (el) {
            is JsonArray -> el.forEach { extractTracks(it, out) }
            is JsonObject -> {
                (el["musicResponsiveListItemRenderer"] as? JsonObject)?.let { parseResponsive(it)?.let(out::add) }
                (el["musicTwoRowItemRenderer"] as? JsonObject)?.let { parseTwoRow(it)?.let(out::add) }
                (el["playlistPanelVideoRenderer"] as? JsonObject)?.let { parsePanel(it)?.let(out::add) }
                el.values.forEach { extractTracks(it, out) }
            }
            else -> {}
        }
        return out
    }

    private fun runsText(obj: JsonObject?): String =
        (obj?.get("runs") as? JsonArray)?.mapNotNull { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull }?.joinToString("") ?: ""

    private fun bestThumb(obj: JsonObject?): String =
        (((obj?.get("thumbnails") as? JsonArray)?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""

    private fun findVideoId(el: JsonElement?): String? {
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
        val artist = sub.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "YouTube Music" }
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
}
