package com.retube.nativeapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object AppUpdater {
    private const val RELEASE_API = "https://api.github.com/repos/qetryz-q/ReTube-Native/releases/tags/latest"
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val exec = Executors.newSingleThreadExecutor()

    @Volatile var state: String = "idle"
    @Volatile var progress: Int = 0
    @Volatile var downloadedBytes: Long = 0L
    @Volatile var totalBytes: Long = 0L
    @Volatile var errorMsg: String = ""

    private fun apkFile(ctx: Context): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        return File(dir, "ReTube-Native-update.apk")
    }

    @Suppress("DEPRECATION")
    fun currentBuildCode(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else pi.versionCode.toLong()
    } catch (_: Exception) { 1L }

    fun currentVersionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0.1.0"
    } catch (_: Exception) { "0.1.0" }

    suspend fun checkUpdateJson(ctx: Context): String = withContext(Dispatchers.IO) {
        val curCode = currentBuildCode(ctx)
        val curName = currentVersionName(ctx)
        val curLabel = "Build #$curCode ($curName)"
        try {
            val req = Request.Builder()
                .url("$RELEASE_API?cb=${System.currentTimeMillis()}")
                .header("Accept", "application/vnd.github+json")
                .header("Cache-Control", "no-cache, no-store")
                .header("User-Agent", "ReTube-Native-Updater")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext buildJsonObject {
                        put("update_available", false)
                        put("current_version", curLabel)
                        put("error", "GitHub HTTP ${resp.code}")
                    }.toString()
                }
                val root = json.parseToJsonElement(resp.body?.string() ?: "{}") as? JsonObject ?: buildJsonObject {}
                val relName = (root["name"] as? JsonPrimitive)?.contentOrNull ?: "Latest Build"
                val rawBody = (root["body"] as? JsonPrimitive)?.contentOrNull ?: ""
                val buildNum = Regex("""build:(\d+)""").find(rawBody)?.groupValues?.get(1)?.toLongOrNull()
                    ?: Regex("""#(\d+)""").find(relName)?.groupValues?.get(1)?.toLongOrNull()
                    ?: 0L
                val assets = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
                val apkAssets = assets.filter {
                    ((it["name"] as? JsonPrimitive)?.contentOrNull ?: "").endsWith(".apk", ignoreCase = true)
                }
                fun nameBuild(n: String): Long? = Regex("""b(\d+)\.apk""").find(n)?.groupValues?.get(1)?.toLongOrNull()
                // Version ground truth = the APK ASSET (that is what actually
                // gets installed); the body only labels the publish. Pick by
                // parsed build number — stale assets must never win by timestamp.
                val named = apkAssets.mapNotNull { a ->
                    val n = (a["name"] as? JsonPrimitive)?.contentOrNull ?: ""
                    nameBuild(n)?.let { it to a }
                }
                val apkAsset = named.maxByOrNull { it.first }?.second
                    ?: apkAssets.maxByOrNull { (it["updated_at"] as? JsonPrimitive)?.contentOrNull ?: "" }
                val assetBuild = nameBuild((apkAsset?.get("name") as? JsonPrimitive)?.contentOrNull ?: "")
                // If the body build runs ahead of every APK asset, a publish is
                // mid-flight and the new APK is not downloadable yet — do not
                // offer an update (startDownload re-checks the APK's own build).
                val publishInProgress = buildNum > 0 && assetBuild != null && buildNum > assetBuild
                val remoteBuild = assetBuild ?: buildNum
                val dlUrl = (apkAsset?.get("browser_download_url") as? JsonPrimitive)?.contentOrNull ?: ""
                val apkSize = (apkAsset?.get("size") as? JsonPrimitive)?.longOrNull ?: 0L
                val cleanNotes = rawBody.lines().filterNot { it.startsWith("build:") || it.startsWith("commit:") }.joinToString("\n").trim()
                val available = !publishInProgress && remoteBuild > curCode && dlUrl.isNotBlank()
                buildJsonObject {
                    put("update_available", available)
                    put("current_version", curLabel)
                    put("latest_version", if (remoteBuild > 0) "Build #$remoteBuild" else relName)
                    put("current_build", curCode)
                    put("remote_build", remoteBuild)
                    put("release_name", relName)
                    put("notes", cleanNotes.ifBlank { "New ReTube Native build from GitHub Actions." })
                    put("download_url", dlUrl)
                    put("apk_size", apkSize)
                }.toString()
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("update_available", false)
                put("current_version", curLabel)
                put("error", e.message ?: "Network error")
            }.toString()
        }
    }

    fun startDownload(ctx: Context, url: String): String {
        if (url.isBlank()) return """{"ok":false,"error":"Empty download URL"}"""
        if (state == "downloading") return """{"ok":true,"status":"downloading"}"""
        val appCtx = ctx.applicationContext
        state = "downloading"; progress = 0; downloadedBytes = 0L; totalBytes = 0L; errorMsg = ""
        exec.execute {
            try {
                val sep = if (url.contains("?")) "&" else "?"
                val req = Request.Builder()
                    .url("$url${sep}cb=${System.currentTimeMillis()}")
                    .header("Cache-Control", "no-cache, no-store")
                    .header("User-Agent", "ReTube-Native-Updater")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) { state = "error"; errorMsg = "HTTP ${resp.code}"; return@execute }
                    val body = resp.body ?: run { state = "error"; errorMsg = "Empty body"; return@execute }
                    val total = body.contentLength()
                    totalBytes = if (total > 0) total else 0L
                    val dest = apkFile(appCtx)
                    val tmp = File(dest.parentFile, dest.name + ".tmp")
                    body.byteStream().use { inp ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(16384)
                            var sum = 0L
                            while (true) {
                                val n = inp.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                sum += n
                                downloadedBytes = sum
                                if (total > 0) progress = ((sum * 100L) / total).toInt().coerceIn(0, 100)
                            }
                        }
                    }
                    if (dest.exists()) dest.delete()
                    tmp.renameTo(dest)
                    @Suppress("DEPRECATION")
                    val pkgInfo = appCtx.packageManager.getPackageArchiveInfo(dest.absolutePath, 0)
                    val dlCode = if (pkgInfo != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode else pkgInfo.versionCode.toLong()
                    } else 0L
                    val curCode = currentBuildCode(appCtx)
                    if (dlCode in 1..curCode) {
                        state = "error"
                        errorMsg = "Downloaded APK is Build #$dlCode (already installed #$curCode). Wait 1 min for GitHub release to finish."
                        return@execute
                    }
                    progress = 100; state = "ready"
                    installDownloadedApk(appCtx)
                }
            } catch (e: Exception) {
                state = "error"; errorMsg = e.message ?: "Download failed"
            }
        }
        return """{"ok":true,"status":"downloading"}"""
    }

    fun installDownloadedApk(ctx: Context): Boolean {
        val file = apkFile(ctx)
        if (!file.exists()) { state = "error"; errorMsg = "APK file not found"; return false }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            state = "permission_needed"
            try {
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(permIntent)
            } catch (_: Exception) {}
            return false
        }
        return try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            state = "ready"; true
        } catch (e: Exception) {
            state = "error"; errorMsg = e.message ?: "Installer error"; false
        }
    }

    fun statusJson(): String = buildJsonObject {
        put("state", state); put("progress", progress)
        put("downloaded", downloadedBytes); put("total", totalBytes); put("error", errorMsg)
    }.toString()
}
