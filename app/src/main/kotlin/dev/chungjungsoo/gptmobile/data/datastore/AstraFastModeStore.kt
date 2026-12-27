package dev.chungjungsoo.gptmobile.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.model.supportsAstraFastMode
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class AstraFastModeStore @Inject constructor(private val store: DataStore<Preferences>) {
    private fun key(uid: String) = booleanPreferencesKey("astra_priority_$uid")

    fun enabled(platform: PlatformV2): Flow<Boolean> {
        if (platform.uid.isBlank() || !supportsAstraFastMode(platform)) return flowOf(false)
        val preference = key(platform.uid)
        return store.data.map { it[preference] == true }
            .distinctUntilChanged()
            .catch { error ->
                if (error !is IOException) throw error
                emit(false)
            }
    }

    suspend fun setEnabled(platform: PlatformV2, enabled: Boolean) {
        if (platform.uid.isBlank() || !supportsAstraFastMode(platform)) return
        val preference = key(platform.uid)
        store.edit { values ->
            if (enabled) values[preference] = true else values.remove(preference)
        }
    }
}
