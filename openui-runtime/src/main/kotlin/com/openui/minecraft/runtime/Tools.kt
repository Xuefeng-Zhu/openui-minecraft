package com.openui.minecraft.runtime

import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIValue
import java.util.concurrent.CompletionStage

/**
 * Resolves a case-sensitive tool name. Return null for an unknown tool. Futures may complete on
 * any thread and their results are applied by [OpenUISession.tick]. Implementations start promptly.
 */
public fun interface ToolProvider {
    public fun call(name: String, args: OpenUIValue): CompletionStage<OpenUIValue>?

    /** Names to include in missing-tool diagnostics. */
    public fun availableNames(): Set<String> = emptySet()
}

/** Lets an MCP adapter distinguish transport failures from ordinary tool errors. */
public class McpToolException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Lifecycle of a declared query. */
public enum class QueryStatus {
    Idle,
    Waiting,
    Loading,
    Refetching,
    Success,
    Error,
}

/** A query's visible data and current fetch status. */
public data class QueryState(
    public val status: QueryStatus,
    public val data: OpenUIValue,
    public val error: OpenUIError? = null,
)

/** Per-step outcome from an internal tool call. */
internal sealed interface ToolResult {
    data class Success(val value: OpenUIValue) : ToolResult
    data class Failure(val code: OpenUIErrorCode, val message: String) : ToolResult
}
