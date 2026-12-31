package net.delosss.home.iptv.core.playlist

import android.net.Uri
import java.io.InputStream
import java.net.URI

internal data class ParsedChannel(
    val name: String,
    val url: String,
    val group: String?,
    val logo: String?,
    val tvgId: String?,
    val tvgName: String?,
    val headers: Map<String, String>,
    val archive: Archive?,
)

/**
 * Reads a channel list one line at a time. A line it cannot use is skipped and the rest stays.
 *
 * [channels] can be walked once. [isSingleStream] and [epgUrl] are final after that.
 */
internal class M3uParser(input: InputStream, private val baseUrl: String) {
    private val lines = LineReader(input)

    /** The file is one HLS stream, not a list: whatever [channels] gave is its segments. */
    var isSingleStream = false
        private set

    var epgUrl: String? = null
        private set

    fun channels(): Sequence<ParsedChannel> = sequence {
        var info: Info? = null
        var group: String? = null
        val headers = LinkedHashMap<String, String>()
        var common = emptyMap<String, String>()
        var count = 0

        while (true) {
            val line = lines.next() ?: break
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val attributes = attributes(line)
                    common = common + attributes
                    epgUrl = epgUrl ?: (attributes["url-tvg"] ?: attributes["x-tvg-url"])?.ifBlank { null }
                }
                line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) ||
                    line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) -> {
                    isSingleStream = true
                    return@sequence
                }
                line.startsWith("#EXTINF:", ignoreCase = true) -> info = parseInfo(line.substring(8))
                line.startsWith("#EXTGRP:", ignoreCase = true) -> group = line.substring(8).trim().ifEmpty { null }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> readVlcOption(line.substring(11), headers)
                line.startsWith("#") -> Unit
                else -> {
                    val pipe = line.indexOf('|')
                    val url = resolve(if (pipe < 0) line else line.substring(0, pipe), known = info != null)
                    if (url != null) {
                        if (pipe >= 0) readPipedHeaders(line.substring(pipe + 1), headers)
                        count++
                        val a = info?.attributes.orEmpty()
                        yield(
                            ParsedChannel(
                                name = info?.name?.ifEmpty { null } ?: a["tvg-name"]?.ifBlank { null } ?: "Channel $count",
                                url = url,
                                group = a["group-title"]?.trim()?.ifEmpty { null } ?: group,
                                logo = a["tvg-logo"]?.trim()?.takeIf(::isLogo),
                                tvgId = a["tvg-id"]?.ifBlank { null },
                                tvgName = a["tvg-name"]?.ifBlank { null },
                                headers = headers.toMap(),
                                archive = Archive.from(a, common),
                            ),
                        )
                    }
                    info = null
                    group = null
                    headers.clear()
                }
            }
        }
    }

    private class Info(val name: String, val attributes: Map<String, String>)

    /** `-1 tvg-id="x" group-title="A, B",Name, with a comma`: the name starts at the first comma outside quotes. */
    private fun parseInfo(text: String): Info {
        var quoted = false
        var comma = -1
        for (i in text.indices) {
            if (text[i] == '"') quoted = !quoted
            if (text[i] == ',' && !quoted) {
                comma = i
                break
            }
        }
        // A quote that was never closed hides every comma.
        if (comma < 0) comma = text.lastIndexOf(',')
        if (comma < 0) return Info("", attributes(text))
        return Info(text.substring(comma + 1).trim(), attributes(text.substring(0, comma)))
    }

    private fun attributes(text: String): Map<String, String> =
        ATTRIBUTE.findAll(text).associate { match ->
            val (key, inQuotes, bare) = match.destructured
            key.lowercase() to inQuotes.ifEmpty { bare }
        }

    private fun readVlcOption(option: String, headers: MutableMap<String, String>) {
        val name = when (option.substringBefore('=').trim().lowercase()) {
            "http-user-agent" -> "User-Agent"
            "http-referrer", "http-referer" -> "Referer"
            else -> return
        }
        headers.add(name, option.substringAfter('=', "").trim().removeSurrounding("\""))
    }

    /** `|User-Agent=Some%20Player&Referer=http://host/` */
    private fun readPipedHeaders(text: String, headers: MutableMap<String, String>) {
        for (pair in text.split('&')) {
            val key = pair.substringBefore('=', "").trim()
            if (key.isEmpty()) continue
            val name = when (key.lowercase()) {
                "user-agent", "http-user-agent" -> "User-Agent"
                "referer", "referrer", "http-referrer" -> "Referer"
                else -> key
            }
            headers.add(name, Uri.decode(pair.substringAfter('=')).trim())
        }
    }

    /** Leaves out what HTTP cannot carry; one such header would make every request of the channel fail. */
    private fun MutableMap<String, String>.add(name: String, value: String) {
        if (value.isEmpty() || !HEADER_NAME.matches(name) || value.any { it !in ' '..'~' }) return
        this[name] = value
    }

    private fun resolve(text: String, known: Boolean): String? {
        val url = text.trim().replace(" ", "%20")
        val scheme = url.substringBefore("://", "").lowercase()
        if (scheme in SCHEMES) return url.takeIf { it.length > scheme.length + 3 }
        // A relative address is trusted only after #EXTINF, else any line of text would become a channel.
        if (scheme.isNotEmpty() || !known || url.isEmpty()) return null
        return runCatching { URI(baseUrl).resolve(url).toString() }.getOrNull()
            ?.takeIf { it.substringBefore("://", "").lowercase() in SCHEMES }
    }

    private fun isLogo(url: String) =
        url.length <= 2048 && (url.startsWith("http://", true) || url.startsWith("https://", true))

    private companion object {
        val ATTRIBUTE = Regex("""([A-Za-z0-9_-]+)=(?:"([^"]*)"|([^\s",]+))""")
        val HEADER_NAME = Regex("[A-Za-z0-9-]+")

        // Network addresses only: a list from the internet must not open files on the TV.
        val SCHEMES = setOf(
            "http", "https", "rtsp", "rtsps", "rtmp", "rtmps", "rtmpt", "rtmpe",
            "rtp", "udp", "srt", "mms", "mmsh", "mmst",
        )
    }
}
