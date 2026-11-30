package com.lectra.app.calendar.parse

import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventField
import com.lectra.app.calendar.model.EventKind
import java.time.LocalDate
import java.time.ZoneId

/**
 * Event normalization: turns the raw cell texts of one class into a
 * [ParsedEvent] with typed values, a stable key and per-field confidence.
 * Generic (no institution knowledge); a missing value stays missing.
 */
object EventNormalizer {

    /** Texts of one class in a grid, as printed. */
    data class RawClass(
        val date: LocalDate,
        val dateConfidence: Confidence,
        val page: Int,
        val title: String?,
        val time: String?,
        val type: String?,
        val lecturer: String?,
        val location: String?,
    )

    /** A session identifier such as `CU_Tri999_FT_901XY_S01_Lec/1`. */
    data class SessionCode(val text: String, val module: String, val number: Int, val typeToken: String)

    private val CODE = Regex("""(?:^|_)([A-Z]{0,4}\d{3,4}[A-Z]{0,4})_S(\d{1,3})_([A-Za-z]{2,8})(?:[/_-]\d{1,3})?$""")

    fun sessionCode(text: String?): SessionCode? {
        val t = text?.let(TextValues::normalize)?.takeIf { !it.contains(' ') && it.length <= 80 } ?: return null
        val m = CODE.find(t) ?: return null
        return SessionCode(t, m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3])
    }

    fun normalize(raw: RawClass, modules: Map<String, ModuleInfo>, zone: ZoneId): ParsedEvent? {
        val titleText = raw.title?.let(TextValues::normalize)?.ifEmpty { null }
        val timeText = raw.time?.let(TextValues::normalize)?.ifEmpty { null }
        if (titleText == null && timeText == null) return null
        val code = sessionCode(titleText)
        val module = code?.let { modules[it.module] }
        val range = timeText?.let(TextValues::timeRange)
        val type = raw.type?.let(TextValues::normalize)?.ifEmpty { null }
        val lecturer = raw.lecturer?.let(TextValues::normalize)?.ifEmpty { null }
        val location = raw.location?.let(TextValues::normalize)?.ifEmpty { null }
        val kind = TextValues.kind(type, code?.typeToken, titleText)
        val title = when {
            code != null -> module?.name ?: code.module
            else -> titleText ?: type ?: "Class"
        }
        val details = EventDetails(
            date = raw.date,
            start = range?.start,
            end = range?.end,
            zone = zone,
            title = title,
            kind = kind,
            moduleCode = code?.module,
            moduleName = module?.name,
            sessionCode = code?.text,
            sessionNumber = code?.number,
            lecturer = lecturer,
            location = location,
            delivery = TextValues.delivery(location),
            audience = TextValues.audience(type ?: titleText),
            classType = type,
        )
        val confidence = buildMap {
            put(EventField.DATE, raw.dateConfidence)
            val timeConfidence = when {
                range == null -> Confidence.MISSING
                !range.end.isAfter(range.start) -> Confidence.LOW
                range.inferredMeridiem -> Confidence.MEDIUM
                else -> Confidence.HIGH
            }
            put(EventField.START, timeConfidence)
            put(EventField.END, timeConfidence)
            put(EventField.TITLE, if (titleText != null) Confidence.HIGH else Confidence.LOW)
            if (code != null) put(EventField.MODULE, if (module != null) Confidence.HIGH else Confidence.LOW)
            if (kind.isModuleClass) put(EventField.LECTURER, if (lecturer != null) Confidence.HIGH else Confidence.MISSING)
            put(EventField.LOCATION, if (location != null) Confidence.HIGH else Confidence.MISSING)
            put(EventField.DELIVERY, if (location != null) Confidence.HIGH else Confidence.MISSING)
            put(EventField.KIND, if (kind == EventKind.OTHER) Confidence.LOW else Confidence.HIGH)
        }
        return ParsedEvent(key(details), details, confidence, raw.page)
    }

    /**
     * Identity of an event across versions of the same timetable: its session
     * code when it has one, else its title and date (a time change is then a
     * change of the same event, not a new one).
     */
    fun key(details: EventDetails): String = details.sessionCode?.let { "code:" + it.lowercase() }
        ?: ("item:" + details.date + ":" + slug(details.title))

    fun slug(text: String): String = TextValues.normalize(text).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60)
}
