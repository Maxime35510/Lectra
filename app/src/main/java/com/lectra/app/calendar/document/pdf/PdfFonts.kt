package com.lectra.app.calendar.document.pdf

/** One character code of a shown string: its text, advance width (glyph space / 1000) and word-spacing flag. */
internal class PdfGlyph(val text: String, val width: Double, val singleByteSpace: Boolean)

/**
 * Character decoding and widths of one PDF font (ISO 32000-1 §9.6–9.10).
 * Unicode comes from the font's ToUnicode map first, then its encoding.
 * Characters that cannot be mapped become U+FFFD and are counted.
 */
internal class PdfFont(private val file: PdfFile, dict: PdfDict) {
    val baseFont: String = (file.resolve(dict["BaseFont"]) as? PdfName)?.name.orEmpty()
    val bold: Boolean = baseFont.contains("Bold", ignoreCase = true) || baseFont.contains("Black", ignoreCase = true) ||
        baseFont.contains("Heavy", ignoreCase = true)
    private val subtype = (file.resolve(dict["Subtype"]) as? PdfName)?.name
    private val composite = subtype == "Type0"
    private val toUnicode: CMap? = (file.resolve(dict["ToUnicode"]) as? PdfStream)
        ?.let { runCatching { CMap.parse(file.decode(it)) }.getOrNull() }

    /** Codespace of a composite font (byte lengths), from an embedded CMap; Identity-H/V use two bytes. */
    private val encodingCMap: CMap? = if (composite) {
        (file.resolve(dict["Encoding"]) as? PdfStream)?.let { runCatching { CMap.parse(file.decode(it)) }.getOrNull() }
    } else {
        null
    }

    private val simpleMap: Array<String?> = if (composite) arrayOfNulls(0) else simpleEncoding(dict)

    // Widths
    private val firstChar = (file.resolve(dict["FirstChar"]) as? PdfNumber)?.int ?: 0
    private val widths: List<Double> = (file.resolve(dict["Widths"]) as? PdfArray)?.items
        ?.map { (file.resolve(it) as? PdfNumber)?.value ?: 0.0 }.orEmpty()
    private val missingWidth: Double
    private val cidWidths = HashMap<Int, Double>()
    private val defaultCidWidth: Double

    /** Type 3 glyph widths are in glyph space: scaled by the font matrix. */
    private val widthScale: Double = if (subtype == "Type3") {
        ((file.resolve(dict["FontMatrix"]) as? PdfArray)?.items?.firstOrNull()?.let { (file.resolve(it) as? PdfNumber)?.value } ?: 0.001) * 1000
    } else {
        1.0
    }

    init {
        val descriptor = file.dict(dict["FontDescriptor"])
        missingWidth = (file.resolve(descriptor?.get("MissingWidth")) as? PdfNumber)?.value ?: DEFAULT_WIDTH
        var dw = 1000.0
        if (composite) {
            val descendant = (file.resolve(dict["DescendantFonts"]) as? PdfArray)?.items?.firstOrNull()?.let(file::dict)
            dw = (file.resolve(descendant?.get("DW")) as? PdfNumber)?.value ?: 1000.0
            (file.resolve(descendant?.get("W")) as? PdfArray)?.let { readCidWidths(it.items) }
        }
        defaultCidWidth = dw
    }

    private fun readCidWidths(items: List<PdfObj>) {
        var i = 0
        while (i < items.size && cidWidths.size < 70_000) {
            val first = (file.resolve(items[i]) as? PdfNumber)?.int ?: return
            val next = file.resolve(items.getOrNull(i + 1))
            if (next is PdfArray) {
                next.items.forEachIndexed { k, w -> (file.resolve(w) as? PdfNumber)?.let { cidWidths[first + k] = it.value } }
                i += 2
            } else {
                val last = (next as? PdfNumber)?.int ?: return
                val w = (file.resolve(items.getOrNull(i + 2)) as? PdfNumber)?.value ?: return
                if (last - first in 0..70_000) for (c in first..last) cidWidths[c] = w
                i += 3
            }
        }
    }

    fun decode(bytes: ByteArray): List<PdfGlyph> {
        val glyphs = ArrayList<PdfGlyph>(bytes.size)
        var i = 0
        while (i < bytes.size) {
            if (composite) {
                val length = encodingCMap?.codeLength(bytes, i) ?: toUnicode?.codeLength(bytes, i)?.takeIf { it == 2 } ?: 2
                var code = 0
                for (k in 0 until length) code = (code shl 8) or (if (i + k < bytes.size) bytes[i + k].toInt() and 0xFF else 0)
                i += length
                val text = toUnicode?.lookup(code, length) ?: REPLACEMENT
                // Identity CMaps: the code is the CID used for widths.
                glyphs.add(PdfGlyph(text, cidWidths[code] ?: defaultCidWidth, false))
            } else {
                val code = bytes[i].toInt() and 0xFF
                i++
                val text = toUnicode?.lookup(code, 1) ?: simpleMap[code] ?: REPLACEMENT
                val index = code - firstChar
                val width = if (index in widths.indices) widths[index] else missingWidth
                glyphs.add(PdfGlyph(text, width * widthScale, code == 32))
            }
        }
        return glyphs
    }

    private fun simpleEncoding(dict: PdfDict): Array<String?> {
        val encoding = file.resolve(dict["Encoding"])
        val baseName = when (encoding) {
            is PdfName -> encoding.name
            is PdfDict -> (file.resolve(encoding["BaseEncoding"]) as? PdfName)?.name
            else -> null
        }
        val table = when (baseName) {
            "MacRomanEncoding" -> Encodings.macRoman()
            "StandardEncoding" -> Encodings.standard()
            else -> Encodings.winAnsi() // also the usual implicit encoding of non-symbolic TrueType fonts
        }
        if (encoding is PdfDict) {
            val differences = (file.resolve(encoding["Differences"]) as? PdfArray)?.items.orEmpty()
            var code = 0
            for (item in differences) {
                when (val v = file.resolve(item)) {
                    is PdfNumber -> code = v.int
                    is PdfName -> {
                        if (code in 0..255) table[code] = GlyphNames.toUnicode(v.name)
                        code++
                    }
                    else -> Unit
                }
            }
        }
        return table
    }

    companion object {
        const val REPLACEMENT = "�"
        private const val DEFAULT_WIDTH = 500.0
    }
}

/** A character map: codespace ranges and code-to-Unicode mappings (ToUnicode or embedded encoding CMap). */
internal class CMap private constructor(
    private val ranges: List<Triple<Int, Long, Long>>, // byte length, low, high
    private val chars: Map<Long, String>,
) {
    fun codeLength(bytes: ByteArray, at: Int): Int? {
        if (ranges.isEmpty()) return null
        for (length in 1..4) {
            if (at + length > bytes.size) break
            var code = 0L
            for (k in 0 until length) code = (code shl 8) or (bytes[at + k].toLong() and 0xFF)
            if (ranges.any { it.first == length && code in it.second..it.third }) return length
        }
        return ranges.minOf { it.first }
    }

    fun lookup(code: Int, length: Int): String? = chars[key(code.toLong(), length)]

    companion object {
        private fun key(code: Long, length: Int): Long = (length.toLong() shl 40) or code

        fun parse(bytes: ByteArray): CMap {
            val lexer = PdfLexer(bytes)
            val ranges = ArrayList<Triple<Int, Long, Long>>()
            val chars = HashMap<Long, String>()
            val operands = ArrayList<PdfObj>()
            var mode = ""
            var steps = 0
            while (true) {
                if (++steps > 2_000_000) limit()
                val token = lexer.next() ?: break
                if (token !is PdfOperator) {
                    operands.add(token)
                    continue
                }
                when (token.name) {
                    "begincodespacerange", "beginbfchar", "beginbfrange" -> { mode = token.name; operands.clear() }
                    "endcodespacerange" -> {
                        operands.chunked(2).forEach { pair ->
                            val lo = pair.getOrNull(0) as? PdfString
                            val hi = pair.getOrNull(1) as? PdfString
                            if (lo != null && hi != null && lo.bytes.size in 1..4) ranges.add(Triple(lo.bytes.size, toLong(lo.bytes), toLong(hi.bytes)))
                        }
                        operands.clear()
                    }
                    "endbfchar" -> {
                        operands.chunked(2).forEach { pair ->
                            val src = pair.getOrNull(0) as? PdfString ?: return@forEach
                            val dst = pair.getOrNull(1)
                            val text = when (dst) {
                                is PdfString -> utf16(dst.bytes)
                                is PdfName -> GlyphNames.toUnicode(dst.name)
                                else -> null
                            }
                            if (text != null && src.bytes.size in 1..4) chars[key(toLong(src.bytes), src.bytes.size)] = text
                        }
                        operands.clear()
                    }
                    "endbfrange" -> {
                        operands.chunked(3).forEach { triple ->
                            val lo = triple.getOrNull(0) as? PdfString ?: return@forEach
                            val hi = triple.getOrNull(1) as? PdfString ?: return@forEach
                            val length = lo.bytes.size
                            if (length !in 1..4) return@forEach
                            val start = toLong(lo.bytes)
                            val end = toLong(hi.bytes)
                            if (end < start || end - start > 65_535) return@forEach
                            when (val dst = triple.getOrNull(2)) {
                                is PdfString -> {
                                    val base = dst.bytes
                                    for (offset in 0..(end - start)) {
                                        val copy = base.copyOf()
                                        // Increment the last byte(s) of the destination (§9.10.3).
                                        var carry = offset
                                        var idx = copy.size - 1
                                        while (carry > 0 && idx >= 0) {
                                            val sum = (copy[idx].toInt() and 0xFF) + (carry and 0xFF)
                                            copy[idx] = sum.toByte()
                                            carry = (carry shr 8) + (sum shr 8)
                                            idx--
                                        }
                                        chars[key(start + offset, length)] = utf16(copy)
                                    }
                                }
                                is PdfArray -> dst.items.forEachIndexed { k, item ->
                                    (item as? PdfString)?.let { chars[key(start + k, length)] = utf16(it.bytes) }
                                }
                                else -> Unit
                            }
                        }
                        operands.clear()
                    }
                    else -> if (mode.isEmpty()) operands.clear()
                }
                if (chars.size > 200_000) limit()
            }
            return CMap(ranges, chars)
        }

        private fun toLong(bytes: ByteArray): Long = bytes.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }

        private fun utf16(bytes: ByteArray): String =
            if (bytes.size == 1) (bytes[0].toInt() and 0xFF).toChar().toString() else String(bytes, Charsets.UTF_16BE)
    }
}

/** The three standard Latin text encodings (ISO 32000-1 Annex D). */
internal object Encodings {
    private val WIN_ANSI_HIGH = charArrayOf(
        '€', '\u0000', '‚', 'ƒ', '„', '…', '†', '‡',
        'ˆ', '‰', 'Š', '‹', 'Œ', '\u0000', 'Ž', '\u0000',
        '\u0000', '‘', '’', '“', '”', '•', '–', '—',
        '˜', '™', 'š', '›', 'œ', '\u0000', 'ž', 'Ÿ',
    )

    private const val MAC_ROMAN_HIGH =
        "\u00C4\u00C5\u00C7\u00C9\u00D1\u00D6\u00DC\u00E1\u00E0\u00E2\u00E4\u00E3\u00E5\u00E7\u00E9\u00E8\u00EA\u00EB\u00ED\u00EC\u00EE\u00EF\u00F1\u00F3\u00F2\u00F4\u00F6\u00F5\u00FA\u00F9\u00FB\u00FC\u2020\u00B0\u00A2\u00A3\u00A7\u2022\u00B6\u00DF\u00AE\u00A9\u2122\u00B4\u00A8\u2260\u00C6\u00D8\u221E\u00B1\u2264\u2265\u00A5\u00B5\u2202\u2211\u220F\u03C0\u222B\u00AA\u00BA\u03A9\u00E6\u00F8\u00BF\u00A1\u00AC\u221A\u0192\u2248\u2206\u00AB\u00BB\u2026\u00A0\u00C0\u00C3\u00D5\u0152\u0153\u2013\u2014\u201C\u201D\u2018\u2019\u00F7\u25CA\u00FF\u0178\u2044\u20AC\u2039\u203A\uFB01\uFB02\u2021\u00B7\u201A\u201E\u2030\u00C2\u00CA\u00C1\u00CB\u00C8\u00CD\u00CE\u00CF\u00CC\u00D3\u00D4\uF8FF\u00D2\u00DA\u00DB\u00D9\u0131\u02C6\u02DC\u00AF\u02D8\u02D9\u02DA\u00B8\u02DD\u02DB\u02C7"

    fun winAnsi(): Array<String?> = Array(256) { code ->
        when (code) {
            in 32..126 -> code.toChar().toString()
            in 128..159 -> WIN_ANSI_HIGH[code - 128].takeIf { it != '\u0000' }?.toString()
            in 160..255 -> code.toChar().toString()
            9, 10, 13 -> " "
            else -> null
        }
    }

    fun macRoman(): Array<String?> = Array(256) { code ->
        when (code) {
            in 32..126 -> code.toChar().toString()
            in 128..255 -> MAC_ROMAN_HIGH.getOrNull(code - 128)?.toString()
            else -> null
        }
    }

    fun standard(): Array<String?> = winAnsi().also { table ->
        table[0x27] = "’"
        table[0x60] = "‘"
        for (code in 128..255) table[code] = null
    }
}

/** Unicode values of the glyph names used in encoding differences (common Latin subset of the Adobe Glyph List). */
internal object GlyphNames {
    private val names: Map<String, String> = buildMap {
        for (c in 'A'..'Z') put(c.toString(), c.toString())
        for (c in 'a'..'z') put(c.toString(), c.toString())
        val digits = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        digits.forEachIndexed { i, n -> put(n, ('0' + i).toString()) }
        putAll(
            mapOf(
                "space" to " ", "exclam" to "!", "quotedbl" to "\"", "numbersign" to "#", "dollar" to "$",
                "percent" to "%", "ampersand" to "&", "quotesingle" to "'", "quoteright" to "’",
                "quoteleft" to "‘", "parenleft" to "(", "parenright" to ")", "asterisk" to "*", "plus" to "+",
                "comma" to ",", "hyphen" to "-", "minus" to "−", "period" to ".", "slash" to "/", "colon" to ":",
                "semicolon" to ";", "less" to "<", "equal" to "=", "greater" to ">", "question" to "?", "at" to "@",
                "bracketleft" to "[", "backslash" to "\\", "bracketright" to "]", "asciicircum" to "^",
                "underscore" to "_", "grave" to "`", "braceleft" to "{", "bar" to "|", "braceright" to "}",
                "asciitilde" to "~", "endash" to "–", "emdash" to "—", "bullet" to "•",
                "quotedblleft" to "“", "quotedblright" to "”", "ellipsis" to "…",
                "nbspace" to " ", "degree" to "°", "copyright" to "©", "registered" to "®",
                "eacute" to "é", "egrave" to "è", "agrave" to "à", "ccedilla" to "ç", "udieresis" to "ü",
                "odieresis" to "ö", "adieresis" to "ä", "fi" to "ﬁ", "fl" to "ﬂ",
            ),
        )
    }

    fun toUnicode(name: String): String? {
        names[name]?.let { return it }
        val base = name.substringBefore('.').substringBefore('_')
        names[base]?.let { return it }
        if (base.startsWith("uni") && base.length >= 7) base.substring(3, 7).toIntOrNull(16)?.let { return it.toChar().toString() }
        if (base.startsWith("u") && base.length in 5..7) base.substring(1).toIntOrNull(16)?.let { return String(Character.toChars(it)) }
        return null
    }
}
