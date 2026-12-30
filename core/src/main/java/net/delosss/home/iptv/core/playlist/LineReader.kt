package net.delosss.home.iptv.core.playlist

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Reads text lines without knowing the encoding up front: each line is UTF-8 if it is valid UTF-8,
 * else Windows-1251. A line over [maxLine] bytes is dropped, so junk cannot fill the memory.
 */
internal class LineReader(private val input: InputStream, private val maxLine: Int = 1 shl 20) {
    private val buffer = ByteArray(64 * 1024)
    private var position = 0
    private var limit = 0
    private var line = ByteArray(1024)
    private var first = true
    private val utf8 = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)

    /** The next line without its line break, or null at the end. A dropped line comes back empty. */
    fun next(): String? {
        var length = 0
        var tooLong = false
        var any = false
        while (true) {
            if (position == limit) {
                limit = input.read(buffer)
                position = 0
                if (limit <= 0) {
                    limit = 0
                    if (!any) return null
                    break
                }
            }
            any = true
            val byte = buffer[position++]
            if (byte == '\n'.code.toByte()) break
            if (length == maxLine) {
                tooLong = true
                continue
            }
            if (length == line.size) line = line.copyOf(line.size * 2)
            line[length++] = byte
        }
        return if (tooLong) "" else decode(length)
    }

    private fun decode(length: Int): String {
        var start = 0
        if (first) {
            first = false
            if (length >= 3 && line[0] == 0xEF.toByte() && line[1] == 0xBB.toByte() && line[2] == 0xBF.toByte()) start = 3
        }
        val text = try {
            utf8.decode(ByteBuffer.wrap(line, start, length - start)).toString()
        } catch (_: CharacterCodingException) {
            String(line, start, length - start, WINDOWS_1251)
        }
        return text.trim()
    }

    private companion object {
        val WINDOWS_1251: Charset = Charset.forName("windows-1251")
    }
}
