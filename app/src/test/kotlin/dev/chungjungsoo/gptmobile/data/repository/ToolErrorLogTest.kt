package dev.chungjungsoo.gptmobile.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.chungjungsoo.gptmobile.data.dto.openai.response.FunctionCallArgumentsDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItem
import dev.chungjungsoo.gptmobile.data.dto.openai.response.OutputItemDoneEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseCompletedEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseErrorEvent
import dev.chungjungsoo.gptmobile.data.dto.openai.response.ResponseObject
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolErrorLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun conflictRecordsOnlyMetadataAndSurvivesReopening() = runBlocking {
        val original = """{"private_field":"${"секрет界😀".repeat(1500)}"}"""
        val changed = original.replaceFirst("с", "\uFFFD\uFFFD")
        val first = FunctionCallArgumentsDoneEvent("private_id", 0, original, 3)
        val item = OutputItem("function_call", first.itemId, "private_call", "private_tool", changed)
        val second = OutputItemDoneEvent(0, item, 4).apply { resumeAttempt = 1 }
        withLog { log ->
            val event = flowOf(first, second).validatedFunctionCalls(setOf("private_tool")) {
                log.record(it)
                "localized"
            }.single() as ResponseErrorEvent
            assertEquals("localized", event.message)
            assertEquals("function_arguments_conflict", event.code)
        }
        withLog { log ->
            val entry = checkNotNull(log.entries.first()).single()
            assertTrue(entry.contains("function_arguments_conflict conflict=values"))
            assertTrue(entry.contains("arguments.done sequence=3 attempt=0"))
            assertTrue(entry.contains("item.done sequence=4 attempt=1"))
            assertTrue(entry.contains("bytes=${original.encodeToByteArray().size} U+FFFD=0"))
            assertTrue(entry.contains("bytes=${changed.encodeToByteArray().size} U+FFFD=2"))
            assertFalse(entry.contains("private"))
            assertFalse(entry.contains("екрет"))
            assertFalse(entry.contains("😀"))
        }
    }

    @Test
    fun matchingSnapshotsWithLiteralReplacementCharactersDoNotCreateEntries() = runBlocking {
        val raw = """{"text":"Привет\uFFFD"}""".replace("\\uFFFD", "\uFFFD")
        val item = OutputItem("function_call", "fc", "call", "read", raw)
        val done = FunctionCallArgumentsDoneEvent(item.id, 0, raw)
        val end = ResponseCompletedEvent(ResponseObject("resp"))
        withLog { log ->
            val events = flowOf(done, OutputItemDoneEvent(0, item), end).validatedFunctionCalls(setOf("read")) {
                log.record(it)
                "localized"
            }.toList()
            assertTrue(events.last() is ResponseCompletedEvent)
            assertTrue(checkNotNull(log.entries.first()).isEmpty())
        }
    }

    @Test
    fun keepsTenMostRecentAndClearsOnlyTheErrorLog() = runBlocking {
        withLog { log ->
            repeat(12) { log.record(FunctionCallFailure("position index=$it")) }
            val entries = checkNotNull(log.entries.first())
            assertEquals((11 downTo 2).toList(), entries.map { it.substringAfterLast('=').toInt() })
            log.clear()
            assertTrue(checkNotNull(log.entries.first()).isEmpty())
        }
        withLog { assertTrue(checkNotNull(it.entries.first()).isEmpty()) }
    }

    @Test
    fun storageFailureDoesNotMaskValidationError() = runBlocking {
        withLog({ throw IOException("private failure") }) { log ->
            val bad = FunctionCallArgumentsDoneEvent("private_id", 0, "not JSON")
            val result = flowOf(bad).validatedFunctionCalls(setOf("write")) {
                log.record(it)
                "localized"
            }.single() as ResponseErrorEvent
            assertEquals("function_validation", result.code)
            assertEquals("localized", result.message)
        }
    }

    private suspend fun withLog(
        file: () -> File = { File(folder.root, "errors.preferences_pb") },
        block: suspend (ToolErrorLog) -> Unit
    ) {
        val job = Job()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job), produceFile = file)
            block(ToolErrorLog(store))
        } finally {
            job.cancelAndJoin()
        }
    }
}
