package dev.chungjungsoo.gptmobile.data.agent

import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

data class AgentRunLimits(
    val runTimeoutMillis: Long = 30 * 60 * 1000L,
    val maxRounds: Int = 32,
    val maxToolCalls: Int = 128,
    val maxConcurrentTools: Int = 4,
    val toolTimeoutMillis: Long = 120 * 1000L,
    val maxToolOutputBytes: Int = 256 * 1024
)

fun interface ToolCompletion {
    suspend fun save(result: AgentToolResult)
}

class AgentRunner(
    private val limits: AgentRunLimits = AgentRunLimits(),
    private val afterCompleteExchange: (suspend (List<AgentToolExchange>) -> List<AgentToolExchange>)? = null
) {
    fun run(
        session: AgentProviderSession,
        tools: List<AgentTool>,
        onToolStart: (suspend (ProviderEvent.ToolCall) -> ToolCompletion)? = null
    ): Flow<AgentRunEvent> = flow {
        val diagnostic = currentCoroutineContext()[AgentDiagnostic]
        val toolByName = tools.associateBy { it.definition.name }
        var executableToolByName = toolByName
        var exposedDefinitions = tools.map { it.definition }
        val exchanges = mutableListOf<AgentToolExchange>()
        var rounds = 0
        var toolCallCount = 0
        var toolMayHaveExecuted = false
        var retriedWithoutTools = false

        val finishedInTime = withTimeoutOrNull(limits.runTimeoutMillis) {
            while (true) {
                if (rounds >= limits.maxRounds) {
                    diagnostic?.stop(AgentStop.AGENT_ROUND_LIMIT, limits.maxRounds.toLong())
                    emit(failed("Agent stopped after ${limits.maxRounds} model/tool rounds."))
                    return@withTimeoutOrNull
                }
                rounds += 1
                diagnostic?.beginRound()

                val calls = mutableListOf<ProviderEvent.ToolCall>()
                var completed = false
                var failed = false
                try {
                    session.streamRound(exposedDefinitions, exchanges)
                        .transformWhile { event ->
                            emit(event)
                            event !is ProviderEvent.Failed
                        }
                        .collect { event ->
                            when (event) {
                                is ProviderEvent.ToolCall -> {
                                    if (!session.handlesToolsInternally) {
                                        calls += event
                                    }
                                    emit(AgentRunEvent.Provider(event))
                                }

                                is ProviderEvent.ToolResult -> emit(AgentRunEvent.ToolFinished(event.call, event.result))

                                is ProviderEvent.Failed -> {
                                    failed = true
                                    diagnostic?.providerFailed()
                                    emit(AgentRunEvent.Provider(event))
                                }

                                is ProviderEvent.Notice -> emit(AgentRunEvent.Notice(event.message, event.persistent))

                                ProviderEvent.Completed -> completed = true

                                else -> emit(AgentRunEvent.Provider(event))
                            }
                        }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: ToolDefinitionsRejectedException) {
                    if (exposedDefinitions.isNotEmpty() && !toolMayHaveExecuted && !retriedWithoutTools) {
                        retriedWithoutTools = true
                        exposedDefinitions = emptyList()
                        executableToolByName = emptyMap()
                        rounds -= 1
                        emit(AgentRunEvent.Notice(TOOLS_UNAVAILABLE_MESSAGE, persistent = true))
                        continue
                    }
                    diagnostic?.providerFailed()
                    emit(failed(error.message ?: "Tools are unavailable for this model."))
                    return@withTimeoutOrNull
                } catch (error: Exception) {
                    diagnostic?.providerFailed()
                    emit(failed(error.message ?: "Provider request failed."))
                    return@withTimeoutOrNull
                }

                if (failed) return@withTimeoutOrNull
                if (calls.isEmpty()) {
                    if (completed) emit(AgentRunEvent.Provider(ProviderEvent.Completed))
                    return@withTimeoutOrNull
                }
                if (rounds >= limits.maxRounds) {
                    diagnostic?.stop(AgentStop.AGENT_ROUND_LIMIT, limits.maxRounds.toLong())
                    emit(failed("Agent stopped after ${limits.maxRounds} model/tool rounds."))
                    return@withTimeoutOrNull
                }
                if (toolCallCount + calls.size > limits.maxToolCalls) {
                    diagnostic?.stop(AgentStop.AGENT_TOOL_LIMIT, limits.maxToolCalls.toLong())
                    emit(failed("Agent stopped before exceeding ${limits.maxToolCalls} tool calls."))
                    return@withTimeoutOrNull
                }

                toolMayHaveExecuted = true
                val results = executeRound(calls, executableToolByName, onToolStart) { emit(it) }
                toolCallCount += calls.size
                exchanges += AgentToolExchange(calls, results)
                afterCompleteExchange?.let { rewrite ->
                    val rewritten = rewrite(exchanges.toList())
                    exchanges.clear()
                    exchanges.addAll(rewritten)
                }
            }
        }

        if (finishedInTime == null) {
            diagnostic?.stop(AgentStop.AGENT_RUN_TIMEOUT, limits.runTimeoutMillis)
            emit(failed("Agent run timed out after ${limits.runTimeoutMillis} ms."))
        }
    }

    private suspend fun executeRound(
        calls: List<ProviderEvent.ToolCall>,
        tools: Map<String, AgentTool>,
        onToolStart: (suspend (ProviderEvent.ToolCall) -> ToolCompletion)?,
        publish: suspend (AgentRunEvent) -> Unit
    ): List<AgentToolResult> = coroutineScope {
        require(limits.maxConcurrentTools > 0)
        val results = arrayOfNulls<AgentToolResult>(calls.size)
        val active = mutableMapOf<Int, Deferred<AgentToolResult>>()
        var next = 0
        // Only the parent admits calls and publishes Flow events. Workers own their individual trace rows.
        while (next < calls.size || active.isNotEmpty()) {
            while (next < calls.size && active.size < limits.maxConcurrentTools) {
                ensureActive()
                val index = next++
                val call = calls[index]
                val completion = onToolStart?.invoke(call)
                publish(AgentRunEvent.ToolStarted(call))
                active[index] = async {
                    ensureActive()
                    val result = executeBounded(call, tools[call.name])
                    // Protect only the local commit of an already returned result, never the tool itself.
                    if (completion != null) withContext(NonCancellable) { completion.save(result) }
                    result
                }
            }
            val (index, result) = select<Pair<Int, AgentToolResult>> {
                active.forEach { (index, task) -> task.onAwait { index to it } }
            }
            active.remove(index)
            results[index] = result
            publish(AgentRunEvent.ToolFinished(calls[index], result))
        }
        results.requireNoNulls().toList()
    }

    private suspend fun executeBounded(
        call: ProviderEvent.ToolCall,
        tool: AgentTool?
    ): AgentToolResult {
        if (tool == null) {
            return AgentToolResult(
                callId = call.callId,
                content = ToolResultContent.Text("Tool '${call.name}' is not assigned to this profile."),
                isError = true
            )
        }

        return try {
            val result = withTimeoutOrNull(limits.toolTimeoutMillis) {
                tool.execute(call.callId, call.arguments)
            } ?: AgentToolResult(
                callId = call.callId,
                content = ToolResultContent.Text("Tool '${call.name}' timed out after ${limits.toolTimeoutMillis} ms."),
                isError = true
            )
            result.copy(content = boundContent(result.content))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AgentToolResult(
                callId = call.callId,
                content = ToolResultContent.Text(error.message ?: "Tool '${call.name}' failed."),
                isError = true
            ).let { it.copy(content = boundContent(it.content)) }
        }
    }

    private fun boundContent(content: ToolResultContent): ToolResultContent {
        val encoded = when (content) {
            is ToolResultContent.Text -> content.text
            is ToolResultContent.Json -> Json.encodeToString(content.value)
            is ToolResultContent.ResourceLinks -> Json.encodeToString(content.links.map { it.uri })
        }
        if (encoded.toByteArray(StandardCharsets.UTF_8).size <= limits.maxToolOutputBytes) return content
        return ToolResultContent.Text(truncateUtf8(encoded, limits.maxToolOutputBytes))
    }

    private fun truncateUtf8(value: String, maxBytes: Int): String {
        val result = StringBuilder()
        var index = 0
        var bytes = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val chunk = String(Character.toChars(codePoint))
            val chunkBytes = chunk.toByteArray(StandardCharsets.UTF_8).size
            if (bytes + chunkBytes > maxBytes) break
            result.append(chunk)
            bytes += chunkBytes
            index += Character.charCount(codePoint)
        }
        return result.toString()
    }

    private fun failed(message: String) = AgentRunEvent.Provider(ProviderEvent.Failed(message))

    private companion object {
        const val TOOLS_UNAVAILABLE_MESSAGE = "Tools unavailable for this model."
    }
}
