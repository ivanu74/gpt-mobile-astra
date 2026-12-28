package dev.chungjungsoo.gptmobile.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import dev.chungjungsoo.gptmobile.data.dto.openai.request.supportsWebSearch
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class WebSearchStore @Inject constructor(private val store: DataStore<Preferences>) {
    private fun key(uid: String) = booleanPreferencesKey("astra_web_search_$uid")

    fun enabled(profile: PlatformV2): Flow<Boolean> {
        if (!supportsWebSearch(profile)) return flowOf(false)
        val preference = key(profile.uid)
        return store.data.map { it[preference] == true }.distinctUntilChanged().catch { error ->
            if (error !is IOException) throw error
            emit(false)
        }
    }

    suspend fun setEnabled(profile: PlatformV2, value: Boolean) {
        if (!supportsWebSearch(profile)) return
        val preference = key(profile.uid)
        store.edit { if (value) it[preference] = true else it.remove(preference) }
    }
}
