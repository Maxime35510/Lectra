package com.lectra.app.calendar.document.pdf

import com.lectra.app.calendar.document.DocumentException
import com.lectra.app.calendar.document.ImportBudget
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Read-only view of a PDF file: its indirect objects (including objects
 * packed in object streams) and its page tree.
 *
 * Objects are located by scanning the file for `n g obj` headers, skipping
 * stream bodies, instead of trusting cross-reference offsets: this reads
 * both classic and compressed (PDF 1.5) files and tolerates damaged tables.
 * Later definitions win, as with incremental updates. Encrypted files are
 * refused. Nothing in the file is executed: actions, JavaScript, forms,
 * attachments and links are never interpreted.
 */
internal class PdfFile(private val data: ByteArray, private val budget: ImportBudget = ImportBudget()) {
    private val offsets = HashMap<Int, Int>()
    private val packed = HashMap<Int, Pair<Int, Int>>() // object number -> (object stream number, index)
    private val cache = HashMap<Int, PdfObj>()
    private val trailers = ArrayList<PdfDict>()
    private var decodedBytes = 0L
    private val decodedObjectStreams = HashMap<Int, Pair<ByteArray, IntArray>>()

    /** Objects being resolved: a reference cycle through object streams ends instead of recursing. */
    private val resolving = HashSet<Int>()

    /** The file as Latin-1 text, created once: keyword searches only. */
    private val text = String(data, Charsets.ISO_8859_1)

    init {
        val head = String(data, 0, minOf(data.size, 1024), Charsets.ISO_8859_1)
        if (!head.contains("%PDF-")) invalid("This file is not a PDF.")
        scanObjects()
        scanTrailers()
        if (trailers.any { it["Encrypt"] != null }) {
            throw DocumentException(DocumentException.Reason.ENCRYPTED, "This PDF is password-protected or encrypted. Export an unprotected copy and try again.")
        }
        indexObjectStreams()
    }

    private fun scanObjects() {
        val header = Regex("""(?<![0-9])(\d{1,7})\s+(\d{1,5})\s+obj\b""")
        var from = 0
        while (from < data.size) {
            budget.check()
            val match = header.find(text, from) ?: break
            val number = match.groupValues[1].toInt()
            val bodyStart = match.range.last + 1
            offsets[number] = bodyStart
            cache.remove(number)
            if (offsets.size > MAX_OBJECTS) limit()
            from = skipObjectBody(bodyStart)
        }
    }

    /** Returns the position after the object's body, past any stream data. */
    private fun skipObjectBody(bodyStart: Int): Int {
        val lexer = PdfLexer(data, bodyStart)
        val obj = tolerant { lexer.next() }
        lexer.skipWhitespace()
        if (obj is PdfDict && text.startsWith("stream", lexer.pos)) {
            val streamStart = streamDataStart(lexer.pos + 6)
            val length = (obj["Length"] as? PdfNumber)?.int
            if (length != null && length >= 0 && streamStart + length <= data.size) {
                val after = streamStart + length
                val endKeyword = text.indexOf("endstream", after)
                if (endKeyword in after..(after + 32)) return endKeyword + 9
            }
            val endKeyword = text.indexOf("endstream", streamStart)
            return if (endKeyword < 0) data.size else endKeyword + 9
        }
        return maxOf(lexer.pos, bodyStart + 1)
    }

    private fun streamDataStart(afterKeyword: Int): Int {
        var p = afterKeyword
        if (p < data.size && data[p].toInt() == 13) p++
        if (p < data.size && data[p].toInt() == 10) p++
        return p
    }

    private fun scanTrailers() {
        var from = 0
        while (true) {
            val at = text.indexOf("trailer", from)
            if (at < 0) break
            budget.check()
            (tolerant { PdfLexer(data, at + 7).next() } as? PdfDict)?.let(trailers::add)
            from = at + 7
            if (trailers.size > MAX_TRAILERS) limit()
        }
        // Compressed files keep the trailer entries in their cross-reference streams.
        for (number in offsets.keys.toList()) {
            budget.check()
            if (!isStreamWithType(number, "XRef")) continue
            val obj = tolerant { parseAt(number) }
            if (obj is PdfStream && (obj.dict["Type"] as? PdfName)?.name == "XRef") trailers.add(obj.dict)
        }
    }

    private fun indexObjectStreams() {
        for (number in offsets.keys.toList()) {
            budget.check()
            if (!isStreamWithType(number, "ObjStm")) continue
            val stream = tolerant { parseAt(number) } as? PdfStream ?: continue
            if ((stream.dict["Type"] as? PdfName)?.name != "ObjStm") continue
            val count = (resolve(stream.dict["N"]) as? PdfNumber)?.int ?: continue
            if (count !in 0..MAX_OBJECTS) limit()
            val decoded = tolerant { decode(stream) } ?: continue
            val lexer = PdfLexer(decoded)
            repeat(count) { index ->
                budget.check()
                val objectNumber = (lexer.next() as? PdfNumber)?.int ?: return@repeat
                lexer.next() // offset, read again when the object is resolved
                // A directly defined object (later incremental update) wins over a packed one.
                if (objectNumber !in offsets) packed[objectNumber] = number to index
            }
        }
    }

    /** Reads only an object's dictionary (no stream copy) to find cross-reference and object streams cheaply. */
    private fun isStreamWithType(number: Int, type: String): Boolean {
        val start = offsets[number] ?: return false
        val dict = tolerant { PdfLexer(data, start).next() } as? PdfDict ?: return false
        return (dict["Type"] as? PdfName)?.name == type
    }

    private fun parseAt(number: Int): PdfObj? {
        val start = offsets[number] ?: return null
        val lexer = PdfLexer(data, start)
        val obj = lexer.next() ?: return null
        lexer.skipWhitespace()
        if (obj is PdfDict && lexer.pos + 6 <= data.size && String(data, lexer.pos, 6, Charsets.ISO_8859_1) == "stream") {
            val streamStart = streamDataStart(lexer.pos + 6)
            val declared = (obj["Length"] as? PdfNumber)?.int
            val length = if (declared != null && declared >= 0 && streamStart + declared <= data.size &&
                text.indexOf("endstream", streamStart + declared) in (streamStart + declared)..(streamStart + declared + 32)
            ) {
                declared
            } else {
                val endKeyword = text.indexOf("endstream", streamStart)
                if (endKeyword < 0) return null
                var stop = endKeyword
                if (stop > streamStart && data[stop - 1].toInt() == 10) stop--
                if (stop > streamStart && data[stop - 1].toInt() == 13) stop--
                stop - streamStart
            }
            return PdfStream(obj, data.copyOfRange(streamStart, streamStart + length))
        }
        return obj
    }

    fun getObject(number: Int): PdfObj? {
        cache[number]?.let { return it }
        if (!resolving.add(number)) return null
        try {
            budget.check()
            val obj = if (number in offsets) {
                parseAt(number)
            } else {
                packed[number]?.let { (streamNumber, index) -> parsePacked(streamNumber, index) }
            } ?: return null
            cache[number] = obj
            return obj
        } finally {
            resolving.remove(number)
        }
    }

    private fun parsePacked(streamNumber: Int, index: Int): PdfObj? {
        val (decoded, positions) = decodedObjectStreams.getOrPut(streamNumber) {
            val stream = parseAt(streamNumber) as? PdfStream ?: return null
            val count = (resolve(stream.dict["N"]) as? PdfNumber)?.int ?: return null
            val first = (resolve(stream.dict["First"]) as? PdfNumber)?.int ?: return null
            // Sizes read from the file are never trusted for an allocation.
            if (count !in 0..MAX_OBJECTS || first < 0) return null
            val bytes = decode(stream)
            val lexer = PdfLexer(bytes)
            val list = IntArray(count)
            for (i in 0 until count) {
                lexer.next()
                list[i] = first + ((lexer.next() as? PdfNumber)?.int ?: 0)
            }
            bytes to list
        }
        if (index !in positions.indices) return null
        return PdfLexer(decoded, positions[index]).next()
    }

    /** Follows references (bounded). */
    fun resolve(obj: PdfObj?): PdfObj? {
        var current = obj
        var hops = 0
        while (current is PdfRef) {
            if (++hops > 32) return null
            current = getObject(current.number)
        }
        return current
    }

    fun dict(obj: PdfObj?): PdfDict? = when (val r = resolve(obj)) {
        is PdfDict -> r
        is PdfStream -> r.dict
        else -> null
    }

    /** Decoded stream data. Unsupported filters (images) raise; callers skip such streams. */
    fun decode(stream: PdfStream): ByteArray {
        val filters = when (val f = resolve(stream.dict["Filter"])) {
            is PdfName -> listOf(f.name)
            is PdfArray -> f.items.mapNotNull { (resolve(it) as? PdfName)?.name }
            else -> emptyList()
        }
        var bytes = stream.raw
        for (filter in filters) {
            bytes = when (filter) {
                "FlateDecode", "Fl" -> inflate(bytes)
                "ASCIIHexDecode", "AHx" -> asciiHex(bytes)
                "ASCII85Decode", "A85" -> ascii85(bytes)
                else -> throw DocumentException(DocumentException.Reason.INVALID, "Unsupported PDF filter")
            }
        }
        decodedBytes += bytes.size
        if (decodedBytes > MAX_DECODED_TOTAL) limit()
        return bytes
    }

    private fun inflate(input: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(minOf(input.size * 4, 1 shl 20))
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                budget.check()
                val n = try {
                    inflater.inflate(buffer)
                } catch (_: DataFormatException) {
                    break // keep what was decoded: damaged streams often end early
                }
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    continue
                }
                out.write(buffer, 0, n)
                if (out.size() > MAX_DECODED_STREAM) limit()
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun asciiHex(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var high = -1
        for (b in input) {
            val c = b.toInt() and 0xFF
            if (c == '>'.code) break
            val v = Character.digit(c, 16)
            if (v < 0) continue
            if (high < 0) high = v else { out.write((high shl 4) or v); high = -1 }
        }
        if (high >= 0) out.write(high shl 4)
        return out.toByteArray()
    }

    private fun ascii85(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val group = IntArray(5)
        var n = 0
        var i = 0
        if (input.size >= 2 && input[0].toInt() == '<'.code && input[1].toInt() == '~'.code) i = 2
        while (i < input.size) {
            val c = input[i++].toInt() and 0xFF
            if (c == '~'.code) break
            if (PdfLexer.isWhite(c)) continue
            if (c == 'z'.code && n == 0) { repeat(4) { out.write(0) }; continue }
            if (c !in 33..117) invalid()
            group[n++] = c - 33
            if (n == 5) {
                var value = 0L
                for (g in group) value = value * 85 + g
                for (shift in intArrayOf(24, 16, 8, 0)) out.write(((value shr shift) and 0xFF).toInt())
                n = 0
            }
        }
        if (n > 1) {
            for (k in n until 5) group[k] = 84
            var value = 0L
            for (g in group) value = value * 85 + g
            val shifts = intArrayOf(24, 16, 8, 0)
            for (k in 0 until n - 1) out.write(((value shr shifts[k]) and 0xFF).toInt())
        }
        return out.toByteArray()
    }

    /** Pages in reading order with inherited attributes. */
    fun pages(): List<PdfPage> {
        val root = trailers.asReversed().firstNotNullOfOrNull { dict(it["Root"]) }
            ?: offsets.keys.firstNotNullOfOrNull { number ->
                dict(getObject(number))?.takeIf { (it["Type"] as? PdfName)?.name == "Catalog" }
            } ?: invalid()
        val result = ArrayList<PdfPage>()
        val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<PdfDict, Boolean>())
        fun walk(node: PdfDict, inherited: Map<String, PdfObj>, depth: Int) {
            if (depth > 32 || !visited.add(node)) return
            val attrs = HashMap(inherited)
            for (key in INHERITED) node[key]?.let { attrs[key] = it }
            val kids = resolve(node["Kids"]) as? PdfArray
            val type = (node["Type"] as? PdfName)?.name
            if (type == "Pages" || (type == null && kids != null)) {
                kids?.items?.forEach { kid -> dict(kid)?.let { walk(it, attrs, depth + 1) } }
            } else {
                if (result.size >= MAX_PAGES) limit("This PDF has too many pages for a timetable.")
                result.add(PdfPage(node, dict(attrs["Resources"]), mediaBox(attrs["MediaBox"]), (resolve(attrs["Rotate"]) as? PdfNumber)?.int ?: 0))
            }
        }
        dict(root["Pages"])?.let { walk(it, emptyMap(), 0) }
        return result
    }

    private fun mediaBox(obj: PdfObj?): DoubleArray {
        val numbers = (resolve(obj) as? PdfArray)?.items?.mapNotNull { (resolve(it) as? PdfNumber)?.value }
        return if (numbers != null && numbers.size == 4) numbers.toDoubleArray() else doubleArrayOf(0.0, 0.0, 612.0, 792.0)
    }

    /** Concatenated, decoded content streams of a page. */
    fun contents(page: PdfPage): ByteArray {
        val out = ByteArrayOutputStream()
        val list = when (val c = resolve(page.dict["Contents"])) {
            is PdfStream -> listOf(c)
            is PdfArray -> c.items.mapNotNull { resolve(it) as? PdfStream }
            else -> emptyList()
        }
        for (stream in list) {
            tolerant { decode(stream) }?.let { out.write(it); out.write(10) }
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_OBJECTS = 500_000
        const val MAX_PAGES = 200
        const val MAX_DECODED_STREAM = 16 * 1024 * 1024
        const val MAX_DECODED_TOTAL = 64L * 1024 * 1024
        const val MAX_TRAILERS = 1_000
        private val INHERITED = listOf("Resources", "MediaBox", "CropBox", "Rotate")
    }
}

internal class PdfPage(val dict: PdfDict, val resources: PdfDict?, val mediaBox: DoubleArray, val rotate: Int) {
    val width: Double get() = mediaBox[2] - mediaBox[0]
    val height: Double get() = mediaBox[3] - mediaBox[1]
}
