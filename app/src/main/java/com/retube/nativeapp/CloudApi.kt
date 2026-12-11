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
data class CloudProfile(
    val uid: String = "", val name: String = "", val customName: String = "",
    val tag: String = "", val avatarUrl: String = "", val status: String = ""
)

@Serializable
data class FriendItem(
    val uid: String, val name: String, val tag: String = "", val avatarUrl: String = "",
    val friendshipStatus: String = "accepted", val isIncoming: Boolean = false,
    val statusText: String = "", val nowPlaying: String = ""
)

object CloudApi {
    private const val BASE = "https://retube-musical-cloud-api.savostam11.workers.dev"
    private val json = Json { ignoreUnknownKeys = true }
    private val JSON_MT = "application/json; charset=utf-8".toMediaType()

    fun computeGoogleUid(name: String, handle: String): String {
        val ident = "$name|$handle"
        val digest = MessageDigest.getInstance("SHA-256").digest(ident.toByteArray())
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

    suspend fun authSync(name: String, handle: String, avatarUrl: String): Pair<String?, CloudProfile?> {
        val guid = computeGoogleUid(name, handle)
        val body = buildJsonObject {
            put("google_uid", guid); put("name", name)
            put("google_handle", handle); put("avatar_url", avatarUrl)
        }
        val res = call("POST", "/auth/sync", null, body) ?: return null to null
        val token = (res["auth_token"] as? JsonPrimitive)?.contentOrNull
        val prof = (res["profile"] as? JsonObject)?.let(::parseProfile)
        return token to prof
    }

    suspend fun fetchFull(token: String): Pair<CloudProfile?, List<FriendItem>> {
        val res = call("GET", "/me/full", token) ?: return null to emptyList()
        val prof = (res["profile"] as? JsonObject)?.let(::parseProfile)
        val friends = (res["friends"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::parseFriend) } ?: emptyList()
        return prof to friends
    }

    suspend fun updateProfile(token: String, customName: String? = null, tag: String? = null, status: String? = null, nowPlaying: Track? = null): String? {
        val body = buildJsonObject {
            customName?.let { put("custom_name", it) }
            tag?.let { put("tag", it) }
            status?.let { put("status", it) }
            if (nowPlaying != null) {
                put("now_playing", buildJsonObject {
                    put("id", nowPlaying.id); put("title", nowPlaying.title)
                    put("artist", nowPlaying.artist); put("thumb", nowPlaying.thumb)
                    put("ts", System.currentTimeMillis() / 1000)
                })
            }
        }
        val res = call("PUT", "/profile", token, body) ?: return "Network error"
        return (res["error"] as? JsonPrimitive)?.contentOrNull
    }

    suspend fun addFriend(token: String, tagOrCode: String): String? {
        val res = call("POST", "/friends/add", token, buildJsonObject { put("tag", tagOrCode.trim()) }) ?: return "Network error"
        return (res["error"] as? JsonPrimitive)?.contentOrNull
    }

    suspend fun acceptFriend(token: String, uid: String): String? {
        val res = call("POST", "/friends/accept", token, buildJsonObject { put("uid", uid) }) ?: return "Network error"
        return (res["error"] as? JsonPrimitive)?.contentOrNull
    }

    suspend fun removeFriend(token: String, uid: String): Boolean {
        val res = call("DELETE", "/friends/$uid", token) ?: return false
        return (res["ok"] as? JsonPrimitive)?.booleanOrNull == true
    }

    private fun parseProfile(o: JsonObject) = CloudProfile(
        uid = (o["uid"] as? JsonPrimitive)?.contentOrNull ?: "",
        name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: "User",
        customName = (o["custom_name"] as? JsonPrimitive)?.contentOrNull ?: "",
        tag = (o["tag"] as? JsonPrimitive)?.contentOrNull ?: "",
        avatarUrl = (o["avatar_url"] as? JsonPrimitive)?.contentOrNull ?: "",
        status = (o["status"] as? JsonPrimitive)?.contentOrNull ?: ""
    )

    private fun parseFriend(o: JsonObject): FriendItem {
        val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: ""
        val c = o["cached"] as? JsonObject
        val np = c?.get("now_playing") as? JsonObject
        val npT = (np?.get("title") as? JsonPrimitive)?.contentOrNull ?: ""
        val npA = (np?.get("artist") as? JsonPrimitive)?.contentOrNull ?: ""
        val fStatus = (o["friendship_status"] as? JsonPrimitive)?.contentOrNull ?: "accepted"
        val incoming = (o["pending_incoming"] as? JsonPrimitive)?.booleanOrNull ?: false
        return FriendItem(
            uid = id,
            name = (c?.get("name") as? JsonPrimitive)?.contentOrNull ?: "Friend",
            tag = (c?.get("tag") as? JsonPrimitive)?.contentOrNull ?: "",
            avatarUrl = (c?.get("avatar") as? JsonPrimitive)?.contentOrNull ?: "",
            friendshipStatus = fStatus,
            isIncoming = incoming,
            statusText = (c?.get("status") as? JsonPrimitive)?.contentOrNull ?: "",
            nowPlaying = if (npT.isNotBlank()) "$npT — $npA" else ""
        )
    }
}
