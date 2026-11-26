package com.lectra.app.settings

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lectra.app.model.OutputSelection
import com.lectra.app.model.StorageDestination
import com.lectra.app.work.SpeedProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Choices Lectra remembers between launches. */
data class UserPreferences(
    val outputs: OutputSelection = OutputSelection.DEFAULT,
    /** Default destination of new jobs. Only PHONE works until Google Drive (Phase 6). */
    val destination: StorageDestination = StorageDestination.PHONE,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Storage Access Framework tree chosen by the user; null = Downloads/Lectra. */
    val folderUri: String? = null,
    val folderName: String? = null,
    /** Transfers (the speech model download today, Drive uploads later) only on Wi-Fi. */
    val wifiOnly: Boolean = false,
    /** Start queued jobs only while the phone is charging. */
    val chargingOnly: Boolean = false,
    /** Phase 6: delete the phone copy once Drive confirms the upload. Off until the user turns it on. */
    val deleteAfterUpload: Boolean = false,
    /** Sound for the "finished" notification. Off by default: every notification is silent. */
    val notificationSound: Boolean = false,
    /** Speeds measured on this phone, for remaining-time estimates. */
    val speeds: SpeedProfile = SpeedProfile(),
) {
    /** Destination actually usable now: Drive is not integrated before Phase 6. */
    val effectiveDestination: StorageDestination get() = StorageDestination.PHONE
}

/** Storage abstraction so ViewModels stay testable on the JVM. */
interface PreferencesStore {
    val preferences: Flow<UserPreferences>
    suspend fun save(preferences: UserPreferences)

    suspend fun update(transform: (UserPreferences) -> UserPreferences) = save(transform(preferences.first()))
}

// One DataStore per process for this file (required by DataStore).
private val Context.lectraPreferences by preferencesDataStore(name = "lectra_preferences")

class DataStorePreferencesStore(context: Context) : PreferencesStore {
    private val store = context.applicationContext.lectraPreferences

    override val preferences: Flow<UserPreferences> = store.data.map(::read)

    override suspend fun save(preferences: UserPreferences) {
        store.edit { write(it, preferences) }
    }

    /** Atomic read-modify-write inside DataStore. */
    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        store.edit { write(it, transform(read(it))) }
    }

    private fun read(p: Preferences) = UserPreferences(
        outputs = OutputSelection(
            video = p[VIDEO] ?: OutputSelection.DEFAULT.video,
            audio = p[AUDIO] ?: OutputSelection.DEFAULT.audio,
            transcript = p[TRANSCRIPT] ?: OutputSelection.DEFAULT.transcript,
        ),
        destination = p[DESTINATION]?.let { name -> StorageDestination.entries.firstOrNull { it.name == name } }
            ?: StorageDestination.PHONE,
        theme = p[THEME]?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } } ?: ThemeMode.SYSTEM,
        folderUri = p[FOLDER_URI],
        folderName = p[FOLDER_NAME],
        wifiOnly = p[WIFI_ONLY] ?: false,
        chargingOnly = p[CHARGING_ONLY] ?: false,
        deleteAfterUpload = p[DELETE_AFTER_UPLOAD] ?: false,
        notificationSound = p[NOTIFICATION_SOUND] ?: false,
        speeds = SpeedProfile(p[SPEED_VIDEO], p[SPEED_AUDIO], p[SPEED_PREPARE], p[SPEED_TRANSCRIBE]),
    )

    private fun write(p: MutablePreferences, v: UserPreferences) {
        p[VIDEO] = v.outputs.video
        p[AUDIO] = v.outputs.audio
        p[TRANSCRIPT] = v.outputs.transcript
        p[DESTINATION] = v.destination.name
        p[THEME] = v.theme.name
        if (v.folderUri != null) p[FOLDER_URI] = v.folderUri else p.remove(FOLDER_URI)
        if (v.folderName != null) p[FOLDER_NAME] = v.folderName else p.remove(FOLDER_NAME)
        p[WIFI_ONLY] = v.wifiOnly
        p[CHARGING_ONLY] = v.chargingOnly
        p[DELETE_AFTER_UPLOAD] = v.deleteAfterUpload
        p[NOTIFICATION_SOUND] = v.notificationSound
        fun put(key: Preferences.Key<Double>, value: Double?) = if (value != null) p[key] = value else p.remove(key)
        put(SPEED_VIDEO, v.speeds.videoCopy)
        put(SPEED_AUDIO, v.speeds.audioCopy)
        put(SPEED_PREPARE, v.speeds.audioPreparation)
        put(SPEED_TRANSCRIBE, v.speeds.transcription)
    }

    private companion object {
        val VIDEO = booleanPreferencesKey("output_video")
        val AUDIO = booleanPreferencesKey("output_audio")
        val TRANSCRIPT = booleanPreferencesKey("output_transcript")
        val DESTINATION = stringPreferencesKey("destination")
        val THEME = stringPreferencesKey("theme")
        val FOLDER_URI = stringPreferencesKey("folder_uri")
        val FOLDER_NAME = stringPreferencesKey("folder_name")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val CHARGING_ONLY = booleanPreferencesKey("charging_only")
        val DELETE_AFTER_UPLOAD = booleanPreferencesKey("delete_after_upload")
        val NOTIFICATION_SOUND = booleanPreferencesKey("notification_sound")
        val SPEED_VIDEO = doublePreferencesKey("speed_video_copy")
        val SPEED_AUDIO = doublePreferencesKey("speed_audio_copy")
        val SPEED_PREPARE = doublePreferencesKey("speed_audio_preparation")
        val SPEED_TRANSCRIBE = doublePreferencesKey("speed_transcription")
    }
}
