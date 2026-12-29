package dev.chungjungsoo.gptmobile.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.chungjungsoo.gptmobile.BuildConfig
import java.io.File
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

@Singleton
class ToolErrorLog internal constructor(private val store: DataStore<Preferences>) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { File(context.noBackupFilesDir, "tool-errors.preferences_pb") }
        )
    )

    private val key = stringPreferencesKey("validation_errors")

    internal val entries = store.data.map<Preferences, List<String>?> { read(it) }.catch { error ->
        if (error !is Exception || error is CancellationException) throw error
        emit(null)
    }

    // Only validator-generated labels and counters, never a Throwable message or a tool trace.
    internal suspend fun record(failure: FunctionCallFailure) {
        try {
            val entry = "${Instant.now()} build=${BuildConfig.VERSION_CODE} ${failure.code} ${failure.diagnostic}"
            if (entry.length > 512 || entry.any(Char::isISOControl)) return
            withTimeoutOrNull(1000L) {
                store.edit { prefs ->
                    prefs[key] = (listOf(entry) + read(prefs)).take(MAX_ENTRIES).joinToString("\n")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Diagnostics must not replace the original validation failure.
        }
    }

    internal suspend fun clear() {
        store.edit { it.remove(key) }
    }

    private fun read(prefs: Preferences): List<String> = prefs[key]?.lines()?.take(MAX_ENTRIES).orEmpty()

    private companion object {
        const val MAX_ENTRIES = 10
    }
}
