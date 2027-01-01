package dev.chungjungsoo.gptmobile.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.chungjungsoo.gptmobile.data.model.ReplyVerbosity
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class VerbosityStore @Inject constructor(private val store: DataStore<Preferences>) {
    private fun profileKey(uid: String) = stringPreferencesKey("astra_verbosity_profile_$uid")

    private fun chatKey(id: Int): Preferences.Key<String> {
        require(id > 0)
        return stringPreferencesKey("astra_verbosity_chat_$id")
    }

    fun profile(uid: String) = observe(profileKey(uid))

    fun chat(id: Int) = observe(chatKey(id))

    fun setProfile(uid: String, value: ReplyVerbosity?) = profileKey(uid).let { key ->
        require(uid.isNotBlank())
        key to value
    }

    suspend fun saveProfile(uid: String, value: ReplyVerbosity?) {
        require(uid.isNotBlank())
        save(profileKey(uid), value)
    }

    suspend fun saveChat(id: Int, value: ReplyVerbosity?) = save(chatKey(id), value)

    suspend fun snapshot(uid: String, id: Int): ReplyVerbosity? = observe(profileKey(uid), id.takeIf { it > 0 }?.let(::chatKey)).first()

    private fun observe(base: Preferences.Key<String>, overrideKey: Preferences.Key<String>? = null): Flow<ReplyVerbosity?> = store.data
        .map { prefs -> ReplyVerbosity.parse(overrideKey?.let { prefs[it] }) ?: ReplyVerbosity.parse(prefs[base]) }
        .distinctUntilChanged()
        .catch { error ->
            if (error !is IOException) throw error
            emit(null)
        }

    private suspend fun save(key: Preferences.Key<String>, value: ReplyVerbosity?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(key) else prefs[key] = value.wire
        }
    }
}
