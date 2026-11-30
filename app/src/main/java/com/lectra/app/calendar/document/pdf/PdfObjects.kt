package com.lectra.app.calendar.document.pdf

import com.lectra.app.calendar.document.DocumentException

/** PDF object model (ISO 32000-1 §7.3), limited to what text extraction needs. */
sealed class PdfObj

object PdfNull : PdfObj()

data class PdfBool(val value: Boolean) : PdfObj()

data class PdfNumber(val value: Double) : PdfObj() {
    val int: Int get() = value.toInt()
}

class PdfString(val bytes: ByteArray) : PdfObj() {
    fun latin1(): String = String(bytes, Charsets.ISO_8859_1)
}

data class PdfName(val name: String) : PdfObj()

data class PdfArray(val items: List<PdfObj>) : PdfObj()

data class PdfDict(val map: Map<String, PdfObj>) : PdfObj() {
    operator fun get(key: String): PdfObj? = map[key]
}

data class PdfRef(val number: Int, val generation: Int) : PdfObj()

class PdfStream(val dict: PdfDict, val raw: ByteArray) : PdfObj()

/** A content-stream operator (keyword that is not a PDF object). */
data class PdfOperator(val name: String) : PdfObj()

internal fun invalid(message: String = "This PDF could not be read."): Nothing =
    throw DocumentException(DocumentException.Reason.INVALID, message)

internal fun limit(message: String = "This PDF is too complex to read safely."): Nothing =
    throw DocumentException(DocumentException.Reason.LIMIT, message)

/**
 * Tokenizer and object parser over a byte array (§7.2, §7.3). Every loop is
 * bounded by the input size; nesting is bounded by [MAX_DEPTH].
 */
internal class PdfLexer(private val data: ByteArray, start: Int = 0, private val end: Int = data.size) {
    var pos: Int = start

    val atEnd: Boolean get() {
        skipWhitespace()
        return pos >= end
    }

    fun skipWhitespace() {
        while (pos < end) {
            val c = data[pos].toInt() and 0xFF
            if (isWhite(c)) {
                pos++
            } else if (c == '%'.code) {
                while (pos < end && data[pos].toInt() != 10 && data[pos].toInt() != 13) pos++
            } else {
                return
            }
        }
    }

    /** Next object, or an operator keyword in a content stream; null at the end. */
    fun next(depth: Int = 0): PdfObj? {
        if (depth > MAX_DEPTH) limit()
        skipWhitespace()
        if (pos >= end) return null
        val c = data[pos].toInt() and 0xFF
        return when {
            c == '/'.code -> readName()
            c == '('.code -> readLiteralString()
            c == '<'.code && peek(1) == '<'.code -> { pos += 2; readDict(depth) }
            c == '<'.code -> readHexString()
            c == '['.code -> { pos++; readArray(depth) }
            c == ']'.code || c == '>'.code || c == ')'.code || c == '}'.code || c == '{'.code -> {
                pos++
                PdfOperator(c.toChar().toString())
            }
            isNumberStart(c) -> readNumberOrRef()
            else -> readKeyword()
        }
    }

    private fun peek(offset: Int): Int = if (pos + offset < end) data[pos + offset].toInt() and 0xFF else -1

    private fun readDict(depth: Int): PdfDict {
        val map = LinkedHashMap<String, PdfObj>()
        while (true) {
            skipWhitespace()
            if (pos >= end) invalid()
            if (data[pos].toInt() == '>'.code && peek(1) == '>'.code) {
                pos += 2
                return PdfDict(map)
            }
            val key = next(depth + 1) as? PdfName ?: run {
                // Tolerate a stray token: skip it.
                continue
            }
            val value = next(depth + 1) ?: invalid()
            if (value is PdfOperator && value.name == ">") continue
            if (map.size < MAX_DICT_ENTRIES) map[key.name] = value
        }
    }

    private fun readArray(depth: Int): PdfArray {
        val items = ArrayList<PdfObj>()
        while (true) {
            skipWhitespace()
            if (pos >= end) invalid()
            if (data[pos].toInt() == ']'.code) {
                pos++
                return PdfArray(items)
            }
            val item = next(depth + 1) ?: invalid()
            if (items.size >= MAX_ARRAY_ITEMS) limit()
            items.add(item)
        }
    }

    private fun readName(): PdfName {
        pos++ // '/'
        val sb = StringBuilder()
        while (pos < end) {
            val c = data[pos].toInt() and 0xFF
            if (isWhite(c) || isDelimiter(c)) break
            if (c == '#'.code && pos + 2 < end) {
                val hex = String(data, pos + 1, 2, Charsets.ISO_8859_1).toIntOrNull(16)
                if (hex != null) {
                    sb.append(hex.toChar())
                    pos += 3
                    continue
                }
            }
            sb.append(c.toChar())
            pos++
            if (sb.length > 256) limit()
        }
        return PdfName(sb.toString())
    }

    private fun readLiteralString(): PdfString {
        pos++ // '('
        val out = java.io.ByteArrayOutputStream()
        var nesting = 1
        while (pos < end) {
            val c = data[pos].toInt() and 0xFF
            pos++
            when (c) {
                '('.code -> { nesting++; out.write(c) }
                ')'.code -> {
                    nesting--
                    if (nesting == 0) return PdfString(out.toByteArray())
                    out.write(c)
                }
                '\\'.code -> {
                    if (pos >= end) break
                    val e = data[pos].toInt() and 0xFF
                    pos++
                    when (e) {
                        'n'.code -> out.write(10)
                        'r'.code -> out.write(13)
                        't'.code -> out.write(9)
                        'b'.code -> out.write(8)
                        'f'.code -> out.write(12)
                        13 -> if (pos < end && data[pos].toInt() == 10) pos++ // line continuation
                        10 -> Unit
                        in '0'.code..'7'.code -> {
                            var value = e - '0'.code
                            var digits = 1
                            while (digits < 3 && pos < end && (data[pos].toInt() and 0xFF) in '0'.code..'7'.code) {
                                value = value * 8 + ((data[pos].toInt() and 0xFF) - '0'.code)
                                pos++
                                digits++
                            }
                            out.write(value and 0xFF)
                        }
                        else -> out.write(e)
                    }
                }
                else -> out.write(c)
            }
            if (out.size() > MAX_STRING) limit()
        }
        invalid()
    }

    private fun readHexString(): PdfString {
        pos++ // '<'
        val out = java.io.ByteArrayOutputStream()
        var high = -1
        while (pos < end) {
            val c = data[pos].toInt() and 0xFF
            pos++
            if (c == '>'.code) {
                if (high >= 0) out.write(high shl 4)
                return PdfString(out.toByteArray())
            }
            val v = Character.digit(c, 16)
            if (v < 0) continue
            if (high < 0) {
                high = v
            } else {
                out.write((high shl 4) or v)
                high = -1
            }
            if (out.size() > MAX_STRING) limit()
        }
        invalid()
    }

    private fun readNumberOrRef(): PdfObj {
        val first = readNumber()
        // "n g R" is an indirect reference.
        if (first.value >= 0 && first.value == Math.floor(first.value)) {
            val save = pos
            skipWhitespace()
            if (pos < end && isDigit(data[pos].toInt() and 0xFF)) {
                val second = readNumber()
                skipWhitespace()
                if (pos < end && data[pos].toInt() == 'R'.code && (pos + 1 >= end || isWhite(peek(1)) || isDelimiter(peek(1)))) {
                    pos++
                    return PdfRef(first.int, second.int)
                }
            }
            pos = save
        }
        return first
    }

    private fun readNumber(): PdfNumber {
        val start = pos
        if (data[pos].toInt() == '+'.code || data[pos].toInt() == '-'.code) pos++
        while (pos < end) {
            val c = data[pos].toInt() and 0xFF
            if (isDigit(c) || c == '.'.code) pos++ else break
        }
        val text = String(data, start, pos - start, Charsets.ISO_8859_1)
        return PdfNumber(text.toDoubleOrNull() ?: 0.0)
    }

    private fun readKeyword(): PdfObj {
        val start = pos
        while (pos < end) {
            val c = data[pos].toInt() and 0xFF
            if (isWhite(c) || isDelimiter(c)) break
            pos++
        }
        if (pos == start) {
            pos++
            return PdfOperator(String(data, start, 1, Charsets.ISO_8859_1))
        }
        return when (val word = String(data, start, pos - start, Charsets.ISO_8859_1)) {
            "true" -> PdfBool(true)
            "false" -> PdfBool(false)
            "null" -> PdfNull
            else -> PdfOperator(word)
        }
    }

    /** Skips inline image data after an `ID` operator, up to and including `EI`. */
    fun skipInlineImage() {
        if (pos < end) pos++ // single white space after ID
        while (pos + 1 < end) {
            if (data[pos].toInt() == 'E'.code && data[pos + 1].toInt() == 'I'.code &&
                (pos == 0 || isWhite(data[pos - 1].toInt() and 0xFF)) &&
                (pos + 2 >= end || isWhite(data[pos + 2].toInt() and 0xFF))
            ) {
                pos += 2
                return
            }
            pos++
        }
        pos = end
    }

    companion object {
        const val MAX_DEPTH = 64
        const val MAX_ARRAY_ITEMS = 200_000
        const val MAX_DICT_ENTRIES = 4_096
        const val MAX_STRING = 1_000_000

        fun isWhite(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
        fun isDelimiter(c: Int) = c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code ||
            c == '['.code || c == ']'.code || c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code
        fun isDigit(c: Int) = c in '0'.code..'9'.code
        fun isNumberStart(c: Int) = isDigit(c) || c == '+'.code || c == '-'.code || c == '.'.code
    }
}

/**
 * Runs [block] and turns a damaged part of a file into null, so the rest is
 * still read. Limits and cancellation are never hidden: they stop the import.
 */
internal inline fun <T> tolerant(block: () -> T): T? = try {
    block()
} catch (e: DocumentException) {
    if (e.reason == DocumentException.Reason.LIMIT || e.reason == DocumentException.Reason.CANCELLED) throw e
    null
} catch (_: RuntimeException) {
    null
}
