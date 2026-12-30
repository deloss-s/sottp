package net.delosss.home.iptv.core.guide

import android.content.Context
import android.database.SQLException
import androidx.room.Room
import androidx.room.withTransaction
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.delosss.home.iptv.core.data.GuideChannel
import net.delosss.home.iptv.core.data.PlaylistRepository
import net.delosss.home.iptv.core.playlist.PlaylistDownloader
import net.delosss.home.iptv.core.playlist.PlaylistException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.xmlpull.v1.XmlPullParserException

enum class GuideResult {
    Ready,

    /** Neither the playlist nor Settings has a link to a guide. */
    NoLink,

    /** The guide could not be downloaded or read. What was there before stays. */
    Failed,

    /** The guide has none of the playlist's channels. */
    NoMatch,
}

/**
 * The TV guide: from the link in Settings, else from the one in the playlist. The channels it does not have are
 * looked up in [commonLink] by name.
 */
class GuideRepository(
    context: Context,
    http: OkHttpClient,
    private val playlists: PlaylistRepository,
    private val commonLink: String,
) {
    private val db = Room.databaseBuilder(context.applicationContext, GuideDatabase::class.java, "guide.db")
        .fallbackToDestructiveMigration(true)
        .build()
    private val dao = db.guide()
    private val downloader = PlaylistDownloader(http, context.applicationContext.cacheDir)

    /** What is on now, by channel name. */
    suspend fun now(playlistId: Long): Map<String, Programme> =
        dao.now(playlistId, System.currentTimeMillis())
            .associate { it.channelName to Programme(it.title, it.description, it.start, it.stop) }

    /** What is on now and later. */
    suspend fun upcoming(playlistId: Long, channelName: String, limit: Int): List<Programme> =
        dao.upcoming(playlistId, channelName, System.currentTimeMillis(), limit)

    suspend fun delete(playlistId: Long) = db.withTransaction {
        dao.deleteLinks(playlistId)
        dao.deleteProgrammes(playlistId)
        dao.deleteLoad(playlistId)
    }

    /** Downloads the guide if there is none yet, or if it is older than [MAX_AGE_MS] or than the playlist. */
    suspend fun update(playlistId: Long, playlistUpdatedAt: Long, ownLink: String?): GuideResult =
        withContext(Dispatchers.IO) {
            val first = ownLink?.trim()?.ifEmpty { null } ?: playlists.guideLink(playlistId)
            val urls = (first.orEmpty().split(SEPARATOR) + commonLink).mapNotNull { link ->
                val trimmed = link.trim()
                (if ("://" in trimmed) trimmed else "http://$trimmed").toHttpUrlOrNull()
            }.distinct()
            if (urls.isEmpty()) {
                delete(playlistId)
                return@withContext GuideResult.NoLink
            }
            val source = urls.hashCode()
            val now = System.currentTimeMillis()
            val last = dao.load(playlistId)
            if (last != null && last.source == source && last.loadedAt > playlistUpdatedAt && now - last.loadedAt < MAX_AGE_MS) {
                return@withContext if (dao.linkCount(playlistId) == 0) GuideResult.NoMatch else GuideResult.Ready
            }
            val matcher = Matcher(playlists.guideChannels(playlistId))
            var read = 0
            urls.forEachIndexed { index, url ->
                try {
                    downloader.withDownload(url) { input ->
                        db.withTransaction {
                            if (read == 0) delete(playlistId)
                            load(playlistId, "$index:", input, matcher, now)
                        }
                    }
                    read++
                } catch (_: PlaylistException) {
                    // Another link may still work.
                } catch (_: IOException) {
                } catch (_: XmlPullParserException) {
                } catch (_: SQLException) {
                    // No space left, most likely.
                }
            }
            if (read == 0) return@withContext GuideResult.Failed
            dao.insert(LoadRow(playlistId, source, now))
            if (matcher.isEmpty) GuideResult.NoMatch else GuideResult.Ready
        }

    /** Must run in a transaction: a file that breaks off leaves nothing behind. */
    private suspend fun load(playlistId: Long, prefix: String, input: InputStream, matcher: Matcher, now: Long) {
        val batch = ArrayList<ProgrammeRow>(BATCH)
        matcher.startFile()
        XmltvParser(input).read(
            onChannel = matcher::add,
            wanted = { id, start, stop ->
                start < now + AHEAD_MS && (if (stop == 0L) start + UNKNOWN_LENGTH_MS else stop) > now && matcher.has(id)
            },
            onProgramme = {
                val stop = if (it.stop > it.start) it.stop else it.start + UNKNOWN_LENGTH_MS
                batch += ProgrammeRow(0, playlistId, prefix + it.channelId, it.start, stop, it.title, it.description)
                if (batch.size == BATCH) {
                    dao.insertProgrammes(batch)
                    batch.clear()
                }
            },
        )
        dao.insertProgrammes(batch)
        matcher.finishFile().toList().chunked(BATCH).forEach { links ->
            dao.insertLinks(links.map { (name, id) -> LinkRow(playlistId, name, prefix + id) })
        }
    }

    private companion object {
        val SEPARATOR = Regex("""[,\s]+(?=https?://)""", RegexOption.IGNORE_CASE)
        const val BATCH = 500
        const val HOUR_MS = 3_600_000L
        const val MAX_AGE_MS = 12 * HOUR_MS
        const val AHEAD_MS = 72 * HOUR_MS
        const val UNKNOWN_LENGTH_MS = 2 * HOUR_MS
    }
}

/** Finds the playlist's channels in a guide: by `tvg-id` first, then by name without "HD" and the like. */
private class Matcher(channels: List<GuideChannel>) {
    private val byId = HashMap<String, MutableList<String>>()
    private val byName = HashMap<String, MutableList<String>>()

    /** Channels matched in the files before this one, which keep what they have. */
    private val done = HashSet<String>()

    // For the file being read: channel name to guide id.
    private val exact = HashMap<String, String>()
    private val similar = HashMap<String, String>()
    private val ids = HashSet<String>()

    val isEmpty get() = done.isEmpty()

    init {
        channels.forEach { channel ->
            channel.tvgId?.let { byId.getOrPut(it.trim().lowercase()) { mutableListOf() } += channel.name }
            setOfNotNull(channel.tvgName, channel.name).map(::simple).filter { it.isNotEmpty() }.distinct().forEach {
                byName.getOrPut(it) { mutableListOf() } += channel.name
            }
        }
    }

    fun startFile() {
        exact.clear()
        similar.clear()
        ids.clear()
    }

    fun add(id: String, names: List<String>) {
        byId[id.lowercase()]?.forEach { if (it !in done) exact.putIfAbsent(it, id) }
        names.forEach { name ->
            byName[simple(name)]?.forEach { if (it !in done) similar.putIfAbsent(it, id) }
        }
        ids.clear()
    }

    fun has(id: String): Boolean {
        // The channels come before the programmes; a file without them can still be matched by id.
        if (ids.isEmpty()) {
            ids += exact.values
            ids += similar.values
        }
        if (id in ids) return true
        val found = byId[id.lowercase()]?.filter { it !in done && it !in exact }.orEmpty()
        found.forEach { exact[it] = id }
        if (found.isNotEmpty()) ids += id
        return found.isNotEmpty()
    }

    fun finishFile(): Map<String, String> {
        val links = similar + exact
        done += links.keys
        return links
    }

    private companion object {
        val BRACKETS = Regex("""\(.*?\)|\[.*?]""")
        val WORDS = Regex("""[^\p{L}\p{N}+]+""")
        val QUALITY = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h265", "double", "orig", "50fps")

        /** "Матч! Страна HD Double" and "Матч Страна" are the same channel; "+2" is another one. */
        fun simple(name: String): String = name.lowercase().replace('ё', 'е').replace(BRACKETS, " ")
            .split(WORDS).filter { it.isNotEmpty() && it !in QUALITY }.joinToString("")
    }
}
