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
    private class Fetch(val node: QueryNode) {
        var running = false
        var refreshQueued = false
        var outcome: ToolResult? = null
        var data: OpenUIValue? = null
        var startedNanos = 0L
        var finishedNanos = 0L
    }

    private class Entry {
        var fetch: Fetch? = null
            set(value) {
                if (field !== value) {
                    previousData = field?.data ?: previousData
                    field = value
                }
            }
        private var previousData: OpenUIValue? = null
        val result: OpenUIValue? get() = fetch?.data ?: previousData
        var defaults: OpenUIValue = OpenUIValue.NULL
        var invalid: OpenUIError? = null
        var waiting = false
        var interval: Double? = null

        val status: QueryStatus get() = when {
            invalid != null -> QueryStatus.Error
            waiting -> QueryStatus.Waiting
            fetch?.running == true -> if (result == null) QueryStatus.Loading else QueryStatus.Refetching
            fetch?.outcome is ToolResult.Failure -> QueryStatus.Error
            fetch?.outcome is ToolResult.Success -> QueryStatus.Success
            else -> QueryStatus.Idle
        }
    }

    private val cache = HashMap<String, Fetch>()
    private var order: List<QueryStatementInfo> = emptyList()
    private var blocked: List<QueryStatementInfo> = emptyList()
    private var entries = LinkedHashMap<String, Entry>()

    fun clear() {
        entries.clear()
        cache.clear()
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
        var accepted = false
        val requests = LinkedHashSet<Fetch>()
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
                entry.invalid = OpenUIError(OpenUIErrorSource.Query, failure.error.code, failure.error.message, id, toolName = node.toolName)
                continue
            }
            entry.waiting = false
            entry.invalid = null
            val fetch = cache.getOrPut(key) { Fetch(node) }
            entry.fetch = fetch
            if (force == id) accepted = true
            if (force == id || due(entry, now) || (!fetch.running && (fetch.refreshQueued || fetch.outcome == null))) {
                requests += fetch
            }
        }
        val active = entries.values.mapNotNullTo(HashSet()) { it.fetch }
        cache.values.retainAll(active)
        for (fetch in requests) {
            if (fetch.running) fetch.refreshQueued = true else start(fetch, now)
        }
        return accepted
    }

    fun hasDue(now: Long): Boolean = entries.values.any { due(it, now) }

    private fun due(entry: Entry, now: Long): Boolean {
        val interval = entry.interval ?: return false
        val fetch = entry.fetch ?: return false
        if (fetch.refreshQueued || (!fetch.running && fetch.outcome == null)) return false
        val since = if (fetch.running) fetch.startedNanos else fetch.finishedNanos
        return interval.isFinite() && interval > 0 &&
            now - since >= (interval * TimeUnit.SECONDS.toNanos(1)).toLong().coerceAtLeast(1)
    }

    private fun wait(entry: Entry) {
        entry.fetch = null
        entry.invalid = null
        entry.waiting = true
    }

    private fun start(fetch: Fetch, now: Long) {
        val node = fetch.node
        fetch.running = true
        fetch.refreshQueued = false
        fetch.startedNanos = now
        call(node.toolName, node.args) { result ->
            if (cache[node.cacheKey] !== fetch) return@call
            fetch.running = false
            fetch.finishedNanos = System.nanoTime()
            fetch.outcome = result
            if (result is ToolResult.Success) fetch.data = result.value
        }
    }

    fun results(): Map<String, OpenUIValue> = buildMap {
        for ((id, entry) in this@QueryManager.entries) entry.result?.let { put(id, it) }
    }

    fun states(): Map<String, QueryState> = entries.mapValues { (id, entry) ->
        val fetch = entry.fetch
        val failure = fetch?.outcome as? ToolResult.Failure
        val error = entry.invalid ?: if (failure != null && !fetch.running) {
            toolDiagnostic(OpenUIErrorSource.Query, id, fetch.node.toolName, failure, availableNames)
        } else null
        QueryState(entry.status, entry.result ?: entry.defaults, error)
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
