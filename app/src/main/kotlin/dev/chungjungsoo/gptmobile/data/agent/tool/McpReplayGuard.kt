package dev.chungjungsoo.gptmobile.data.agent.tool

import dev.chungjungsoo.gptmobile.data.agent.AgentTool
import dev.chungjungsoo.gptmobile.data.agent.AgentToolResult
import dev.chungjungsoo.gptmobile.data.agent.ToolResultContent
import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Known observations can be refreshed with a new call ID. Unknown MCP tools may have side effects.
internal val observationTools = setOf(
    "get_file_contents", "get_commit", "get_me", "list_branches", "list_commits", "list_pull_requests",
    "pull_request_read", "search_code", "search_pull_requests", "get_check_runs", "get_status", "get_pull_request_diff",
    "list_issues", "issue_read", "search_issues", "search_repositories", "get_repository", "list_tags", "list_releases"
)

// One guard per collected reply, shared by all of its sessions. Reserve before suspension and
// never release on timeout, cancellation or an error: the server may already have committed.
internal class McpReplayGuard(private val blockedMessage: String, private val strictIds: Boolean) {
    private val ids = mutableSetOf<String>()
    private val operations = mutableSetOf<String>()

    fun protect(resolved: ResolvedAgentTool): ResolvedAgentTool {
        if (!resolved.modelToolName.startsWith("mcp__")) return resolved
        val tool = object : AgentTool by resolved.tool {
            override suspend fun execute(callId: String, arguments: JsonObject): AgentToolResult {
                val name = resolved.realToolName
                val scope = JsonArray(listOf(JsonPrimitive(resolved.connectionUid), JsonPrimitive(name))).toString()
                val read = name in observationTools
                val key = if (read && strictIds) null else operationKey(scope, name, arguments)
                // Some adapters synthesize IDs from the round-local index. Never mistake a different
                // request in a later round for a replay solely because of that index.
                val id = if (strictIds) callId else "$callId:$key"
                val permitted = synchronized(this@McpReplayGuard) {
                    ids.add(id) && (read || operations.add(checkNotNull(key)))
                }
                if (!permitted) return AgentToolResult(callId, ToolResultContent.Text("$BLOCKED $blockedMessage"), true)
                return resolved.tool.execute(callId, arguments)
            }
        }
        return resolved.copy(tool = tool)
    }

    private fun operationKey(scope: String, name: String, arguments: JsonObject): String {
        // Different commit messages or a refreshed precondition do not make the same file change new.
        val fields = when (name) {
            "create_or_update_file" -> setOf("owner", "repo", "branch", "path", "content", "allow_symlink_write")
            "push_files" -> setOf("owner", "repo", "branch", "files")
            "create_pull_request" -> setOf("owner", "repo", "base", "head")
            "create_branch" -> setOf("owner", "repo", "branch")
            else -> null
        }
        val target = if (fields != null && "repo" in arguments && "owner" in arguments) {
            JsonObject(arguments.filterKeys { it in fields })
        } else {
            arguments
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(scope.encodeToByteArray())
        digest.update(canonical(target, 0).toString().encodeToByteArray())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun canonical(value: JsonElement, depth: Int): JsonElement {
        require(depth <= 128) { "Tool arguments are too deeply nested." }
        return when (value) {
            is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonical(it.value, depth + 1) })
            is JsonArray -> JsonArray(value.map { canonical(it, depth + 1) })
            is JsonPrimitive -> value
        }
    }

    companion object {
        const val BLOCKED = "MCP_REPLAY_BLOCKED:"
    }
}
