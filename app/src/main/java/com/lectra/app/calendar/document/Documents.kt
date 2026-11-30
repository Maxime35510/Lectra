package com.lectra.app.calendar.document

import java.security.MessageDigest

/**
 * Document extraction layer of the calendar (Calendar milestone 1).
 *
 * A timetable document is read entirely on the phone. Its content is data
 * only: nothing embedded in it (scripts, links, forms, attachments) is ever
 * executed, followed or opened. Pure Kotlin, unit-tested on the JVM.
 */

/** Kinds of timetable documents, recognised from their first bytes (never from the name alone). */
enum class DocumentKind(val label: String) {
    PDF("PDF"),

    /** Office Open XML (Excel .xlsx or Word .docx): a ZIP container. Calendar milestone 2. */
    OFFICE_ZIP("Excel or Word"),

    /** PNG or JPEG photo or scan of a timetable: needs OCR. Calendar milestone 2. */
    IMAGE("Image"),
    UNKNOWN("Unknown"),
    ;

    companion object {
        fun sniff(head: ByteArray): DocumentKind {
            fun startsWith(vararg bytes: Int) = head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
            // A PDF header may be preceded by a little garbage; readers accept it within the first 1024 bytes.
            val text = String(head, 0, minOf(head.size, 1024), Charsets.ISO_8859_1)
            return when {
                text.indexOf("%PDF-") in 0..1023 -> PDF
                startsWith(0x50, 0x4B, 0x03, 0x04) -> OFFICE_ZIP
                startsWith(0x89, 0x50, 0x4E, 0x47) || startsWith(0xFF, 0xD8, 0xFF) -> IMAGE
                else -> UNKNOWN
            }
        }
    }
}

/** A document chosen by the student, copied into memory with a hard size bound. */
class ImportedDocument(
    /** File name shown to the student (sanitised, bounded); provenance only, never trusted. */
    val displayName: String,
    val bytes: ByteArray,
) {
    val kind: DocumentKind = DocumentKind.sniff(bytes.copyOf(minOf(bytes.size, 1024)))
    val sha256: String by lazy {
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
    val sizeBytes: Int get() = bytes.size

    companion object {
        /**
         * Timetables are small (the PSB one is 272 KB); anything larger is
         * refused before it is parsed. Bounds peak memory (file, its text
         * view and decoded streams) to well under 100 MB.
         */
        const val MAX_BYTES = 10 * 1024 * 1024
        const val MAX_SIZE_LABEL = "10 MB"

        fun sanitizeName(raw: String?): String {
            val cleaned = raw.orEmpty().filter { !it.isISOControl() && it != '/' && it != '\\' }.trim()
            return cleaned.take(120).ifEmpty { "Timetable" }
        }
    }
}

/** Why a document could not be read. Messages are shown to the student as they are. */
class DocumentException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { TOO_LARGE, EMPTY, NOT_SUPPORTED_YET, INVALID, ENCRYPTED, NO_TEXT, LIMIT, CANCELLED }
}

/** How the text of a document was obtained. */
enum class ExtractionMethod {
    /** The document's own text layer (PDF text operators): exact characters and positions. */
    NATIVE_TEXT,

    /** Optical character recognition of an image or scanned page (Calendar milestone 2, not implemented). */
    OCR,

    /** Cells of a spreadsheet or table of a word-processing document (Calendar milestone 2, not implemented). */
    STRUCTURED_CELLS,
}

/**
 * One piece of text at its position on a page, in points, with the origin at
 * the top-left corner of the page (y grows downwards).
 */
data class TextRun(
    val page: Int,
    val x: Double,
    val y: Double,
    val width: Double,
    val fontSize: Double,
    val text: String,
    val bold: Boolean = false,
) {
    val centerX: Double get() = x + width / 2
    val right: Double get() = x + width
}

data class ExtractedPage(val number: Int, val width: Double, val height: Double, val runs: List<TextRun>)

data class ExtractedDocument(
    val pages: List<ExtractedPage>,
    val method: ExtractionMethod,
    /** Characters the document did not map to Unicode (shown as U+FFFD); lowers confidence. */
    val unmappedCharacters: Int = 0,
) {
    val runs: List<TextRun> get() = pages.flatMap { it.runs }
}

/** Turns a document into positioned text. One implementation per document family. */
interface DocumentExtractor {
    val kind: DocumentKind
    fun extract(document: ImportedDocument, budget: ImportBudget = ImportBudget()): ExtractedDocument
}

/**
 * Time and cancellation budget of one import. Long loops call [check]: a
 * document that takes too long, or an import the student cancelled, stops
 * with a typed error instead of running on in the background.
 */
class ImportBudget(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val cancelled: () -> Boolean = { false },
    private val clock: () -> Long = System::nanoTime,
) {
    private val start = clock()
    private var calls = 0

    fun check() {
        // Cheap enough for inner loops: the clock is read every 256 calls.
        if (++calls and 0xFF != 0) return
        if (cancelled()) throw DocumentException(DocumentException.Reason.CANCELLED, "Import cancelled.")
        if ((clock() - start) / 1_000_000 > timeoutMillis) {
            throw DocumentException(DocumentException.Reason.LIMIT, "This file takes too long to read. It may be damaged or not a timetable.")
        }
    }

    /** Checks now, whatever the call count. */
    fun checkNow() {
        calls = 0xFF
        check()
    }

    companion object {
        /** The real PSB timetable is read in well under a second on the owner's phone. */
        const val DEFAULT_TIMEOUT_MILLIS = 20_000L
    }
}

/**
 * Chooses the extractor for a document. Native PDF text is the only method
 * in milestone 1: OCR is never used when a text layer exists, and Excel,
 * Word and images are refused with a clear message until milestone 2.
 */
object DocumentExtractors {
    private val extractors: List<DocumentExtractor> = listOf(com.lectra.app.calendar.document.pdf.PdfTextExtractor())

    fun extract(document: ImportedDocument, budget: ImportBudget = ImportBudget()): ExtractedDocument {
        if (document.sizeBytes == 0) throw DocumentException(DocumentException.Reason.EMPTY, "This file is empty.")
        if (document.sizeBytes > ImportedDocument.MAX_BYTES) {
            throw DocumentException(DocumentException.Reason.TOO_LARGE, "This file is too large for a timetable (more than ${ImportedDocument.MAX_SIZE_LABEL}).")
        }
        val extractor = extractors.firstOrNull { it.kind == document.kind } ?: throw DocumentException(
            DocumentException.Reason.NOT_SUPPORTED_YET,
            when (document.kind) {
                DocumentKind.OFFICE_ZIP -> "Excel and Word timetables are not supported yet. Export the timetable as PDF, or wait for a later update."
                DocumentKind.IMAGE -> "Timetable photos and scans are not supported yet (they need text recognition, planned for a later update)."
                else -> "This file is not a PDF timetable."
            },
        )
        return try {
            extractor.extract(document, budget)
        } catch (e: DocumentException) {
            throw e
        } catch (_: RuntimeException) {
            // A malformed document never crashes the app: it is refused with a plain message.
            throw DocumentException(DocumentException.Reason.INVALID, "This PDF could not be read. It may be damaged.")
        } catch (_: StackOverflowError) {
            throw DocumentException(DocumentException.Reason.LIMIT, "This PDF is too complex to read safely.")
        } catch (_: OutOfMemoryError) {
            // Last line of defence: every allocation is already bounded by the limits above.
            throw DocumentException(DocumentException.Reason.LIMIT, "This PDF is too large to read safely on this phone.")
        }
    }
}
