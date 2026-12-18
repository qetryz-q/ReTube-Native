package com.retube.nativeapp

import android.app.Application
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.SvgDecoder
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class ReTubeApp : Application(), ImageLoaderFactory {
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
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, ex ->
            runCatching {
                val trace = ex.stackTraceToString()
                File(filesDir, "last_crash.txt").writeText("${java.util.Date()}\nThread: ${thread.name}\n$trace")
                LocalBridgeServer.log("FATAL CRASH: ${ex.javaClass.simpleName}: ${ex.message}")
            }
            prevHandler?.uncaughtException(thread, ex)
        }
        val prevCrash = File(filesDir, "last_crash.txt")
        if (prevCrash.exists()) {
            runCatching {
                LocalBridgeServer.log("PREVIOUS CRASH:\n" + prevCrash.readText().take(2000))
                prevCrash.delete()
            }
        }
        val cacheDir = File(cacheDir, "media_cache")
        val evictor = LeastRecentlyUsedCacheEvictor(256L * 1024 * 1024)
        mediaCache = SimpleCache(cacheDir, evictor, StandaloneDatabaseProvider(this))
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(http.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder()
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .build())
        }.build())
        .components {
            if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
            add(SvgDecoder.Factory())
        }
        .build()
}
