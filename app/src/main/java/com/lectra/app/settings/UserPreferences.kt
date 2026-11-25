package com.lectra.app.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lectra.app.model.OutputSelection
import com.lectra.app.model.StorageDestination
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Choices Lectra remembers between launches. */
data class UserPreferences(
    val outputs: OutputSelection = OutputSelection.DEFAULT,
    val destination: StorageDestination = StorageDestination.PHONE,
)

/** Storage abstraction so ViewModels stay testable on the JVM. */
interface PreferencesStore {
    val preferences: Flow<UserPreferences>
    suspend fun save(preferences: UserPreferences)
}

// One DataStore per process for this file (required by DataStore).
private val Context.lectraPreferences by preferencesDataStore(name = "lectra_preferences")

class DataStorePreferencesStore(context: Context) : PreferencesStore {
    private val store = context.applicationContext.lectraPreferences

    override val preferences: Flow<UserPreferences> = store.data.map { p ->
        UserPreferences(
            outputs = OutputSelection(
                video = p[VIDEO] ?: OutputSelection.DEFAULT.video,
                audio = p[AUDIO] ?: OutputSelection.DEFAULT.audio,
                transcript = p[TRANSCRIPT] ?: OutputSelection.DEFAULT.transcript,
            ),
            destination = p[DESTINATION]?.let { name -> StorageDestination.entries.firstOrNull { it.name == name } }
                ?: StorageDestination.PHONE,
        )
    }

    override suspend fun save(preferences: UserPreferences) {
        store.edit { p ->
            p[VIDEO] = preferences.outputs.video
            p[AUDIO] = preferences.outputs.audio
            p[TRANSCRIPT] = preferences.outputs.transcript
            p[DESTINATION] = preferences.destination.name
        }
    }

    private companion object {
        val VIDEO = booleanPreferencesKey("output_video")
        val AUDIO = booleanPreferencesKey("output_audio")
        val TRANSCRIPT = booleanPreferencesKey("output_transcript")
        val DESTINATION = stringPreferencesKey("destination")
    }
}
