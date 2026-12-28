package dev.chungjungsoo.gptmobile.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import dev.chungjungsoo.gptmobile.data.agent.AgentRunLimits
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal enum class AgentLimit(val range: IntRange, val default: Int) {
    ROUNDS(1..128, AgentRunLimits().maxRounds),
    CALLS(1..512, AgentRunLimits().maxToolCalls),
    PARALLEL(1..16, AgentRunLimits().maxConcurrentTools),
    MINUTES(1..120, (AgentRunLimits().runTimeoutMillis / 60_000).toInt()),
    SECONDS(10..600, (AgentRunLimits().toolTimeoutMillis / 1000).toInt()),
    KIB(16..2048, AgentRunLimits().maxToolOutputBytes / 1024);

    val key = intPreferencesKey("astra_agent_$name")
}

class AgentLimitStore @Inject constructor(private val store: DataStore<Preferences>) {
    internal val values = store.data.map { prefs ->
        AgentLimit.entries.associateWith { field ->
            prefs[field.key]?.takeIf { it in field.range } ?: field.default
        }
    }

    internal suspend fun save(settings: Map<AgentLimit, Int>) {
        store.edit { prefs ->
            for (field in AgentLimit.entries) {
                val value = settings.getValue(field)
                require(value in field.range)
                if (value == field.default) prefs.remove(field.key) else prefs[field.key] = value
            }
        }
    }

    suspend fun snapshot(): AgentRunLimits {
        val saved = values.first()
        return AgentRunLimits(
            maxRounds = saved.getValue(AgentLimit.ROUNDS),
            maxToolCalls = saved.getValue(AgentLimit.CALLS),
            maxConcurrentTools = saved.getValue(AgentLimit.PARALLEL),
            runTimeoutMillis = saved.getValue(AgentLimit.MINUTES) * 60_000L,
            toolTimeoutMillis = saved.getValue(AgentLimit.SECONDS) * 1000L,
            maxToolOutputBytes = saved.getValue(AgentLimit.KIB) * 1024
        )
    }
}
