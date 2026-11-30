package com.lectra.app.notifications

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

// Its own file: Lectra's other preferences are never rewritten by the notification settings.
private val Context.notificationSettings by preferencesDataStore(name = "lectra_notifications")

class NotificationSettingsStore(context: Context) {
    private val store = context.applicationContext.notificationSettings

    val settings: Flow<NotificationSettings> = store.data.map(::read)

    suspend fun current(): NotificationSettings = settings.first()

    suspend fun setEnabled(category: NotificationCategory, on: Boolean) = store.edit { p ->
        val disabled = read(p).disabled.let { if (on) it - category else it + category }
        p[DISABLED] = disabled.joinToString(",") { it.name }
    }

    suspend fun setReminderDelays(delays: Set<Int>) = store.edit { p ->
        p[DELAYS] = ReminderDelays.valid(delays).joinToString(",")
    }

    suspend fun setReminderSound(on: Boolean) = store.edit { it[SOUND] = on }

    private fun read(p: Preferences) = NotificationSettings(
        disabled = p[DISABLED].orEmpty().split(',').mapNotNull(NotificationCategory::byName).toSet(),
        // No reminder delay at all is a valid choice ("Upcoming class" stays on for nothing else).
        reminderDelays = p[DELAYS]?.let { s -> ReminderDelays.valid(s.split(',').mapNotNull { it.toIntOrNull() }.toSet()) } ?: ReminderDelays.DEFAULT,
        reminderSound = p[SOUND] ?: false,
    )

    private companion object {
        val DISABLED = stringPreferencesKey("disabled_categories")
        val DELAYS = stringPreferencesKey("reminder_delays")
        val SOUND = booleanPreferencesKey("reminder_sound")
    }
}
