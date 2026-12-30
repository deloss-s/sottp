package net.delosss.home.iptv.core.guide

import android.util.Xml
import java.io.InputStream
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.xmlpull.v1.XmlPullParser

internal class XmlProgramme(
    val channelId: String,
    val start: Long,
    /** 0 if the file does not say. */
    val stop: Long,
    val title: String,
    val description: String?,
)

/** Reads an XMLTV file as a stream: they can hold hundreds of megabytes. */
internal class XmltvParser(input: InputStream) {
    private val xml = Xml.newPullParser().apply { setInput(input, null) }

    /** [wanted] says by channel and time whether a programme is worth reading further. */
    suspend fun read(
        onChannel: (id: String, names: List<String>) -> Unit,
        wanted: (id: String, start: Long, stop: Long) -> Boolean,
        onProgramme: suspend (XmlProgramme) -> Unit,
    ) {
        while (true) {
            when (xml.next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.START_TAG -> when (xml.name) {
                    "channel" -> {
                        val id = xml.getAttributeValue(null, "id").orEmpty().trim()
                        val names = mutableListOf<String>()
                        children { if (it == "display-name") names += text() }
                        onChannel(id, names)
                    }
                    "programme" -> {
                        val id = xml.getAttributeValue(null, "channel").orEmpty().trim()
                        val start = time(xml.getAttributeValue(null, "start"))
                        val stop = time(xml.getAttributeValue(null, "stop"))
                        if (start != 0L && wanted(id, start, stop)) {
                            var title: String? = null
                            var description: String? = null
                            children {
                                when (it) {
                                    "title" -> text().let { text -> title = title ?: text.ifEmpty { null } }
                                    "desc" -> text().let { text -> description = description ?: text.ifEmpty { null } }
                                }
                            }
                            title?.let { onProgramme(XmlProgramme(id, start, stop, it, description?.take(1000))) }
                        }
                    }
                }
            }
        }
    }

    /** Calls [visit] for each tag directly inside the current one and stops at its end. */
    private inline fun children(visit: (String) -> Unit) {
        val depth = xml.depth
        while (true) {
            when (xml.next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.END_TAG -> if (xml.depth == depth) return
                XmlPullParser.START_TAG -> if (xml.depth == depth + 1) visit(xml.name)
            }
        }
    }

    /** The text of the current tag, up to its end. */
    private fun text(): String {
        val depth = xml.depth
        val text = StringBuilder()
        while (true) {
            when (xml.next()) {
                XmlPullParser.TEXT -> text.append(xml.text)
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.END_TAG -> if (xml.depth == depth) break
            }
        }
        return text.trim().toString()
    }

    /** `20261230190000 +0300`, also without the seconds or the zone (then it is UTC). 0 if it is not a time. */
    private fun time(text: String?): Long {
        val value = text?.trim() ?: return 0
        val digits = value.takeWhile { it in '0'..'9' }
        if (digits.length < 12) return 0
        fun part(from: Int, to: Int) = digits.substring(from, to).toInt()
        val local = try {
            LocalDateTime.of(
                part(0, 4), part(4, 6), part(6, 8), part(8, 10), part(10, 12),
                if (digits.length >= 14) part(12, 14) else 0,
            )
        } catch (_: DateTimeException) {
            return 0
        }
        val zone = value.drop(digits.length).trim().replace(":", "")
        val offset = zone.drop(1).takeIf { it.length == 4 }?.toIntOrNull()?.let { it / 100 * 3600 + it % 100 * 60 } ?: 0
        val seconds = local.toEpochSecond(ZoneOffset.UTC) - if (zone.startsWith("-")) -offset else offset
        return seconds * 1000
    }
}
