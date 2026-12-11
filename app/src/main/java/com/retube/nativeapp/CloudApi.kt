package com.retube.nativeapp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest

@Serializable
data class BannerSticker(
    val id: String = "", val src: String = "",
    val x: Float = 50f, val y: Float = 50f,
    val size: Float = 54f, val rot: Float = 0f, val z: Int = 1
)

@Serializable
data class CloudProfile(
    val uid: String = "", val name: String = "", val googleName: String = "",
    val customName: String = "", val tag: String = "", val handle: String = "",
    val avatarUrl: String = "", val status: String = "", val bio: String = "",
    val mood: String = "Chummy", val theme: Int = 0,
    val frame: String = "aero", val banner: String = "aero",
    val stickers: List<BannerSticker> = emptyList(), val playsCount: Int = 0
)

@Serializable
data class FriendItem(
    val uid: String, val name: String, val tag: String = "", val avatarUrl: String = "",
    val friendshipStatus: String = "accepted", val isIncoming: Boolean = false,
    val statusText: String = "", val nowPlaying: String = "",
    val bio: String = "", val mood: String = "", val frame: String = "none",
    val banner: String = "classic", val stickers: List<BannerSticker> = emptyList(),
    val playsCount: Int = 0, val nowPlayingTrack: Track? = null, val top5: List<Track> = emptyList()
)

object CloudApi {
    private const val BASE = "https://retube-musical-cloud-api.savostam11.workers.dev"
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON_MT = "application/json; charset=utf-8".toMediaType()

    fun computeGoogleUid(name: String, handle: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$name|$handle".toByteArray())
        return "rtm_" + digest.joinToString("") { "%02x".format(it) }.take(12)
    }

    private suspend fun call(method: String, path: String, token: String?, body: JsonObject? = null): JsonObject? = withContext(Dispatchers.IO) {
        try {
            val rb = Request.Builder().url("$BASE$path")
            if (!token.isNullOrBlank()) rb.header("Authorization", "Bearer $token")
            val reqBody = body?.toString()?.toRequestBody(JSON_MT)
            when (method) {
                "POST" -> rb.post(reqBody ?: "{}".toRequestBody(JSON_MT))
                "PUT" -> rb.put(reqBody ?: "{}".toRequestBody(JSON_MT))
                "DELETE" -> rb.delete()
                else -> rb.get()
            }
            ReTubeApp.http.newCall(rb.build()).execute().use { resp ->
                val txt = resp.body?.string() ?: return@withContext null
                json.parseToJsonElement(txt) as? JsonObject
            }
        } catch (_: Exception) { null }
    }

    suspend fun rawCall(method: String, path: String, token: String?, bodyStr: String? = null): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val rb = Request.Builder().url("$BASE$path")
            if (!token.isNullOrBlank()) rb.header("Authorization", "Bearer $token")
            val reqBody = (bodyStr ?: "{}").toRequestBody(JSON_MT)
            when (method) {
                "POST" -> rb.post(reqBody)
                "PUT" -> rb.put(reqBody)
                "DELETE" -> rb.delete()
                else -> rb.get()
            }
            ReTubeApp.http.newCall(rb.build()).execute().use { resp ->
                resp.code to (resp.body?.string() ?: "{}")
            }
        } catch (e: Exception) { 500 to """{"error":"${e.message ?: "Network error"}"}""" }
    }

    suspend fun authSync(name: String, handle: String, avatarUrl: String): Pair<String?, CloudProfile?> {
        val body = buildJsonObject {
            put("google_uid", computeGoogleUid(name, handle))
            put("name", name); put("google_handle", handle); put("avatar_url", avatarUrl)
        }
        val res = call("POST", "/auth/sync", null, body) ?: return null to null
        val token = str(res, "token").ifBlank { str(res, "auth_token") }.ifBlank { null }
        val prof = (res["profile"] as? JsonObject)?.let(::parseProfile)
        return token to prof
    }

    suspend fun fetchFull(token: String): Pair<CloudProfile?, List<FriendItem>> {
        val res = call("GET", "/me/full", token) ?: return null to emptyList()
        val prof = (res["profile"] as? JsonObject)?.let(::parseProfile)
        val friends = (res["friends"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseFriend) } ?: emptyList()
        return prof to friends
    }

    suspend fun updateProfile(
        token: String, customName: String? = null, tag: String? = null, status: String? = null,
        bio: String? = null, mood: String? = null, frame: String? = null, banner: String? = null,
        stickers: List<BannerSticker>? = null, avatarUrl: String? = null, nowPlaying: Track? = null
    ): String? {
        val body = buildJsonObject {
            customName?.let { put("custom_name", it) }
            tag?.let { put("tag", it) }
            status?.let { put("status", it) }
            bio?.let { put("bio", it) }
            mood?.let { put("mood", it) }
            frame?.let { put("frame", it) }
            banner?.let { put("banner", it) }
            avatarUrl?.let { put("avatar_url", it) }
            stickers?.let { list ->
                put("stickers", buildJsonArray {
                    list.forEach { st ->
                        add(buildJsonObject {
                            put("id", st.id); put("src", st.src); put("x", st.x); put("y", st.y)
                            put("size", st.size); put("rot", st.rot); put("z", st.z)
                        })
                    }
                })
            }
            if (nowPlaying != null) {
                put("now_playing", buildJsonObject {
                    put("id", nowPlaying.id); put("title", nowPlaying.title)
                    put("artist", nowPlaying.artist); put("thumb", nowPlaying.thumb)
                    put("ts", System.currentTimeMillis() / 1000)
                })
            }
        }
        val res = call("PUT", "/profile", token, body) ?: return "Network error"
        return str(res, "error").ifBlank { null }
    }

    suspend fun addFriend(token: String, tagOrCode: String): String? {
        val res = call("POST", "/friends/add", token, buildJsonObject { put("tag", tagOrCode.trim()) }) ?: return "Network error"
        return str(res, "error").ifBlank { null }
    }

    suspend fun acceptFriend(token: String, uid: String): String? {
        val res = call("POST", "/friends/accept", token, buildJsonObject { put("uid", uid) }) ?: return "Network error"
        return str(res, "error").ifBlank { null }
    }

    suspend fun removeFriend(token: String, uid: String): Boolean {
        val res = call("DELETE", "/friends/$uid", token) ?: return false
        return (res["ok"] as? JsonPrimitive)?.booleanOrNull == true
    }

    private fun str(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull ?: ""
    private fun flt(o: JsonObject?, k: String, def: Float) = (o?.get(k) as? JsonPrimitive)?.floatOrNull ?: def
    private fun parseStickers(el: JsonElement?): List<BannerSticker> = (el as? JsonArray)?.mapNotNull { item ->
        val o = item as? JsonObject ?: return@mapNotNull null
        val src = str(o, "src"); if (src.isBlank()) return@mapNotNull null
        BannerSticker(
            id = str(o, "id").ifBlank { "stk_${src.hashCode()}" }, src = src,
            x = flt(o, "x", 50f), y = flt(o, "y", 50f),
            size = flt(o, "size", 54f), rot = flt(o, "rot", 0f),
            z = (o["z"] as? JsonPrimitive)?.intOrNull ?: 1
        )
    } ?: emptyList()

    private fun parseProfile(o: JsonObject) = CloudProfile(
        uid = str(o, "uid"), name = str(o, "name").ifBlank { "User" },
        googleName = str(o, "google_name"), customName = str(o, "custom_name"),
        tag = str(o, "tag"), handle = str(o, "handle"),
        avatarUrl = str(o, "avatar").ifBlank { str(o, "avatar_url") },
        status = str(o, "status"), bio = str(o, "bio"),
        mood = str(o, "mood").ifBlank { "Chummy" },
        theme = (o["theme"] as? JsonPrimitive)?.intOrNull ?: 0,
        frame = str(o, "frame").ifBlank { "aero" },
        banner = str(o, "banner").ifBlank { "aero" },
        stickers = parseStickers(o["stickers"]),
        playsCount = (o["plays_count"] as? JsonPrimitive)?.intOrNull ?: 0
    )

    private fun parseFriend(o: JsonObject): FriendItem {
        val c = o["cached"] as? JsonObject
        val np = c?.get("now_playing") as? JsonObject
        val npT = str(np, "title"); val npA = str(np, "artist"); val npId = str(np, "id")
        val npTrack = if (npId.isNotBlank() && npT.isNotBlank()) Track(npId, npT, npA, str(np, "thumb").ifBlank { "https://i.ytimg.com/vi/$npId/hqdefault.jpg" }) else null
        val top5List = (c?.get("top5") as? JsonArray)?.mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val tid = str(t, "id").ifBlank { str(t, "videoId") }; val tt = str(t, "title")
            if (tid.isBlank() || tt.isBlank()) null
            else Track(tid, tt, str(t, "artist"), str(t, "thumb").ifBlank { "https://i.ytimg.com/vi/$tid/hqdefault.jpg" })
        } ?: emptyList()
        return FriendItem(
            uid = str(o, "id"), name = str(c, "name").ifBlank { "Friend" },
            tag = str(c, "tag"), avatarUrl = str(c, "avatar").ifBlank { str(c, "avatar_url") },
            friendshipStatus = str(o, "friendship_status").ifBlank { "accepted" },
            isIncoming = (o["pending_incoming"] as? JsonPrimitive)?.booleanOrNull ?: false,
            statusText = str(c, "status"), nowPlaying = if (npT.isNotBlank()) "$npT - $npA" else "",
            bio = str(c, "bio"), mood = str(c, "mood"),
            frame = str(c, "frame").ifBlank { "none" }, banner = str(c, "banner").ifBlank { "classic" },
            stickers = parseStickers(c?.get("stickers")),
            playsCount = (c?.get("plays_count") as? JsonPrimitive)?.intOrNull ?: 0,
            nowPlayingTrack = npTrack, top5 = top5List
        )
    }
}
