// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * The title of a PDF (its document information's `/Title`), read without opening the file in the engine: a recovered entry (SH-11, WO-11) is named by it, and Home draws
 * one for every folder it finds, at every refresh. It looks at the end of the file (where the information of an updated file is) and at its start, and takes the LAST title it finds
 * (an incremental save adds a newer one after the older). Only a title written as a literal string `( ... )` or a hexadecimal string `< ... >` is read; a title in an object stream
 * (compressed) or in another form is not found, and the caller names the entry by its date instead. Never throws.
 */
object PdfTitle {
    private const val TAIL = 256 * 1024
    private const val HEAD = 64 * 1024
    private const val LONGEST = 120

    private val literal = Regex("""/Title\s*\(((?:[^()\\]|\\.)*)\)""", RegexOption.DOT_MATCHES_ALL)
    private val hex = Regex("""/Title\s*<([0-9A-Fa-f\s]+)>""")

    fun read(file: File): String? = try {
        val length = file.length()
        val tail = bytesOf(file, maxOf(0L, length - TAIL), length)
        find(tail) ?: if (length > TAIL) find(bytesOf(file, 0L, minOf(length, HEAD.toLong()))) else null
    } catch (_: IOException) {
        null
    }

    internal fun find(bytes: ByteArray): String? {
        val text = String(bytes, Charsets.ISO_8859_1)
        val lit = literal.findAll(text).lastOrNull()
        val hx = hex.findAll(text).lastOrNull()
        val pick = listOfNotNull(lit?.let { it.range.first to unescape(it.groupValues[1]) }, hx?.let { it.range.first to fromHex(it.groupValues[1]) }).maxByOrNull { it.first }?.second
        return pick?.trim()?.takeIf { it.isNotEmpty() }?.take(LONGEST)
    }

    private fun bytesOf(file: File, from: Long, to: Long): ByteArray = RandomAccessFile(file, "r").use { f ->
        f.seek(from)
        ByteArray((to - from).toInt()).also { f.readFully(it) }
    }

    /** A literal string's escapes, then the encoding: UTF-16BE when it starts with the byte order mark, else one byte per character (PDFDocEncoding is Latin-1 for the usual letters). */
    private fun unescape(raw: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '\\' || i + 1 >= raw.length) {
                out.append(c)
                i++
                continue
            }
            when (val n = raw[i + 1]) {
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                in '0'..'7' -> {
                    var j = i + 1
                    var v = 0
                    while (j < raw.length && j < i + 4 && raw[j] in '0'..'7') v = v * 8 + (raw[j++] - '0')
                    out.append((v and 0xFF).toChar())
                    i = j
                    continue
                }
                else -> out.append(n)
            }
            i += 2
        }
        return decode(out.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun fromHex(raw: String): String {
        val digits = raw.filter { !it.isWhitespace() }.let { if (it.length % 2 == 1) it + "0" else it }
        return decode(ByteArray(digits.length / 2) { digits.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
    }

    private fun decode(bytes: ByteArray): String =
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) else String(bytes, Charsets.ISO_8859_1)
}
