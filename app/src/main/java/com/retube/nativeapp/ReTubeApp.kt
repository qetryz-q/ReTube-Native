package com.retube.nativeapp

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class ReTubeApp : Application() {
    companion object {
        val http: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
        }
        lateinit var mediaCache: SimpleCache
            private set
    }

    override fun onCreate() {
        super.onCreate()
        val cacheDir = File(cacheDir, "media_cache")
        val evictor = LeastRecentlyUsedCacheEvictor(256L * 1024 * 1024)
        mediaCache = SimpleCache(cacheDir, evictor, StandaloneDatabaseProvider(this))
    }
}
