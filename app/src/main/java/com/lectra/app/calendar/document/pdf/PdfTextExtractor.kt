package com.lectra.app.calendar.document.pdf

import com.lectra.app.calendar.document.DocumentException
import com.lectra.app.calendar.document.DocumentExtractor
import com.lectra.app.calendar.document.DocumentKind
import com.lectra.app.calendar.document.ExtractedDocument
import com.lectra.app.calendar.document.ExtractedPage
import com.lectra.app.calendar.document.ExtractionMethod
import com.lectra.app.calendar.document.ImportBudget
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.document.TextRun

/**
 * Native PDF text extraction (no OCR, no dependency): interprets the text
 * operators of each page (ISO 32000-1 §9.4) and returns every shown string
 * with its position and width, so the layout of a timetable (weekday columns,
 * session rows) is preserved.
 *
 * Text that the page clips away (hidden by a clipping rectangle, as
 * spreadsheet exports do for overflowing or repeated cells) is dropped:
 * only what a reader would see is kept.
 */
class PdfTextExtractor : DocumentExtractor {
    override val kind = DocumentKind.PDF

    override fun extract(document: ImportedDocument, budget: ImportBudget): ExtractedDocument {
        val file = PdfFile(document.bytes, budget)
        val pages = file.pages()
        if (pages.isEmpty()) throw DocumentException(DocumentException.Reason.INVALID, "This PDF has no pages.")
        var unmapped = 0
        val extracted = pages.mapIndexed { index, page ->
            budget.checkNow()
            val interpreter = ContentInterpreter(file, page, budget)
            interpreter.run(file.contents(page), page.resources, IDENTITY, 0)
            unmapped += interpreter.unmapped
            val turned = page.rotate.mod(360) == 90 || page.rotate.mod(360) == 270
            ExtractedPage(
                index + 1,
                if (turned) page.height else page.width,
                if (turned) page.width else page.height,
                interpreter.runs.map { it.copy(page = index + 1) },
            )
        }
        if (extracted.all { it.runs.isEmpty() }) {
            throw DocumentException(
                DocumentException.Reason.NO_TEXT,
                "This PDF has no text layer (it looks like a scan). Scanned timetables are not supported yet.",
            )
        }
        return ExtractedDocument(extracted, ExtractionMethod.NATIVE_TEXT, unmapped)
    }

    private companion object {
        val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
    }
}

/** Axis-aligned rectangle in default user space. */
private data class Box(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    fun intersect(other: Box) = Box(maxOf(x0, other.x0), maxOf(y0, other.y0), minOf(x1, other.x1), minOf(y1, other.y1))
    fun contains(x: Double, y: Double, tolerance: Double) =
        x >= x0 - tolerance && x <= x1 + tolerance && y >= y0 - tolerance && y <= y1 + tolerance
}

private class GraphicsState(
    var ctm: DoubleArray,
    var clip: Box?,
    var font: PdfFont? = null,
    var fontSize: Double = 0.0,
    var charSpacing: Double = 0.0,
    var wordSpacing: Double = 0.0,
    var horizontalScale: Double = 1.0,
    var leading: Double = 0.0,
    var rise: Double = 0.0,
) {
    fun copy() = GraphicsState(ctm.copyOf(), clip, font, fontSize, charSpacing, wordSpacing, horizontalScale, leading, rise)
}

private class ContentInterpreter(private val file: PdfFile, private val page: PdfPage, private val budget: ImportBudget) {
    val runs = ArrayList<TextRun>()
    var unmapped = 0
    private var operations = 0
    private val fonts = HashMap<PdfDict, PdfFont>()

    fun run(content: ByteArray, resources: PdfDict?, matrix: DoubleArray, depth: Int) {
        if (depth > 4) return
        val lexer = PdfLexer(content)
        var gs = GraphicsState(multiply(matrix, doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)), null)
        val stack = ArrayList<GraphicsState>()
        var tm = IDENTITY.copyOf()
        var tlm = IDENTITY.copyOf()
        val operands = ArrayList<PdfObj>()
        // Path tracking, for clipping rectangles only.
        var pathBox: Box? = null
        var pendingClip = false

        fun addPoint(x: Double, y: Double) {
            val px = gs.ctm[0] * x + gs.ctm[2] * y + gs.ctm[4]
            val py = gs.ctm[1] * x + gs.ctm[3] * y + gs.ctm[5]
            pathBox = pathBox?.let { Box(minOf(it.x0, px), minOf(it.y0, py), maxOf(it.x1, px), maxOf(it.y1, py)) } ?: Box(px, py, px, py)
        }

        fun endPath() {
            if (pendingClip) {
                pathBox?.let { box -> gs.clip = gs.clip?.intersect(box) ?: box }
                pendingClip = false
            }
            pathBox = null
        }

        fun number(i: Int): Double = (operands.getOrNull(i) as? PdfNumber)?.value ?: 0.0

        // One shown string (Tj) or string array (TJ) becomes one run while it stays visible.
        val sb = StringBuilder()
        var startX = Double.NaN
        var startY = 0.0
        var size = 0.0
        var lastX = 0.0
        var lastY = 0.0

        fun endRun() {
            val font = gs.font
            if (!startX.isNaN() && font != null) flush(sb, startX, startY, size, lastX, lastY, font)
            sb.setLength(0)
            startX = Double.NaN
        }

        fun show(bytes: ByteArray) {
            val font = gs.font ?: return
            for (glyph in font.decode(bytes)) {
                // Text rendering matrix: [Tfs*Th 0 0 Tfs 0 Trise] x Tm x CTM
                val trm = multiply(multiply(doubleArrayOf(gs.fontSize * gs.horizontalScale, 0.0, 0.0, gs.fontSize, 0.0, gs.rise), tm), gs.ctm)
                val advance = (glyph.width / 1000.0 * gs.fontSize + gs.charSpacing + (if (glyph.singleByteSpace) gs.wordSpacing else 0.0)) * gs.horizontalScale
                val glyphWidth = glyph.width / 1000.0 * gs.fontSize * gs.horizontalScale
                val scale = Math.hypot(trm[2], trm[3])
                // Middle of the glyph, a little above the baseline: what must be inside the clip to be seen.
                val m = multiply(tm, gs.ctm)
                val midX = m[0] * glyphWidth / 2 + m[2] * (gs.rise + gs.fontSize * 0.3) + m[4]
                val midY = m[1] * glyphWidth / 2 + m[3] * (gs.rise + gs.fontSize * 0.3) + m[5]
                val visible = gs.clip?.contains(midX, midY, 0.5) ?: true
                if (glyph.text == PdfFont.REPLACEMENT) unmapped++
                if (visible) {
                    if (startX.isNaN()) {
                        startX = trm[4]
                        startY = trm[5]
                        size = scale
                    }
                    sb.append(glyph.text)
                } else {
                    endRun()
                }
                // Advance the text matrix: Tm = [1 0 0 1 tx 0] x Tm
                tm = multiply(doubleArrayOf(1.0, 0.0, 0.0, 1.0, advance, 0.0), tm)
                if (visible) {
                    val end = multiply(tm, gs.ctm)
                    lastX = end[4]
                    lastY = end[5]
                }
            }
        }

        fun showArray(array: PdfArray) {
            for (item in array.items) {
                when (item) {
                    is PdfString -> show(item.bytes)
                    is PdfNumber -> {
                        val tx = -item.value / 1000.0 * gs.fontSize * gs.horizontalScale
                        tm = multiply(doubleArrayOf(1.0, 0.0, 0.0, 1.0, tx, 0.0), tm)
                        // A wide positive gap is a word space written as an adjustment.
                        if (item.value < -WORD_GAP && sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
                    }
                    else -> Unit
                }
            }
        }

        fun nextLine(tx: Double, ty: Double) {
            tlm = multiply(doubleArrayOf(1.0, 0.0, 0.0, 1.0, tx, ty), tlm)
            tm = tlm.copyOf()
        }

        while (true) {
            val token = lexer.next() ?: break
            if (token !is PdfOperator) {
                if (operands.size < 64) operands.add(token)
                continue
            }
            if (++operations > MAX_OPERATIONS) limit()
            budget.check()
            when (token.name) {
                "q" -> if (stack.size < 64) stack.add(gs.copy())
                "Q" -> if (stack.isNotEmpty()) gs = stack.removeAt(stack.size - 1)
                "cm" -> if (operands.size >= 6) gs.ctm = multiply(DoubleArray(6) { number(it) }, gs.ctm)
                "BT" -> { tm = IDENTITY.copyOf(); tlm = IDENTITY.copyOf() }
                "ET" -> Unit
                "Tf" -> {
                    val name = (operands.getOrNull(0) as? PdfName)?.name
                    gs.fontSize = number(1)
                    gs.font = name?.let { font(resources, it) }
                }
                "Tc" -> gs.charSpacing = number(0)
                "Tw" -> gs.wordSpacing = number(0)
                "Tz" -> gs.horizontalScale = number(0) / 100.0
                "TL" -> gs.leading = number(0)
                "Ts" -> gs.rise = number(0)
                "Td" -> nextLine(number(0), number(1))
                "TD" -> { gs.leading = -number(1); nextLine(number(0), number(1)) }
                "Tm" -> if (operands.size >= 6) { tlm = DoubleArray(6) { number(it) }; tm = tlm.copyOf() }
                "T*" -> nextLine(0.0, -gs.leading)
                "Tj" -> (operands.lastOrNull() as? PdfString)?.let { show(it.bytes); endRun() }
                "TJ" -> (operands.lastOrNull() as? PdfArray)?.let { showArray(it); endRun() }
                "'" -> { nextLine(0.0, -gs.leading); (operands.lastOrNull() as? PdfString)?.let { show(it.bytes); endRun() } }
                "\"" -> {
                    gs.wordSpacing = number(0)
                    gs.charSpacing = number(1)
                    nextLine(0.0, -gs.leading)
                    (operands.lastOrNull() as? PdfString)?.let { show(it.bytes); endRun() }
                }
                "re" -> if (operands.size >= 4) {
                    val x = number(0); val y = number(1); val w = number(2); val h = number(3)
                    addPoint(x, y); addPoint(x + w, y); addPoint(x, y + h); addPoint(x + w, y + h)
                }
                "m", "l" -> if (operands.size >= 2) addPoint(number(0), number(1))
                "c" -> if (operands.size >= 6) { addPoint(number(0), number(1)); addPoint(number(2), number(3)); addPoint(number(4), number(5)) }
                "v", "y" -> if (operands.size >= 4) { addPoint(number(0), number(1)); addPoint(number(2), number(3)) }
                "W", "W*" -> pendingClip = true
                "n", "S", "s", "f", "F", "f*", "B", "B*", "b", "b*" -> endPath()
                "Do" -> (operands.lastOrNull() as? PdfName)?.name?.let { xobject(resources, it, gs, depth) }
                "ID" -> lexer.skipInlineImage()
                else -> Unit
            }
            operands.clear()
        }
    }

    private fun xobject(resources: PdfDict?, name: String, gs: GraphicsState, depth: Int) {
        val xobjects = file.dict(resources?.get("XObject")) ?: return
        val stream = file.resolve(xobjects[name]) as? PdfStream ?: return
        if ((stream.dict["Subtype"] as? PdfName)?.name != "Form") return // images carry no text layer
        val matrix = (file.resolve(stream.dict["Matrix"]) as? PdfArray)?.items?.mapNotNull { (file.resolve(it) as? PdfNumber)?.value }
            ?.takeIf { it.size == 6 }?.toDoubleArray() ?: IDENTITY
        val content = tolerant { file.decode(stream) } ?: return
        val inner = ContentInterpreter(file, page, budget)
        inner.operationsBudget(operations)
        inner.run(content, file.dict(stream.dict["Resources"]) ?: resources, multiply(matrix, gs.ctm), depth + 1)
        runs.addAll(inner.runs.map { it })
        unmapped += inner.unmapped
        operations = inner.operations
    }

    private fun operationsBudget(used: Int) {
        operations = used
    }

    private fun font(resources: PdfDict?, name: String): PdfFont? {
        val dict = file.dict(file.dict(resources?.get("Font"))?.get(name)) ?: return null
        return fonts.getOrPut(dict) { PdfFont(file, dict) }
    }

    private fun flush(sb: StringBuilder, x0: Double, y0: Double, size: Double, x1: Double, y1: Double, font: PdfFont) {
        val text = sb.toString().trim()
        if (text.isEmpty()) return
        if (runs.size >= MAX_RUNS) limit()
        val (sx, sy) = displayed(x0, y0)
        val (ex, _) = displayed(x1, y1)
        runs.add(TextRun(page = 0, x = minOf(sx, ex), y = sy, width = Math.abs(ex - sx), fontSize = size, text = text, bold = font.bold))
    }

    /** Page coordinates as displayed (page rotation applied), origin at the top-left corner, y downwards. */
    private fun displayed(px: Double, py: Double): Pair<Double, Double> {
        val u = px - page.mediaBox[0]
        val v = py - page.mediaBox[1]
        val w = page.width
        val h = page.height
        return when (page.rotate.mod(360)) {
            90 -> v to u
            180 -> (w - u) to v
            270 -> (h - v) to (w - u)
            else -> u to (h - v)
        }
    }

    companion object {
        const val MAX_OPERATIONS = 2_000_000
        const val MAX_RUNS = 100_000

        /** TJ adjustment (thousandths of the font size) read as a space between words. */
        const val WORD_GAP = 200.0
        val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
    }
}

/** Product of two affine matrices [a b c d e f] (m1 then m2). */
private fun multiply(m1: DoubleArray, m2: DoubleArray) = doubleArrayOf(
    m1[0] * m2[0] + m1[1] * m2[2],
    m1[0] * m2[1] + m1[1] * m2[3],
    m1[2] * m2[0] + m1[3] * m2[2],
    m1[2] * m2[1] + m1[3] * m2[3],
    m1[4] * m2[0] + m1[5] * m2[2] + m2[4],
    m1[4] * m2[1] + m1[5] * m2[3] + m2[5],
)
