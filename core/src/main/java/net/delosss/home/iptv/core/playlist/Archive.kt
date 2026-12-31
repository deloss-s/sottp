package net.delosss.home.iptv.core.playlist

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How a channel's past is asked for. [source] is the provider's own pattern, if it has one. */
internal class Archive(val days: Int, val type: String, val source: String?) {

    /** The address of [url] from [start] to [stop], all in seconds since 1970. */
    fun address(url: String, start: Long, stop: Long, now: Long): String = when {
        type == APPEND && source != null -> url + fill(source, start, stop, now)
        type == DEFAULT && source != null -> fill(source, start, stop, now)
        type == FLUSSONIC -> flussonic(url, start, stop) ?: shift(url, start, now)
        else -> shift(url, start, now)
    }

    companion object {
        const val APPEND = "append"
        const val DEFAULT = "default"
        const val FLUSSONIC = "flussonic"
        const val SHIFT = "shift"
        private const val MAX_DAYS = 14
        private const val USUAL_DAYS = 7
        private val OFF = setOf("0", "none", "disabled", "false")
        private val PLACE = Regex("""\$?\{([A-Za-z]+)(?::([^}]*))?\}""")
        private val FILE = Regex("""^([^?]*/)([^/?]*)(\?.*)?$""")

        /** From what `#EXTINF` says about the channel, or else `#EXTM3U` about all of them. Null: no archive. */
        fun from(channel: Map<String, String>, all: Map<String, String>): Archive? {
            fun find(vararg names: String) =
                names.firstNotNullOfOrNull { channel[it]?.trim()?.ifEmpty { null } }
                    ?: names.firstNotNullOfOrNull { all[it]?.trim()?.ifEmpty { null } }

            val named = find("catchup", "catchup-type")?.lowercase()
            if (named in OFF) return null
            val source = find("catchup-source")
            val stated = find("catchup-days", "timeshift", "tvg-rec")
            val days = if (stated != null) stated.toIntOrNull() ?: 0 else if (named != null || source != null) USUAL_DAYS else 0
            if (days <= 0) return null
            val type = when (named) {
                "append" -> APPEND
                "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> FLUSSONIC
                "shift", "timeshift" -> SHIFT
                "xc" -> return null // Xtream Codes has addresses of its own kind
                else -> if (source == null) SHIFT else if ("://" in source) DEFAULT else APPEND
            }
            return Archive(days.coerceAtMost(MAX_DAYS), type, source)
        }

        private fun shift(url: String, start: Long, now: Long) =
            url + (if ('?' in url) "&" else "?") + "utc=$start&lutc=$now"

        /** `/channel/index.m3u8` is `/channel/index-START-LENGTH.m3u8` in the past. */
        private fun flussonic(url: String, start: Long, stop: Long): String? {
            val (folder, file, query) = FILE.matchEntire(url)?.destructured ?: return null
            return when {
                file.endsWith(".m3u8") -> "$folder${file.removeSuffix(".m3u8")}-$start-${stop - start}.m3u8$query"
                file == "mpegts" || file.endsWith(".ts") -> "${folder}timeshift_abs-$start.ts$query"
                else -> null
            }
        }

        private fun fill(source: String, start: Long, stop: Long, now: Long): String = PLACE.replace(source) { match ->
            val (name, detail) = match.destructured
            fun time(seconds: Long) = if (detail.isEmpty()) seconds.toString() else format(seconds, detail)
            fun length(seconds: Long) = (seconds / (detail.toLongOrNull()?.takeIf { it > 0 } ?: 1)).toString()
            when (name) {
                "utc", "start" -> time(start)
                "utcend", "end" -> time(stop)
                "lutc", "now", "timestamp" -> time(now)
                "duration" -> length(stop - start)
                "offset" -> length(now - start)
                "Y", "m", "d", "H", "M", "S" -> format(start, name)
                else -> match.value
            }
        }

        /** `YmdHMS`: each letter is a part of the time, the rest stays as it is. */
        private fun format(seconds: Long, pattern: String): String {
            val time = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
            return pattern.map { letter ->
                PARTS[letter]?.let { DateTimeFormatter.ofPattern(it).format(time) } ?: letter.toString()
            }.joinToString("")
        }

        private val PARTS = mapOf('Y' to "yyyy", 'm' to "MM", 'd' to "dd", 'H' to "HH", 'M' to "mm", 'S' to "ss")
    }
}
