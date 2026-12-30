package net.delosss.home.iptv.core

import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.OkHttpClient

/** The one HTTP client: playlists, logos and channels share its connections. */
fun createHttpClient(userAgent: String): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        val builder = request.newBuilder()
        if (request.header("User-Agent") == null) builder.header("User-Agent", userAgent)
        // Links like http://name:password@host/ are common here, and OkHttp ignores that part.
        if (url.username.isNotEmpty() && request.header("Authorization") == null) {
            builder.header("Authorization", Credentials.basic(url.username, url.password))
        }
        chain.proceed(builder.build())
    }
    .build()
