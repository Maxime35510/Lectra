package com.lectra.app.ui.calendar

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lectra.app.calendar.CalendarPipeline
import com.lectra.app.calendar.document.DocumentException
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.importing.ImportPlan
import com.lectra.app.calendar.importing.ImportPlanner
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.parse.ParseContext
import com.lectra.app.calendar.parse.TimetableFormatException
import com.lectra.app.calendar.parse.TimetableParsers
import com.lectra.app.calendar.store.CalendarStore
import com.lectra.app.catalog.AccountKey
import com.lectra.app.catalog.CatalogStore
import com.lectra.app.institution.Institution
import com.lectra.app.institution.InstitutionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

sealed interface ImportState {
    data object Idle : ImportState
    data class Reading(val fileName: String) : ImportState
    data class Preview(val plan: ImportPlan) : ImportState
    data class Failed(val message: String) : ImportState
}

data class CalendarUiState(
    val institutionId: String? = null,
    /** Null while the calendar is loading from storage. */
    val data: CalendarData? = null,
    val month: YearMonth = YearMonth.now(),
    val selected: LocalDate = LocalDate.now(),
    val import: ImportState = ImportState.Idle,
    val message: String? = null,
)

/**
 * The Calendar tab. Data lives in the active institution's folder, per
 * Blackboard account; everything is read and parsed on the phone, off the
 * main thread, and nothing is written before the student confirms.
 */
class CalendarViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(CalendarUiState())
    val state: StateFlow<CalendarUiState> = _state.asStateFlow()

    private var institution: Institution? = null
    private var store: CalendarStore? = null
    private var importJob: Job? = null

    /** Shows the calendar of [active] for the Blackboard account [accountKey] (or the last identified one). */
    fun bind(active: Institution, accountKey: String?) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val owner = withContext(Dispatchers.IO) {
                accountKey?.takeIf(AccountKey::isKnown)
                    ?: CatalogStore(context, active.id).lastAccount()
                    ?: CalendarStore.LOCAL_OWNER
            }
            val current = _state.value.data
            if (institution?.id == active.id && current?.owner == owner) return@launch
            if (institution?.id != active.id) cancelImport()
            institution = active
            val newStore = CalendarStore(File(InstitutionManager.institutionDir(context, active.id), "calendar"))
            store = newStore
            _state.update { it.copy(institutionId = active.id, data = null) }
            val data = withContext(Dispatchers.IO) { newStore.loadAdopting(active.id, owner) }
            if (store !== newStore) return@launch
            _state.update { it.copy(data = data) }
        }
    }

    fun select(date: LocalDate) = _state.update { it.copy(selected = date, month = YearMonth.from(date)) }

    fun showMonth(month: YearMonth) = _state.update { it.copy(month = month) }

    fun today() = select(LocalDate.now())

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun importDocument(uri: Uri) {
        val active = institution ?: return
        val data = _state.value.data ?: return
        importJob?.cancel()
        importJob = viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()
            }.let(ImportedDocument::sanitizeName)
            _state.update { it.copy(import = ImportState.Reading(name)) }
            val result = withContext(Dispatchers.Default) {
                try {
                    val bytes = withContext(Dispatchers.IO) { readBounded(uri) }
                    val document = ImportedDocument(name, bytes)
                    val context = ParseContext(
                        institutionId = active.id,
                        institutionZone = TimetableParsers.institutionZone(active.id, active.knownProfile),
                        deviceZone = ZoneId.systemDefault(),
                    )
                    ImportState.Preview(CalendarPipeline.prepare(document, context, data))
                } catch (e: DocumentException) {
                    ImportState.Failed(e.message ?: "This file could not be read.")
                } catch (e: TimetableFormatException) {
                    ImportState.Failed(e.message ?: "No timetable was found in this file.")
                } catch (_: java.io.IOException) {
                    ImportState.Failed("This file could not be opened.")
                } catch (_: SecurityException) {
                    ImportState.Failed("Lectra is not allowed to read this file.")
                }
            }
            _state.update { it.copy(import = result) }
        }
    }

    /** Copies the chosen file into memory, refusing anything larger than a timetable can be. */
    private fun readBounded(uri: Uri): ByteArray {
        val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw java.io.IOException("No stream")
        input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > ImportedDocument.MAX_BYTES) {
                    throw DocumentException(DocumentException.Reason.TOO_LARGE, "This file is too large for a timetable (more than 20 MB).")
                }
            }
            return out.toByteArray()
        }
    }

    fun correctInPreview(key: String, correction: Corrections) = _state.update { s ->
        val preview = s.import as? ImportState.Preview ?: return@update s
        s.copy(import = ImportState.Preview(preview.plan.withCorrection(key, correction)))
    }

    fun cancelImport() {
        importJob?.cancel()
        _state.update { it.copy(import = ImportState.Idle) }
    }

    fun confirmImport() {
        val preview = _state.value.import as? ImportState.Preview ?: return
        val current = _state.value.data ?: return
        val target = store ?: return
        viewModelScope.launch {
            val revisionId = ImportPlanner.nextRevisionId(current)
            val updated = ImportPlanner.apply(current, preview.plan, revisionId, System.currentTimeMillis())
            val saved = withContext(Dispatchers.IO) { runCatching { target.save(updated) }.isSuccess }
            if (!saved) {
                _state.update { it.copy(message = "The timetable could not be saved. Check the free space on your phone.") }
                return@launch
            }
            val first = preview.plan.parsed.events.minOfOrNull { it.details.date }
            val today = LocalDate.now()
            val focus = if (first != null && today.isBefore(first)) first else today
            val plan = preview.plan
            _state.update {
                it.copy(
                    data = updated,
                    import = ImportState.Idle,
                    selected = focus,
                    month = YearMonth.from(focus),
                    message = when {
                        plan.upToDate -> "Your calendar was already up to date."
                        plan.isFirstImport -> "Timetable imported: ${plan.added.size} classes."
                        else -> "Timetable updated: ${plan.added.size} new, ${plan.changed.size} changed, ${plan.removed.size} removed."
                    },
                )
            }
        }
    }

    /** Saves the student's correction of an imported event. */
    fun correctEvent(eventId: String, correction: Corrections) {
        val current = _state.value.data ?: return
        val target = store ?: return
        val updated = ImportPlanner.correct(current, eventId, correction)
        _state.update { it.copy(data = updated) }
        viewModelScope.launch(Dispatchers.IO) { runCatching { target.save(updated) } }
    }

    /** Removes the whole calendar of this account (the student asked for it). */
    fun removeTimetable() {
        val current = _state.value.data ?: return
        val target = store ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { target.delete(current.owner) }
            _state.update { it.copy(data = CalendarData(current.institutionId, current.owner), message = "Timetable removed from this phone.") }
        }
    }
}
