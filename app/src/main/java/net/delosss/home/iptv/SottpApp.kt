package net.delosss.home.iptv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import net.delosss.home.iptv.core.createHttpClient
import net.delosss.home.iptv.core.data.PlaylistRepository
import net.delosss.home.iptv.core.data.Settings
import net.delosss.home.iptv.core.guide.GuideRepository
import net.delosss.home.iptv.player.ChannelPlayer

class SottpApp : Application(), SingletonImageLoader.Factory {
    val userAgent = "sottp/${BuildConfig.VERSION_NAME}"
    val http by lazy { createHttpClient(userAgent) }
    val playlists by lazy { PlaylistRepository(this, http) }
    val guide by lazy { GuideRepository(this, http, playlists, BuildConfig.GUIDE_URL) }
    val settings by lazy { Settings(this) }

    override fun onCreate() {
        super.onCreate()
        ChannelPlayer.prepare(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
        .diskCache {
            DiskCache.Builder().directory(cacheDir.resolve("logos")).maxSizeBytes(64L * 1024 * 1024).build()
        }
        .crossfade(true)
        .build()
}
