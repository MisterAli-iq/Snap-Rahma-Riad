package com.example.ui

import android.content.Context
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object TimeFormatter {

    fun formatRelativeArabic(timestampSec: Long): String {
        if (timestampSec <= 0L) return ""
        val nowSec = System.currentTimeMillis() / 1000L
        val diff = (nowSec - timestampSec).coerceAtLeast(0L)
        return when {
            diff < 60L -> "منذ لحظات"
            diff < 3600L -> {
                val mins = diff / 60L
                when (mins) {
                    1L -> "منذ دقيقة"
                    2L -> "منذ دقيقتين"
                    in 3L..10L -> "منذ $mins دقائق"
                    else -> "منذ $mins دقيقة"
                }
            }

            diff < 86400L -> {
                val hours = diff / 3600L
                when (hours) {
                    1L -> "منذ ساعة"
                    2L -> "منذ ساعتين"
                    in 3L..10L -> "منذ $hours ساعات"
                    else -> "منذ $hours ساعة"
                }
            }

            diff < 86400L * 30L -> {
                val days = diff / 86400L
                when (days) {
                    1L -> "منذ يوم"
                    2L -> "منذ يومين"
                    in 3L..10L -> "منذ $days أيام"
                    else -> "منذ $days يوماً"
                }
            }

            diff < 86400L * 365L -> {
                val months = (diff / (86400L * 30L)).coerceAtLeast(1L)
                when (months) {
                    1L -> "منذ شهر"
                    2L -> "منذ شهرين"
                    in 3L..10L -> "منذ $months أشهر"
                    else -> "منذ $months شهراً"
                }
            }

            else -> {
                val years = (diff / (86400L * 365L)).coerceAtLeast(1L)
                when (years) {
                    1L -> "منذ سنة"
                    2L -> "منذ سنتين"
                    in 3L..10L -> "منذ $years سنوات"
                    else -> "منذ $years سنة"
                }
            }
        }
    }

    fun formatDuration(seconds: Int?): String? {
        if (seconds == null || seconds <= 0) return null
        val mins = seconds / 60
        val secs = seconds % 60
        return "%d:%02d".format(mins, secs)
    }

    fun formatMediaPositionMs(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).toInt()
        val mins = totalSeconds / 60
        val secs = totalSeconds % 60
        return "%d:%02d".format(mins, secs)
    }
}

fun buildStoryImageLoader(context: Context): ImageLoader {
    val okHttp = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .addInterceptor { chain ->
            val original = chain.request()
            val cookie = com.example.data.SnapchatCookieBridge
                .getCookieIfWebViewActive(original.url.toString())
            val reqBuilder = original.newBuilder()
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                )
            if (!cookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookie)
            }
            chain.proceed(reqBuilder.build())
        }
        .build()

    return ImageLoader.Builder(context)
        .okHttpClient(okHttp)
        .memoryCache {
            coil.memory.MemoryCache.Builder(context)
                .maxSizePercent(0.25)
                .build()
        }
        .diskCache {
            coil.disk.DiskCache.Builder()
                .directory(java.io.File(context.cacheDir, "media_thumbs_cache"))
                .maxSizeBytes(80L * 1024L * 1024L)
                .build()
        }
        .respectCacheHeaders(false)
        .components {
            add(VideoFrameDecoder.Factory())
        }
        .crossfade(150)
        .build()
}
