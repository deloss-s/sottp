package net.delosss.home.iptv.core.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.room.withTransaction
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import net.delosss.home.iptv.core.playlist.Archive
import net.delosss.home.iptv.core.playlist.M3uParser
import net.delosss.home.iptv.core.playlist.ParsedChannel
import net.delosss.home.iptv.core.playlist.PlaylistDownloader
import net.delosss.home.iptv.core.playlist.PlaylistException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** Where a channel plays from. */
class Stream internal constructor(
    val url: String,
    val headers: Map<String, String>,
    /** The decoder that worked last time, as given to [PlaylistRepository.rememberDecoder]. */
    val decoder: String?,
    internal val playlistId: Long,
    internal val name: String,
    private val archive: Archive?,
) {
    /** The address of what was on from [start] to [stop], in milliseconds since 1970. Null if there is no archive. */
    fun past(start: Long, stop: Long): String? =
        archive?.address(url, start / 1000, stop / 1000, System.currentTimeMillis() / 1000)
}

class PlaylistRepository(context: Context, http: OkHttpClient) {
    private val db = Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "sottp.db").build()
    private val dao = db.playlists()
    private val secrets = SecretBox()
    private val downloader = PlaylistDownloader(http, context.applicationContext.cacheDir)

    val playlists: Flow<List<Playlist>> = dao.playlists()

    fun channels(playlistId: Long): Flow<List<Channel>> = dao.channels(playlistId)

    suspend fun stream(channelId: Long): Stream? = dao.stream(channelId)?.let { row ->
        val headers = row.headers.lineSequence().filter { ": " in it }
            .associate { it.substringBefore(": ") to it.substringAfter(": ") }
        val archive = row.archiveType?.takeIf { row.archiveDays > 0 }?.let { Archive(row.archiveDays, it, row.archiveSource) }
        Stream(row.url, headers, row.decoder, row.playlistId, row.name, archive)
    }

    suspend fun rememberDecoder(stream: Stream, decoder: String) {
        try {
            dao.remember(DecoderRow(stream.playlistId, stream.name, decoder))
        } catch (_: SQLiteConstraintException) {
            // The playlist was deleted meanwhile.
        }
    }

    suspend fun forgetDecoders() = dao.forgetDecoders()

    /** Downloads the playlist and saves it only if there are channels in it. Throws [PlaylistException]. */
    suspend fun add(link: String, name: String): Playlist = withContext(Dispatchers.IO) {
        val url = parseLink(link)
        val title = name.trim().ifEmpty { url.host }
        downloader.withDownload(url) { input ->
            db.withTransaction {
                val id = dao.insert(PlaylistRow(name = title, link = secrets.seal(url.toString())))
                load(id, title, url, input)
            }
        }
    }

    /** Downloads the playlist again. If anything goes wrong, the channels stay as they were. */
    suspend fun refresh(id: Long): Playlist = withContext(Dispatchers.IO) {
        val row = dao.playlist(id) ?: throw PlaylistException.LinkLost()
        val url = secrets.open(row.link)?.toHttpUrlOrNull() ?: throw PlaylistException.LinkLost()
        downloader.withDownload(url) { input ->
            db.withTransaction {
                dao.deleteChannels(id)
                load(id, row.name, url, input)
            }
        }
    }

    /** The link to the TV guide that came with the playlist; there can be several, separated by commas. */
    internal suspend fun guideLink(id: Long): String? = dao.playlist(id)?.epgLink?.let(secrets::open)

    internal suspend fun guideChannels(id: Long): List<GuideChannel> = dao.guideChannels(id)

    suspend fun delete(id: Long) = dao.deletePlaylist(id)

    /** Must run in a transaction: throwing undoes what was written. */
    private suspend fun load(id: Long, name: String, url: HttpUrl, input: InputStream): Playlist {
        val parser = M3uParser(input, url.toString())
        var count = 0
        try {
            parser.channels().chunked(500).forEach { batch ->
                dao.insert(batch.map { it.toRow(id, ++count) })
            }
        } catch (_: IOException) {
            throw PlaylistException.NotAPlaylist() // damaged gzip
        }
        if (parser.isSingleStream) {
            dao.deleteChannels(id)
            count = 1
            dao.insert(listOf(ChannelRow(0, id, 1, name, null, null, null, null, url.toString(), "")))
        }
        if (count == 0) throw PlaylistException.NotAPlaylist()
        val now = System.currentTimeMillis()
        dao.setLoaded(id, count, parser.epgUrl?.let(secrets::seal), now)
        return Playlist(id, name, count, now)
    }

    private fun ParsedChannel.toRow(playlistId: Long, number: Int) = ChannelRow(
        playlistId = playlistId,
        number = number,
        name = name,
        group = group,
        logo = logo,
        tvgId = tvgId,
        tvgName = tvgName,
        url = url,
        headers = headers.entries.joinToString("\n") { "${it.key}: ${it.value}" },
        archiveDays = archive?.days ?: 0,
        archiveType = archive?.type,
        archiveSource = archive?.source,
    )

    private fun parseLink(link: String): HttpUrl {
        val text = link.trim()
        val full = if ("://" in text) text else "http://$text"
        return full.toHttpUrlOrNull()?.takeIf { '.' in it.host || ':' in it.host || it.host == "localhost" }
            ?: throw PlaylistException.BadLink()
    }
}
