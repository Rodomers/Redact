package com.rds.mews.core

import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.rds.mews.core.media.MediaCacheManager
import com.rds.mews.localcore.CacheSizeOption
import com.rds.mews.repositories.MewsRepository

class MewsImageLoaderFactory(
    private val context: Context,
    private val maxDiskCacheBytes: Long? = null
) : ImageLoaderFactory {

    companion object {
        @Volatile
        var appliedDiskCacheBytes: Long = -1L
            private set
    }

    override fun newImageLoader(): ImageLoader {
        MediaCacheManager.performStartupCleanup(context)
        val enableProxy = if (MewsRepository.isInitialized) MewsRepository.proxyEnabled.value else false
        val diskCacheLimitBytes = maxDiskCacheBytes
            ?: if (MewsRepository.isInitialized) MewsRepository.imageCacheSize.value.bytes else CacheSizeOption.MB_100.bytes
        appliedDiskCacheBytes = diskCacheLimitBytes

        val httpClient = SharedHttpClient.createInstance(
            serverIp = MewsRepository.HUB_ADDRESS,
            rssHubKey = MewsRepository.SERVER_KEY,
            enableProxy = enableProxy
        ).okHttpClient.newBuilder()
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 128
                maxRequestsPerHost = 32
            })
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                response.newBuilder()
                    .header("Cache-Control", "max-age=43200")
                    .build()
            }
            .build()

        return ImageLoader.Builder(context)
            .components {
                add(coil.decode.SvgDecoder.Factory())
                add(coil.decode.GifDecoder.Factory())
            }
            .okHttpClient(httpClient)
            .memoryCache {
                MemoryCache.Builder(context)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("mews_image_cache"))
                    .maxSizeBytes(diskCacheLimitBytes)
                    .build()
            }
            .diskCachePolicy(CachePolicy.ENABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .crossfade(200)
            .build()
    }
}
