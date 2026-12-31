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

    /** What was on at [from] and later. */
    suspend fun since(playlistId: Long, channelName: String, from: Long, limit: Int): List<Programme> =
        dao.since(playlistId, channelName, from, limit)

    suspend fun delete(playlistId: Long) = db.withTransaction {
        dao.deleteLinks(playlistId)
        dao.deleteProgrammes(playlistId)
        dao.deleteLoad(playlistId)
    }

    /** Downloads the guide if there is none yet, or if it is older than [MAX_AGE_MS] or than the playlist. */
    suspend fun update(playlistId: Long, playlistUpdatedAt: Long, ownLink: String?): GuideResult =
        withContext(Dispatchers.IO) {
            val first = ownLink?.trim()?.ifEmpty { null } ?: playlists.guideLink(playlistId)
            val urls = (first.orEmpty().split(SEPARATOR) + commonLink.split(SEPARATOR)).mapNotNull { link ->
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
                start < now + AHEAD_MS && matcher.has(id) &&
                    (if (stop == 0L) start + UNKNOWN_LENGTH_MS else stop) > now - matcher.archiveDays(id) * DAY_MS
            },
            onProgramme = {
                val stop = if (it.stop > it.start) it.stop else it.start + UNKNOWN_LENGTH_MS
                matcher.found(it.channelId)
                // A week of the past is a lot of text for a TV to keep.
                val description = if (stop > now) it.description else it.description?.take(PAST_DESCRIPTION)
                batch += ProgrammeRow(0, playlistId, prefix + it.channelId, it.start, stop, it.title, description)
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
        const val DAY_MS = 24 * HOUR_MS
        const val PAST_DESCRIPTION = 300
        const val MAX_AGE_MS = 12 * HOUR_MS
        const val AHEAD_MS = 72 * HOUR_MS
        const val UNKNOWN_LENGTH_MS = 2 * HOUR_MS
    }
}

/**
 * Finds the playlist's channels in a guide: by `tvg-id` first, then by name without "HD" and the like. Only guide
 * channels that have programmes count, so that the next guide can fill in the rest.
 */
private class Matcher(channels: List<GuideChannel>) {
    private class Wanted(val channel: String, val rank: Int)
    private class Candidate(val guideId: String, val rank: Int)

    private val byId = HashMap<String, MutableList<String>>()
    private val byName = HashMap<String, MutableList<Wanted>>()
    private val archives = channels.filter { it.archiveDays > 0 }.associate { it.name to it.archiveDays }

    /** Channels matched in the files before this one, which keep what they have. */
    private val done = HashSet<String>()

    // For the file being read.
    private val candidates = HashMap<String, MutableList<Candidate>>()
    /** The guide channels that may be wanted, and how many days of their past. */
    private val ids = HashMap<String, Int>()
    private val withProgrammes = HashSet<String>()

    val isEmpty get() = done.isEmpty()

    init {
        // "AXN" in several countries has several programmes: without its country such a name says too little.
        val owners = HashMap<String, MutableSet<String>>()
        channels.forEach { channel ->
            val country = COUNTRY.matchEntire(channel.name)
            val name = simple(country?.groupValues?.get(2) ?: channel.name)
            owners.getOrPut(name) { HashSet() } += country?.groupValues?.get(1).orEmpty()
        }
        channels.forEach { channel ->
            channel.tvgId?.let { byId.getOrPut(it.trim().lowercase()) { mutableListOf() } += channel.name }
            want(simple(channel.name), channel.name, 1)
            channel.tvgName?.let { want(simple(it), channel.name, 1) }
            COUNTRY.matchEntire(channel.name)?.let { match ->
                val (code, rest) = match.destructured
                val name = simple(rest)
                if (name.isEmpty()) return@let
                want(name + simple(code), channel.name, 2)
                want(simple(code) + name, channel.name, 2)
                if (owners[name]?.size == 1) want(name, channel.name, 3)
            }
        }
    }

    private fun want(name: String, channel: String, rank: Int) {
        if (name.isNotEmpty()) byName.getOrPut(name) { mutableListOf() } += Wanted(channel, rank)
    }

    fun startFile() {
        candidates.clear()
        ids.clear()
        withProgrammes.clear()
    }

    fun add(id: String, names: List<String>) {
        addById(id)
        names.forEach { name -> byName[simple(name)]?.forEach { offer(it.channel, id, it.rank) } }
    }

    private fun addById(id: String) {
        byId[id.lowercase()]?.forEach { offer(it, id, 0) }
    }

    private fun offer(channel: String, id: String, rank: Int) {
        if (channel in done) return
        candidates.getOrPut(channel) { mutableListOf() } += Candidate(id, rank)
        ids[id] = maxOf(ids[id] ?: 0, archives[channel] ?: 0)
    }

    fun has(id: String): Boolean {
        // A file without a list of channels can still be matched by id.
        if (id !in ids) addById(id)
        return id in ids
    }

    fun archiveDays(id: String): Int = ids[id] ?: 0

    fun found(id: String) {
        withProgrammes += id
    }

    /** Channel name to guide id. */
    fun finishFile(): Map<String, String> {
        val links = HashMap<String, String>()
        candidates.forEach { (channel, list) ->
            list.filter { it.guideId in withProgrammes }.minByOrNull { it.rank }?.let { links[channel] = it.guideId }
        }
        done += links.keys
        return links
    }

    private companion object {
        /** "UA: ICTV HD" */
        val COUNTRY = Regex("""([A-Z]{2}):\s*(.+)""")
        val BRACKETS = Regex("""\(.*?\)|\[.*?]""")
        val WORDS = Regex("""[^\p{L}\p{N}+]+""")

        // Playlists mix Cyrillic and Latin letters that look the same: "НD", "Культуpa".
        const val CYRILLIC = "авекмнорстухі"
        const val LATIN = "abekmhopctyxi"
        val QUALITY = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hdr", "hevc", "h265", "double", "orig", "50fps")

        /** "Матч! Страна HD Double" and "Матч Страна" are the same channel; "+2" is another one. */
        fun simple(name: String): String {
            val text = name.lowercase().replace('ё', 'е').map { letter ->
                val index = CYRILLIC.indexOf(letter)
                if (index < 0) letter else LATIN[index]
            }.joinToString("")
            return text.replace(BRACKETS, " ").split(WORDS).filter { it.isNotEmpty() && it !in QUALITY }.joinToString("")
        }
    }
}
