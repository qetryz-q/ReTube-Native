package com.retube.nativeapp

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.net.URLEncoder

class BridgeApi(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("retube_native", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var homeCache: Pair<Long, String>? = null
    @Volatile private var googleAcc: Triple<String, String, String>? = null

    init { InnerTube.authCookie = prefs.getString("google_cookie", "") ?: "" }

    private fun cloudToken(): String = prefs.getString("cloud_token", "") ?: ""

    fun saveCookie(cookie: String) {
        InnerTube.authCookie = cookie
        prefs.edit().putString("google_cookie", cookie).apply()
        googleAcc = null; homeCache = null
    }

    private suspend fun ensureCloudToken(): String {
        val tok = cloudToken()
        if (tok.isNotBlank()) return tok
        if (InnerTube.authCookie.isBlank()) return ""
        val acc = googleAcc ?: InnerTube.fetchGoogleAccount()?.also { googleAcc = it } ?: return ""
        val (newTok, _) = CloudApi.authSync(acc.first, acc.second, acc.third)
        if (!newTok.isNullOrBlank()) {
            prefs.edit().putString("cloud_token", newTok).apply()
            return newTok
        }
        return ""
    }

    private fun trackJson(t: Track) = buildJsonObject {
        put("videoId", t.id); put("title", t.title)
        put("artists", buildJsonArray { add(buildJsonObject { put("name", t.artist) }) })
        put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", t.thumb) }) })
        put("duration", t.duration); put("resultType", "song")
        if (t.setVideoId.isNotBlank()) put("setVideoId", t.setVideoId)
    }

    private fun loadTracks(key: String): List<Track> = try {
        prefs.getString(key, null)?.let { json.decodeFromString<List<Track>>(it) } ?: emptyList()
    } catch (_: Exception) { emptyList() }

    private fun saveTracks(key: String, list: List<Track>) = prefs.edit().putString(key, json.encodeToString(list)).apply()

    suspend fun dispatch(method: String, path: String, q: Map<String, String>, bodyStr: String): Pair<Int, String> {
        val body = runCatching { json.parseToJsonElement(bodyStr) as? JsonObject }.getOrNull()
        return when {
            path == "/api/status" -> {
                val auth = InnerTube.authCookie.isNotBlank()
                if (auth && googleAcc == null) googleAcc = InnerTube.fetchGoogleAccount()
                val tok = ensureCloudToken()
                val acc = googleAcc
                val hist = loadTracks("history_tracks")
                val out = buildJsonObject {
                    put("authenticated", auth)
                    put("account", buildJsonObject {
                        put("accountName", acc?.first ?: "Guest")
                        put("channelHandle", acc?.second ?: "@local")
                        put("accountPhotoUrl", acc?.third ?: "")
                    })
                    put("plays_count", prefs.getInt("plays_count", 0))
                    put("offline_count", OfflineManager.listTracks(ctx).size)
                    put("history", buildJsonArray { hist.take(30).forEach { add(trackJson(it)) } })
                    put("cloud", buildJsonObject { put("ready", tok.isNotBlank()); put("connected", tok.isNotBlank()) })
                }
                200 to out.toString()
            }
            path == "/api/home" -> {
                val fresh = q["fresh"] == "1"
                val now = System.currentTimeMillis()
                val cached = homeCache
                if (!fresh && cached != null && now - cached.first < 240_000L) return 200 to cached.second
                val shelves = InnerTube.fetchHomeShelves()
                LocalBridgeServer.log("GET /api/home -> ${shelves.size} shelves")
                val arr = buildJsonArray {
                    shelves.forEach { sh ->
                        add(buildJsonObject {
                            put("title", sh.title)
                            put("contents", buildJsonArray {
                                sh.items.forEach { it ->
                                    add(buildJsonObject {
                                        put("title", it.title)
                                        put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", it.thumb) }) })
                                        if (!it.videoId.isNullOrBlank()) {
                                            put("videoId", it.videoId)
                                            put("artists", buildJsonArray { add(buildJsonObject { put("name", it.subtitle.ifBlank { "YouTube Music" }) }) })
                                            put("resultType", "song")
                                        } else {
                                            it.playlistId?.let { pid -> put("playlistId", pid) }
                                            it.browseId?.let { bid -> put("browseId", bid) }
                                            put("description", it.subtitle)
                                        }
                                    })
                                }
                            })
                        })
                    }
                }.toString()
                if (shelves.isNotEmpty()) homeCache = now to arr
                200 to arr
            }
            path == "/api/search" -> {
                val query = q["q"] ?: ""
                val filter = q["filter"] ?: "songs"
                if (query.isBlank()) 200 to "[]"
                else when (filter) {
                    "artists" -> {
                        val (_, chs) = InnerTube.searchVideoFeedWithChannels(query)
                        200 to buildJsonArray {
                            chs.forEach { c ->
                                add(buildJsonObject {
                                    put("browseId", c.id)
                                    put("title", c.title)
                                    put("artist", c.handle.ifBlank { c.subscribers.ifBlank { c.title } })
                                    put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", c.avatar) }) })
                                    put("resultType", "artist")
                                })
                            }
                        }.toString()
                    }
                    "albums", "playlists" -> {
                        val cols = InnerTube.searchCollections(query, albums = filter == "albums")
                        200 to buildJsonArray {
                            cols.forEach { p ->
                                add(buildJsonObject {
                                    put("playlistId", p.id)
                                    put("title", p.title)
                                    put("artists", buildJsonArray {
                                        add(buildJsonObject {
                                            put("name", p.subtitle.ifBlank { if (filter == "albums") "Album" else "Playlist" })
                                        })
                                    })
                                    put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", p.thumb) }) })
                                    put("resultType", if (filter == "albums") "album" else "playlist")
                                })
                            }
                        }.toString()
                    }
                    else -> {
                        val list = InnerTube.searchMusic(query)
                        200 to buildJsonArray { list.forEach { add(trackJson(it)) } }.toString()
                    }
                }
            }
            path.startsWith("/api/artist/") -> {
                val cid = path.removePrefix("/api/artist/").substringBefore("?")
                val ch = if (cid.isBlank()) null else InnerTube.fetchChannelProfile(cid, "")
                if (ch == null) {
                    404 to """{"error":"Channel not found"}"""
                } else {
                    200 to buildJsonObject {
                        put("name", ch.title)
                        put("description", ch.description)
                        put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", ch.avatar) }) })
                        put("banner", ch.banner)
                        put("handle", ch.handle)
                        put("subscribers", ch.subscribers)
                        put("tracks", buildJsonArray {
                            ch.videos.forEach { v ->
                                add(trackJson(Track(v.id, v.title, v.author.ifBlank { "YouTube" }, v.thumb, v.duration)))
                            }
                        })
                    }.toString()
                }
            }
            path == "/api/liked" -> {
                val yt = InnerTube.fetchLikedSongs()
                val local = loadTracks("liked_tracks")
                val merged = (yt + local).distinctBy { it.id }
                if (yt.isNotEmpty()) saveTracks("liked_tracks", merged)
                200 to buildJsonArray { merged.forEach { add(trackJson(it)) } }.toString()
            }
            path == "/api/playlists" -> {
                val pls = InnerTube.fetchLibraryPlaylists()
                200 to buildJsonArray {
                    pls.forEach { p ->
                        add(buildJsonObject {
                            put("playlistId", p.id); put("title", p.title); put("count", p.subtitle)
                            put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", p.thumb) }) })
                        })
                    }
                }.toString()
            }
            path.startsWith("/api/playlist/") -> {
                val pid = path.removePrefix("/api/playlist/")
                val tracks = InnerTube.fetchPlaylistTracks(pid)
                200 to buildJsonObject {
                    put("title", "Playlist"); put("tracks", buildJsonArray { tracks.forEach { add(trackJson(it)) } })
                }.toString()
            }
            path.startsWith("/api/radio/") -> {
                val vid = path.removePrefix("/api/radio/")
                val tracks = InnerTube.fetchRadio(vid)
                200 to buildJsonArray { tracks.forEach { add(trackJson(it)) } }.toString()
            }
            path == "/api/wave/next" -> {
                val mood = (body?.get("mood") as? JsonPrimitive)?.contentOrNull ?: "any"
                val tracks = if (mood != "any" && mood.isNotBlank()) InnerTube.searchMusic("$mood music mix")
                else {
                    val seed = loadTracks("liked_tracks").randomOrNull() ?: InnerTube.fetchHome().randomOrNull()
                    if (seed != null) InnerTube.fetchRadio(seed.id) else emptyList()
                }
                200 to buildJsonObject { put("tracks", buildJsonArray { tracks.forEach { add(trackJson(it)) } }) }.toString()
            }
            path == "/api/like" -> {
                val trObj = (body?.get("track") as? JsonObject) ?: body
                val vid = (trObj?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: ""
                if (vid.isNotBlank()) {
                    val cur = loadTracks("liked_tracks")
                    val exists = cur.any { it.id == vid }
                    val upd = if (exists) cur.filterNot { it.id == vid } else {
                        val t = Track(vid, (trObj?.get("title") as? JsonPrimitive)?.contentOrNull ?: "Track",
                            (((trObj?.get("artists") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull ?: "",
                            "https://i.ytimg.com/vi/$vid/hqdefault.jpg")
                        listOf(t) + cur
                    }
                    saveTracks("liked_tracks", upd)
                }
                200 to """{"ok":true}"""
            }
            path == "/api/history/add" -> {
                prefs.edit().putInt("plays_count", prefs.getInt("plays_count", 0) + 1).apply()
                200 to """{"ok":true}"""
            }
            path == "/api/profile/me" -> {
                val tok = ensureCloudToken()
                if (tok.isBlank()) return 200 to """{"uid":"","code":"","friends":[],"stickers":[]}"""
                val (code, raw) = CloudApi.rawCall("GET", "/me/full", tok)
                val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return code to raw
                val prof = obj["profile"] as? JsonObject
                val merged = buildJsonObject {
                    put("uid", obj["uid"] ?: JsonPrimitive(""))
                    put("code", obj["code"] ?: JsonPrimitive(""))
                    put("profile", prof ?: buildJsonObject {})
                    put("friends", obj["friends"] ?: buildJsonArray {})
                    if (prof != null) {
                        listOf("tag", "custom_name", "status", "bio", "mood", "theme", "frame", "banner", "stickers", "plays_count").forEach { k ->
                            prof[k]?.let { put(k, it) }
                        }
                        prof["avatar"]?.let { put("custom_avatar", it) }
                    }
                }
                200 to merged.toString()
            }
            path == "/api/profile/sync" -> {
                val tok = ensureCloudToken()
                if (tok.isBlank()) return 200 to """{"ok":false,"error":"Not logged in"}"""
                val fixedBody = if (body != null && body.containsKey("custom_avatar")) {
                    buildJsonObject {
                        body.forEach { (k, v) -> put(k, v) }
                        body["custom_avatar"]?.let { put("avatar_url", it) }
                    }.toString()
                } else bodyStr
                val (code, raw) = CloudApi.rawCall("PUT", "/profile", tok, fixedBody)
                val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                val prof = obj?.get("profile") as? JsonObject
                val uid = (prof?.get("uid") as? JsonPrimitive)?.contentOrNull ?: ""
                val out = buildJsonObject {
                    put("ok", code in 200..299); put("code", if (uid.isNotBlank()) "RTM:$uid" else "")
                    prof?.let { put("profile", it) }
                    obj?.get("error")?.let { put("error", it) }
                }
                code to out.toString()
            }
            path == "/api/friends/refresh" -> {
                val tok = ensureCloudToken()
                if (tok.isBlank()) {
                    LocalBridgeServer.log("GET /api/friends/refresh -> no cloud token")
                    200 to "[]"
                } else {
                    val (code, raw) = CloudApi.rawCall("GET", "/friends", tok)
                    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                    val arr = obj?.get("friends") as? JsonArray
                    val nowMs = System.currentTimeMillis()
                    val cleaned = buildJsonArray {
                        arr?.forEach { el ->
                            val fObj = el as? JsonObject ?: return@forEach
                            val cached = fObj["cached"] as? JsonObject
                            val updRaw = (cached?.get("updated_at") as? JsonPrimitive)?.longOrNull ?: 0L
                            val updMs = if (updRaw > 1_000_000_000_000L) updRaw else updRaw * 1000L
                            val stale = updMs <= 0L || (nowMs - updMs) > 10L * 60L * 1000L
                            if (cached != null && stale && cached.containsKey("now_playing")) {
                                val newCached = buildJsonObject {
                                    cached.forEach { (k, v) -> if (k == "now_playing") put(k, JsonNull) else put(k, v) }
                                }
                                add(buildJsonObject { fObj.forEach { (k, v) -> put(k, if (k == "cached") newCached else v) } })
                            } else add(fObj)
                        }
                    }
                    LocalBridgeServer.log("GET /api/friends/refresh -> HTTP $code, count=${cleaned.size}")
                    200 to cleaned.toString()
                }
            }
            path == "/api/friends/add" -> {
                val tok = ensureCloudToken()
                val codeVal = (body?.get("code") as? JsonPrimitive)?.contentOrNull ?: ""
                val payload = buildJsonObject { put("tag", codeVal); put("code", codeVal) }.toString()
                CloudApi.rawCall("POST", "/friends/add", tok, payload)
            }
            path == "/api/friends/remove" -> {
                val tok = ensureCloudToken()
                val fid = (body?.get("id") as? JsonPrimitive)?.contentOrNull ?: ""
                CloudApi.rawCall("DELETE", "/friends/$fid", tok)
            }
            path == "/api/friends/ack" -> {
                val tok = ensureCloudToken()
                val fid = (body?.get("id") as? JsonPrimitive)?.contentOrNull ?: ""
                CloudApi.rawCall("POST", "/friends/accept", tok, buildJsonObject { put("uid", fid) }.toString())
            }
            path == "/api/tag/check" -> {
                val tag = URLEncoder.encode(q["tag"] ?: "", "UTF-8")
                CloudApi.rawCall("GET", "/tag/check?tag=$tag", ensureCloudToken())
            }
            path.startsWith("/api/reactions") -> {
                val sub = path.removePrefix("/api")
                CloudApi.rawCall(method, sub, ensureCloudToken(), if (method == "POST") bodyStr else null)
            }
            path == "/api/stickers/list" -> {
                val files = runCatching { ctx.assets.list("stickers")?.sorted() }.getOrNull() ?: emptyList()
                val out = buildJsonObject {
                    put("stickers", buildJsonArray {
                        files.forEach { fn ->
                            add(buildJsonObject { put("name", fn.substringBeforeLast('.')); put("url", "/assets/stickers/$fn") })
                        }
                    })
                    put("folder", "assets/stickers")
                }
                200 to out.toString()
            }
            path == "/api/stickers/resolve_url" -> {
                val u = (body?.get("url") as? JsonPrimitive)?.contentOrNull?.trim() ?: ""
                if (u.startsWith("http")) 200 to buildJsonObject { put("ok", true); put("url", u) }.toString()
                else 400 to """{"ok":false,"error":"Provide direct http(s) URL"}"""
            }
            path == "/api/save_cookie_string" -> {
                val c = (body?.get("cookie") as? JsonPrimitive)?.contentOrNull ?: ""
                if (c.isNotBlank()) { saveCookie(c); 200 to """{"ok":true}""" } else 400 to """{"ok":false,"error":"Empty cookie"}"""
            }
            path == "/api/logout" -> {
                InnerTube.authCookie = ""; googleAcc = null; homeCache = null
                prefs.edit().remove("google_cookie").remove("cloud_token").apply()
                200 to """{"ok":true}"""
            }
            path == "/api/bypass/status" -> 200 to """{"active":false,"mode":"native"}"""
            path == "/api/theme/custom/select" -> {
                val id = (body?.get("id") as? JsonPrimitive)?.contentOrNull?.trim() ?: ""
                val actFile = java.io.File(ctx.filesDir, "active_custom_theme.txt")
                if (id.isBlank()) {
                    if (actFile.exists()) actFile.delete()
                } else {
                    actFile.writeText(id, Charsets.UTF_8)
                }
                200 to buildJsonObject { put("ok", true); put("activeId", id) }.toString()
            }
            path == "/api/theme/custom" -> {
                val dir = java.io.File(ctx.filesDir, "custom_themes").apply { mkdirs() }
                val actFile = java.io.File(ctx.filesDir, "active_custom_theme.txt")
                val legacy = java.io.File(ctx.filesDir, "custom_theme.rttheme")
                if (legacy.exists()) {
                    val migrated = java.io.File(dir, "imported_1.rttheme")
                    if (!migrated.exists()) legacy.copyTo(migrated, overwrite = true)
                    if (!actFile.exists()) actFile.writeText("imported_1", Charsets.UTF_8)
                    legacy.delete()
                }
                when (method) {
                    "POST" -> {
                        if (bodyStr.isBlank()) {
                            if (actFile.exists()) actFile.delete()
                            200 to """{"ok":true,"cleared":true}"""
                        } else {
                            val parsedName = runCatching {
                                (Json.parseToJsonElement(bodyStr) as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Custom"
                            val slug = parsedName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "theme" }
                            val id = "${slug}_${System.currentTimeMillis() % 100000}"
                            java.io.File(dir, "$id.rttheme").writeText(bodyStr, Charsets.UTF_8)
                            actFile.writeText(id, Charsets.UTF_8)
                            200 to buildJsonObject { put("ok", true); put("id", id); put("activeId", id) }.toString()
                        }
                    }
                    "DELETE" -> {
                        val delId = q["id"]?.trim() ?: ""
                        if (delId.isNotBlank()) {
                            java.io.File(dir, "$delId.rttheme").delete()
                            if (actFile.exists() && actFile.readText(Charsets.UTF_8).trim() == delId) actFile.delete()
                        } else {
                            if (actFile.exists()) actFile.delete()
                        }
                        200 to """{"ok":true}"""
                    }
                    else -> {
                        val activeId = if (actFile.exists()) actFile.readText(Charsets.UTF_8).trim() else ""
                        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".rttheme") }?.sortedBy { it.lastModified() } ?: emptyList()
                        var activeRaw = ""
                        val listArr = buildJsonArray {
                            files.forEach { f ->
                                val id = f.name.removeSuffix(".rttheme")
                                val raw = runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
                                if (id == activeId) activeRaw = raw
                                val meta = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                                val name = (meta?.get("name") as? JsonPrimitive)?.contentOrNull ?: id
                                val author = (meta?.get("author") as? JsonPrimitive)?.contentOrNull ?: ""
                                add(buildJsonObject { put("id", id); put("name", name); put("author", author); put("raw", raw) })
                            }
                        }
                        200 to buildJsonObject {
                            put("active", activeRaw.isNotBlank())
                            put("activeId", if (activeRaw.isNotBlank()) activeId else "")
                            put("raw", activeRaw)
                            put("list", listArr)
                        }.toString()
                    }
                }
            }
            path == "/api/mytube/status" -> 200 to """{"running":true,"native":true}"""
            path == "/api/video/home" || path == "/api/video/search" -> {
                val list = InnerTube.fetchVideoFeed(if (path.endsWith("/search")) q["q"] else null)
                200 to buildJsonArray {
                    list.forEach { v ->
                        add(buildJsonObject {
                            put("id", v.id); put("title", v.title); put("author", v.author)
                            put("views", v.views); put("duration", v.duration); put("thumb", v.thumb)
                        })
                    }
                }.toString()
            }
            path == "/api/playlists/create" -> {
                val title = (body?.get("title") as? JsonPrimitive)?.contentOrNull?.trim() ?: ""
                if (title.isBlank()) 400 to """{"ok":false,"error":"Empty title"}"""
                else {
                    val ok = InnerTube.createPlaylist(title)
                    200 to if (ok) """{"ok":true}""" else """{"ok":false,"error":"Failed to create playlist"}"""
                }
            }
            path == "/api/playlists/add_track" -> {
                val pid = (body?.get("playlistId") as? JsonPrimitive)?.contentOrNull ?: ""
                val trObj = body?.get("track") as? JsonObject
                val vid = (trObj?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: (body?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: ""
                if (pid.isBlank() || vid.isBlank()) 400 to """{"ok":false,"error":"Missing playlistId or videoId"}"""
                else {
                    val ok = InnerTube.addTrackToPlaylist(pid, vid)
                    200 to if (ok) """{"ok":true}""" else """{"ok":false,"error":"Could not add to playlist"}"""
                }
            }
            path == "/api/playlists/remove_track" -> {
                val pid = (body?.get("playlistId") as? JsonPrimitive)?.contentOrNull ?: ""
                val vid = (body?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: ""
                val svid = (body?.get("setVideoId") as? JsonPrimitive)?.contentOrNull
                if (pid.isBlank() || vid.isBlank()) 400 to """{"ok":false,"error":"Missing playlistId or videoId"}"""
                else {
                    val ok = InnerTube.removeTrackFromPlaylist(pid, vid, svid)
                    200 to if (ok) """{"ok":true}""" else """{"ok":false,"error":"Could not remove from playlist"}"""
                }
            }
            path == "/api/offline/progress" -> {
                val active = OfflineManager.activeJobs("music")
                200 to buildJsonObject {
                    put("paused", OfflineManager.isPaused)
                    put("done", OfflineManager.batchDone.get())
                    put("failed", OfflineManager.batchFailed.get())
                    put("total", OfflineManager.batchTotal.get())
                    put("savedVersion", OfflineManager.savedVersion.get())
                    put("jobs", buildJsonArray {
                        active.forEach { j ->
                            add(buildJsonObject {
                                put("id", j.videoId); put("title", j.title); put("artist", j.author)
                                put("percent", j.percent); put("status", j.status)
                            })
                        }
                    })
                }.toString()
            }
            path == "/api/offline/pause" -> { OfflineManager.pauseDownloads(ctx); 200 to """{"ok":true,"paused":true}""" }
            path == "/api/offline/resume" -> { OfflineManager.resumeDownloads(ctx); 200 to """{"ok":true,"paused":false}""" }
            path == "/api/offline/cancel" -> { OfflineManager.cancelDownloads(ctx); 200 to """{"ok":true}""" }
            path == "/api/offline/repair" -> {
                200 to OfflineManager.scanAndRepairOffline(ctx)
            }
            path == "/api/offline/list" -> {
                val list = OfflineManager.listTracks(ctx)
                200 to buildJsonArray {
                    list.forEach { t ->
                        val localThumb = if (OfflineManager.getOfflineCoverFile(ctx, t.id) != null) "/api/offline/cover/${t.id}" else t.thumb
                        add(buildJsonObject {
                            put("videoId", t.id); put("title", t.title)
                            put("artists", buildJsonArray { add(buildJsonObject { put("name", t.artist) }) })
                            put("thumbnails", buildJsonArray { add(buildJsonObject { put("url", localThumb) }) })
                            put("duration", t.duration); put("offline", true)
                        })
                    }
                }.toString()
            }
            path == "/api/offline/save_batch" -> {
                val arr = (body?.get("tracks") as? JsonArray) ?: JsonArray(emptyList())
                val list = arr.mapNotNull { el ->
                    val trObj = el as? JsonObject ?: return@mapNotNull null
                    val vid = (trObj["videoId"] as? JsonPrimitive)?.contentOrNull ?: ""
                    if (vid.isBlank()) return@mapNotNull null
                    val title = (trObj["title"] as? JsonPrimitive)?.contentOrNull ?: "Track"
                    val artist = (((trObj["artists"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull ?: "YouTube Music"
                    val thumb = (((trObj["thumbnails"] as? JsonArray)?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                        ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                    val dur = (trObj["duration"] as? JsonPrimitive)?.contentOrNull ?: ""
                    Track(vid, title, artist, thumb, dur)
                }
                val queued = OfflineManager.enqueueBatch(ctx, list)
                200 to """{"ok":true,"queued":$queued,"total":${list.size}}"""
            }
            path == "/api/offline/save" -> {
                val trObj = (body?.get("track") as? JsonObject) ?: body
                val vid = (trObj?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: ""
                if (vid.isBlank()) 400 to """{"ok":false,"error":"Missing videoId"}"""
                else {
                    val title = (trObj?.get("title") as? JsonPrimitive)?.contentOrNull ?: "Track"
                    val artist = (((trObj?.get("artists") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull ?: "YouTube Music"
                    val thumb = (((trObj?.get("thumbnails") as? JsonArray)?.lastOrNull() as? JsonObject)?.get("url") as? JsonPrimitive)?.contentOrNull
                        ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                    val dur = (trObj?.get("duration") as? JsonPrimitive)?.contentOrNull ?: ""
                    val (ok, err) = OfflineManager.downloadTrack(ctx, Track(vid, title, artist, thumb, dur))
                    if (ok) 200 to """{"ok":true}""" else 500 to buildJsonObject { put("ok", false); put("error", err ?: "Failed") }.toString()
                }
            }
            path == "/api/offline/delete" -> {
                val vid = (body?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: ""
                if (vid.isNotBlank()) OfflineManager.deleteTrack(ctx, vid)
                200 to """{"ok":true}"""
            }
            path == "/api/download_dir/info" -> {
                val dir = OfflineManager.offlineDir(ctx).absolutePath
                200 to buildJsonObject { put("download_dir", dir); put("is_custom", false) }.toString()
            }
            path == "/api/check_update" -> 200 to AppUpdater.checkUpdateJson(ctx)
            path == "/api/update/download" -> {
                val url = (body?.get("url") as? JsonPrimitive)?.contentOrNull ?: ""
                200 to AppUpdater.startDownload(ctx, url)
            }
            path == "/api/update/status" -> 200 to AppUpdater.statusJson()
            path == "/api/update/install" -> {
                val ok = AppUpdater.installDownloadedApk(ctx)
                200 to buildJsonObject { put("ok", ok); put("state", AppUpdater.state); put("error", AppUpdater.errorMsg) }.toString()
            }
            path == "/api/img_color" -> {
                val imgUrl = q["url"]?.trim().orEmpty()
                val hex = extractImageColorHex(imgUrl)
                if (hex != null) 200 to buildJsonObject { put("ok", true); put("hex", hex) }.toString()
                else 200 to """{"ok":false}"""
            }
            else -> 200 to """{"ok":true}"""
        }
    }

    private fun extractImageColorHex(rawUrl: String): String? {
        if (rawUrl.isBlank() || rawUrl.startsWith("data:")) return null
        val bytes: ByteArray = try {
            when {
                rawUrl.startsWith("/api/offline/cover/") -> {
                    val cid = rawUrl.removePrefix("/api/offline/cover/").substringBefore("?")
                    OfflineManager.getOfflineCoverFile(ctx, cid)?.readBytes() ?: return null
                }
                rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> {
                    val req = okhttp3.Request.Builder().url(rawUrl)
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
                        .build()
                    ReTubeApp.http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return null
                        resp.body?.bytes() ?: return null
                    }
                }
                else -> return null
            }
        } catch (_: Throwable) { return null }
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return try {
            val w = bmp.width
            val h = bmp.height
            if (w <= 0 || h <= 0) return null
            val stepX = (w / 24).coerceAtLeast(1)
            val stepY = (h / 24).coerceAtLeast(1)
            var bestScore = 0.0
            var bestR = -1; var bestG = -1; var bestB = -1
            var sumR = 0L; var sumG = 0L; var sumB = 0L; var cnt = 0L
            val hsv = FloatArray(3)
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val px = bmp.getPixel(x, y)
                    val a = (px ushr 24) and 0xFF
                    if (a >= 128) {
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        sumR += r; sumG += g; sumB += b; cnt++
                        android.graphics.Color.RGBToHSV(r, g, b, hsv)
                        val sat = hsv[1].toDouble()
                        val v = hsv[2].toDouble()
                        if (sat > 0.22 && v > 0.20 && v < 0.96) {
                            val score = sat * 2.4 + (1.0 - kotlin.math.abs(v - 0.62))
                            if (score > bestScore) {
                                bestScore = score; bestR = r; bestG = g; bestB = b
                            }
                        }
                    }
                    x += stepX
                }
                y += stepY
            }
            if (bestR < 0) {
                if (cnt == 0L) return null
                bestR = (sumR / cnt).toInt(); bestG = (sumG / cnt).toInt(); bestB = (sumB / cnt).toInt()
            }
            String.format("#%02X%02X%02X", bestR.coerceIn(0, 255), bestG.coerceIn(0, 255), bestB.coerceIn(0, 255))
        } finally {
            bmp.recycle()
        }
    }

    suspend fun saveAvatarToCloud(url: String): String? {
        val tok = ensureCloudToken()
        if (tok.isBlank()) return null
        val (_, raw) = CloudApi.rawCall("PUT", "/profile", tok, buildJsonObject { put("avatar_url", url) }.toString())
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        return (obj?.get("profile") as? JsonObject)?.toString()
    }

    private fun videoJson(v: YtVideo) = buildJsonObject {
        put("id", v.id); put("title", v.title); put("author", v.author)
        put("views", v.views); put("duration", v.duration); put("thumb", v.thumb)
        put("published", ""); put("channelId", v.channelId); put("avatar", v.avatar)
    }

    suspend fun dispatchMyTube(method: String, path: String, q: Map<String, String>, bodyStr: String): Pair<Int, String> {
        return when {
            path == "/api/home" -> {
                val list = InnerTube.fetchVideoFeed(null, "FEwhat_to_watch")
                200 to buildJsonObject { put("videos", buildJsonArray { list.forEach { add(videoJson(it)) } }); put("continuation", JsonNull) }.toString()
            }
            path == "/api/search" -> {
                val (list, chs) = InnerTube.searchVideoFeedWithChannels(q["q"] ?: "")
                200 to buildJsonObject {
                    put("videos", buildJsonArray { list.forEach { add(videoJson(it)) } })
                    put("channels", buildJsonArray {
                        chs.forEach { c ->
                            add(buildJsonObject {
                                put("id", c.id); put("title", c.title); put("handle", c.handle)
                                put("avatar", c.avatar); put("subscribers", c.subscribers); put("videosCount", c.videosCount)
                            })
                        }
                    })
                    put("continuation", JsonNull)
                }.toString()
            }
            path == "/api/channel" -> {
                val ch = InnerTube.fetchChannelProfile(q["id"] ?: "", q["name"] ?: "")
                if (ch == null) {
                    200 to """{"error":"Channel not found"}"""
                } else {
                    200 to buildJsonObject {
                        put("id", ch.id); put("title", ch.title); put("handle", ch.handle)
                        put("avatar", ch.avatar); put("banner", ch.banner); put("subscribers", ch.subscribers)
                        put("description", ch.description); put("isSubscribed", ch.isSubscribed)
                        put("videos", buildJsonArray { ch.videos.forEach { add(videoJson(it)) } })
                        put("shorts", buildJsonArray { ch.shorts.forEach { add(videoJson(it)) } })
                        put("playlists", buildJsonArray {
                            ch.playlists.forEach { p ->
                                add(buildJsonObject {
                                    put("id", p.id); put("title", p.title); put("thumb", p.thumb); put("count", p.count)
                                })
                            }
                        })
                    }.toString()
                }
            }
            path.startsWith("/api/playlist/") -> {
                val plId = path.removePrefix("/api/playlist/").substringBefore("?")
                val (plTitle, vids) = InnerTube.fetchYtPlaylist(plId)
                200 to buildJsonObject {
                    put("id", plId); put("title", plTitle)
                    put("videos", buildJsonArray { vids.forEach { add(videoJson(it)) } })
                    put("continuation", JsonNull)
                }.toString()
            }
            path == "/api/subscriptions" -> {
                val list = InnerTube.fetchVideoFeed(null, "FEsubscriptions")
                200 to buildJsonObject { put("videos", buildJsonArray { list.forEach { add(videoJson(it)) } }); put("continuation", JsonNull) }.toString()
            }
            path == "/api/history" -> {
                val list = InnerTube.fetchVideoFeed(null, "FEhistory")
                200 to buildJsonObject { put("videos", buildJsonArray { list.forEach { add(videoJson(it)) } }); put("continuation", JsonNull) }.toString()
            }
            path == "/api/profile" -> {
                val acc = googleAcc ?: InnerTube.fetchGoogleAccount()?.also { googleAcc = it }
                val pls = InnerTube.fetchLibraryPlaylists()
                200 to buildJsonObject {
                    put("loggedIn", InnerTube.authCookie.isNotBlank())
                    put("name", acc?.first ?: "Guest"); put("handle", acc?.second ?: "@local"); put("avatar", acc?.third ?: "")
                    put("playlists", buildJsonArray {
                        pls.forEach { p -> add(buildJsonObject { put("id", p.id); put("title", p.title); put("count", p.subtitle); put("thumb", p.thumb) }) }
                    })
                }.toString()
            }
            path.startsWith("/api/video/") -> {
                val rawId = path.removePrefix("/api/video/").removeSuffix("/meta")
                val pb = InnerTube.fetchVideoPlayback(rawId)
                val (nextRoot, related) = InnerTube.fetchVideoNext(rawId)
                val wd = InnerTube.extractWatchDetails(nextRoot)
                if (pb == null) {
                    200 to """{"error":"Could not load video stream"}"""
                } else {
                    val primaryAudio = "/api/stream/$rawId"
                    val out = buildJsonObject {
                        put("id", pb.id); put("title", pb.title); put("author", pb.author)
                        put("channelId", pb.channelId); put("views", pb.views)
                        put("published", wd.published); put("avatar", wd.avatar)
                        put("subscribers", wd.subscribers)
                        put("description", pb.description); put("likes", wd.likes.ifBlank { "Like" })
                        put("qualities", buildJsonArray {
                            pb.qualities.forEach { q ->
                                val pu = LocalBridgeServer.registerProxyUrl(q.url, pb.ua, q.mime.substringBefore(";"))
                                add(buildJsonObject {
                                    put("label", q.label); put("height", q.height)
                                    put("fps", q.fps); put("adaptive", q.adaptive); put("url", pu)
                                })
                            }
                        })
                        put("audioUrl", primaryAudio)
                        put("audioTracks", buildJsonArray {
                            if (pb.audioTracks.isEmpty()) {
                                add(buildJsonObject { put("label", "Original"); put("url", primaryAudio) })
                            } else {
                                pb.audioTracks.forEach { t ->
                                    val pu = LocalBridgeServer.registerProxyUrl(t.url, pb.ua, t.mime.substringBefore(";"))
                                    add(buildJsonObject { put("label", t.label); put("url", pu) })
                                }
                            }
                        })
                        put("related", buildJsonArray { related.forEach { add(videoJson(it)) } })
                    }
                    200 to out.toString()
                }
            }
            path.startsWith("/api/comments/") -> {
                val vid = path.removePrefix("/api/comments/")
                val (cnt, items) = InnerTube.fetchComments(vid)
                200 to buildJsonObject {
                    put("count", cnt)
                    put("items", buildJsonArray {
                        items.forEach { c ->
                            add(buildJsonObject {
                                put("author", c.author); put("avatar", c.avatar)
                                put("text", c.text); put("published", c.published); put("likes", c.likes)
                            })
                        }
                    })
                }.toString()
            }
            path.startsWith("/api/ryd/") -> {
                val vid = path.removePrefix("/api/ryd/")
                val raw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val r = okhttp3.Request.Builder().url("https://returnyoutubedislikeapi.com/votes?videoId=$vid").build()
                        ReTubeApp.http.newCall(r).execute().use { if (it.isSuccessful) it.body?.string() else null }
                    }.getOrNull()
                }
                200 to (raw ?: """{"dislikes":0}""")
            }
            path.startsWith("/api/sponsorblock/") -> {
                val vid = path.removePrefix("/api/sponsorblock/")
                val raw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val u = "https://sponsor.ajay.app/api/skipSegments?videoID=$vid&categories=%5B%22sponsor%22,%22selfpromo%22,%22interaction%22,%22intro%22,%22outro%22%5D"
                        val r = okhttp3.Request.Builder().url(u).build()
                        ReTubeApp.http.newCall(r).execute().use { if (it.isSuccessful) it.body?.string() else null }
                    }.getOrNull()
                }
                200 to (raw ?: "[]")
            }
            path == "/api/download/start" -> {
                val b = runCatching { json.parseToJsonElement(bodyStr) as? JsonObject }.getOrNull()
                val vid = (b?.get("videoId") as? JsonPrimitive)?.contentOrNull ?: ""
                val title = (b?.get("title") as? JsonPrimitive)?.contentOrNull ?: vid
                val author = (b?.get("author") as? JsonPrimitive)?.contentOrNull ?: ""
                val qual = (b?.get("quality") as? JsonPrimitive)?.intOrNull ?: 720
                val target = (b?.get("target") as? JsonPrimitive)?.contentOrNull ?: "cache"
                if (vid.isBlank()) 400 to """{"ok":false,"error":"Missing videoId"}"""
                else {
                    val jid = OfflineManager.startVideoDownload(ctx, vid, title, author, qual, target)
                    200 to buildJsonObject { put("ok", true); put("jobId", jid) }.toString()
                }
            }
            path.startsWith("/api/download/status/") -> {
                val jid = path.removePrefix("/api/download/status/")
                val j = OfflineManager.getJob(jid)
                if (j == null) 404 to """{"status":"error","error":"Not found"}"""
                else 200 to buildJsonObject {
                    put("status", j.status); put("percent", j.percent)
                    put("total", j.totalStr); put("error", j.error)
                }.toString()
            }
            path == "/api/offline/videos" -> {
                val vids = OfflineManager.listOfflineVideos(ctx)
                val active = OfflineManager.activeJobs("video")
                200 to buildJsonObject {
                    put("dir", OfflineManager.offlineVideoDir(ctx).absolutePath)
                    put("videos", buildJsonArray {
                        vids.forEach { v ->
                            add(buildJsonObject {
                                put("id", v.id); put("title", v.title); put("author", v.author)
                                put("quality", v.quality); put("size", v.size); put("thumb", v.thumb)
                            })
                        }
                    })
                    put("paused", OfflineManager.isVideoPaused)
                    put("active", buildJsonArray {
                        active.forEach { j ->
                            add(buildJsonObject {
                                put("jobId", j.jobId); put("id", j.videoId); put("title", j.title); put("author", j.author)
                                put("percent", j.percent); put("total", j.totalStr); put("status", j.status)
                            })
                        }
                    })
                }.toString()
            }
            path == "/api/offline/video/pause" -> { OfflineManager.pauseVideoDownloads(ctx); 200 to """{"ok":true,"paused":true}""" }
            path == "/api/offline/video/resume" -> { OfflineManager.resumeVideoDownloads(ctx); 200 to """{"ok":true,"paused":false}""" }
            path == "/api/offline/video/cancel" -> {
                val jid = (runCatching { json.parseToJsonElement(bodyStr) as? JsonObject }.getOrNull()?.get("jobId") as? JsonPrimitive)?.contentOrNull
                OfflineManager.cancelVideoDownloads(ctx, jid)
                200 to """{"ok":true}"""
            }
            path.startsWith("/api/offline/videos/") && method == "DELETE" -> {
                val vid = path.removePrefix("/api/offline/videos/")
                OfflineManager.deleteOfflineVideo(ctx, vid)
                200 to """{"ok":true}"""
            }
            path == "/api/sync/state" -> 200 to """{"liked":[],"watchLater":[]}"""
            path == "/api/suggest" -> {
                val term = q["q"] ?: ""
                val out = if (term.isBlank()) "[]" else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val enc = java.net.URLEncoder.encode(term, "UTF-8")
                        val r = okhttp3.Request.Builder().url("https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$enc").build()
                        ReTubeApp.http.newCall(r).execute().use { resp ->
                            val arr = Json.parseToJsonElement(resp.body?.string() ?: "[]") as? JsonArray
                            arr?.getOrNull(1)?.toString() ?: "[]"
                        }
                    }.getOrDefault("[]")
                }
                200 to out
            }
            else -> 200 to """{"ok":true}"""
        }
    }

}
