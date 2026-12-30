package net.delosss.home.iptv.core.playlist

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Why a playlist could not be loaded. No message ever holds the link: it can have a personal key in it. */
sealed class PlaylistException(message: String) : Exception(message) {
    class BadLink : PlaylistException("Not an http or https link")
    class Http(val code: Int) : PlaylistException("HTTP $code")
    class Unreachable : PlaylistException("No connection")
    class NotAPlaylist : PlaylistException("No channels in the file")
    class TooBig : PlaylistException("The file is too big")
    class LinkLost : PlaylistException("The saved link cannot be read")
}

internal class PlaylistDownloader(private val http: OkHttpClient, private val cacheDir: File) {

    /** Saves the playlist to a temporary file, so that a broken download never touches the saved channels. */
    suspend fun <T> withDownload(url: HttpUrl, block: suspend (InputStream) -> T): T {
        val file = File.createTempFile("playlist", null, cacheDir)
        try {
            runInterruptible(Dispatchers.IO) { download(url, file) }
            return open(file).use { block(it) }
        } finally {
            file.delete()
        }
    }

    private fun download(url: HttpUrl, file: File) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw PlaylistException.Http(response.code)
                val input = response.body.byteStream()
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        // A link to a live channel instead of a list would download for ever.
                        if (total == 0L && !looksLikeText(buffer, read)) throw PlaylistException.NotAPlaylist()
                        total += read
                        if (total > MAX_BYTES) throw PlaylistException.TooBig()
                        output.write(buffer, 0, read)
                    }
                }
            }
        } catch (_: IOException) {
            // The original names the address, so it goes no further.
            throw PlaylistException.Unreachable()
        }
    }

    private fun looksLikeText(bytes: ByteArray, length: Int): Boolean {
        val gzip = length >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()
        return gzip || (0 until minOf(length, 1024)).none { bytes[it] == 0.toByte() }
    }

    private fun open(file: File): InputStream {
        val input = BufferedInputStream(file.inputStream())
        input.mark(2)
        val gzip = input.read() == 0x1F && input.read() == 0x8B
        input.reset()
        return if (gzip) GZIPInputStream(input, 64 * 1024) else input
    }

    private companion object {
        const val MAX_BYTES = 256L * 1024 * 1024
    }
}
