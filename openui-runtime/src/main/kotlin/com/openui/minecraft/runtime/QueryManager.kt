package com.openui.minecraft.runtime

import com.openui.lang.EvaluationContext
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSource
import com.openui.lang.OpenUIException
import com.openui.lang.OpenUIValue
import com.openui.lang.ParseResult
import com.openui.lang.QueryNode
import com.openui.lang.QueryStatementInfo
import java.util.concurrent.TimeUnit

internal class QueryManager(
    private val call: (String, OpenUIValue, (ToolResult) -> Unit) -> Unit,
    private val availableNames: () -> Set<String>,
) {
    private data class Request(val key: String, val reads: List<OpenUIValue?>)

    private class Entry {
        var request: Request? = null
        var token: Any? = null
        var result: OpenUIValue? = null
        var defaults: OpenUIValue = OpenUIValue.NULL
        var error: OpenUIError? = null
        var status = QueryStatus.Idle
        var interval: Double? = null
        var lastFinishedNanos: Long? = null
    }

    private var order: List<QueryStatementInfo> = emptyList()
    private var blocked: List<QueryStatementInfo> = emptyList()
    private var entries = LinkedHashMap<String, Entry>()

    fun clear() {
        entries.clear()
        order = emptyList()
        blocked = emptyList()
    }

    fun bind(statements: List<QueryStatementInfo>) {
        val previous = entries
        entries = LinkedHashMap()
        for (statement in statements) {
            val id = statement.statementId
            entries[id] = previous[id] ?: Entry()
        }

        // Visit prerequisites first. Statements left out by the topological sort wait on a cycle.
        val remaining = statements.associateBy { it.statementId }.toMutableMap()
        val readers = mutableMapOf<String, MutableList<String>>()
        val degrees = HashMap<String, Int>()
        val ready = ArrayDeque<String>()
        for ((id, query) in remaining) {
            val reads = query.waitFor.orEmpty().filter(remaining::containsKey)
            degrees[id] = reads.size
            if (reads.isEmpty()) ready.addLast(id)
            reads.forEach { readers.getOrPut(it, ::mutableListOf).add(id) }
        }
        order = buildList {
            while (ready.isNotEmpty()) {
                val id = ready.removeFirst()
                add(remaining.remove(id)!!)
                for (reader in readers[id].orEmpty()) {
                    if (degrees.merge(reader, -1, Int::plus) == 0) ready.addLast(reader)
                }
            }
        }
        blocked = remaining.values.toList()
        remaining.keys.forEach { wait(entries.getValue(it)) }
    }

    fun update(
        parsed: ParseResult,
        context: EvaluationContext,
        enabled: Boolean,
        now: Long,
        force: String? = null,
    ): Boolean {
        var started = false
        for (statement in blocked) {
            val entry = entries.getValue(statement.statementId)
            entry.defaults = statement.defaultsAst?.let { parsed.evaluate(it, context) }.orNullValue()
        }
        for (statement in order) {
            val id = statement.statementId
            val entry = entries.getValue(id)
            val dependencies = statement.waitFor.orEmpty().mapNotNull(entries::get)
            val node = parsed.toQueryNode(statement, context)
            entry.defaults = node.defaults
            entry.interval = node.refreshInterval
            if (!enabled) continue
            if (dependencies.any { it.result == null || it.status == QueryStatus.Error || it.status == QueryStatus.Waiting }) {
                wait(entry)
                continue
            }
            val key = try {
                node.cacheKey
            } catch (failure: OpenUIException) {
                wait(entry)
                entry.status = QueryStatus.Error
                entry.error = OpenUIError(OpenUIErrorSource.Query, failure.error.code, failure.error.message, id, toolName = node.toolName)
                continue
            }
            val request = Request(key, dependencies.map { it.result })
            if (entry.request != request || (entry.token == null && (force == id || due(entry, now)))) {
                start(node, entry, request)
                if (force == id) started = true
            }
        }
        return started
    }

    fun hasDue(now: Long): Boolean =
        entries.values.any { it.token == null && it.status != QueryStatus.Waiting && due(it, now) }

    private fun due(entry: Entry, now: Long): Boolean {
        val interval = entry.interval ?: return false
        val finished = entry.lastFinishedNanos ?: return false
        return interval.isFinite() && interval > 0 &&
            now - finished >= (interval * TimeUnit.SECONDS.toNanos(1)).toLong()
    }

    private fun wait(entry: Entry) {
        entry.token = null
        entry.request = null
        entry.error = null
        entry.status = QueryStatus.Waiting
    }

    private fun start(node: QueryNode, entry: Entry, request: Request) {
        val token = Any()
        entry.token = token
        entry.request = request
        entry.error = null
        entry.status = if (entry.result == null) QueryStatus.Loading else QueryStatus.Refetching
        call(node.toolName, node.args) { result ->
            if (entries[node.statementId] !== entry || entry.token !== token) return@call
            entry.token = null
            entry.lastFinishedNanos = System.nanoTime()
            when (result) {
                is ToolResult.Success -> {
                    entry.result = result.value
                    entry.status = QueryStatus.Success
                }
                is ToolResult.Failure -> {
                    entry.status = QueryStatus.Error
                    entry.error = toolDiagnostic(OpenUIErrorSource.Query, node.statementId, node.toolName, result, availableNames)
                }
            }
        }
    }

    fun results(): Map<String, OpenUIValue> = buildMap {
        for ((id, entry) in this@QueryManager.entries) entry.result?.let { put(id, it) }
    }

    fun states(): Map<String, QueryState> = entries.mapValues { (_, entry) ->
        QueryState(entry.status, entry.result ?: entry.defaults, entry.error)
    }
}

internal fun toolDiagnostic(
    source: OpenUIErrorSource,
    id: String,
    name: String,
    failure: ToolResult.Failure,
    availableNames: () -> Set<String>,
): OpenUIError {
    val hint = if (failure.code == OpenUIErrorCode.ToolNotFound) {
        val names = availableNames().sorted()
        if (names.isEmpty()) "No tools are registered." else "Available tools: ${names.joinToString()}"
    } else null
    return OpenUIError(source, failure.code, failure.message, id, toolName = name, hint = hint)
}
