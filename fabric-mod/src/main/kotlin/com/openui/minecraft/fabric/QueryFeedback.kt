package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.QueryStatus
import com.openui.minecraft.runtime.RenderFrame

internal data class QueryFeedback(val id: String, val message: String, val canRetry: Boolean = false) {
    fun retry(session: OpenUISession): Boolean = canRetry && session.retryQuery(id)
}

internal fun queryFeedback(frame: RenderFrame): List<QueryFeedback> = frame.queries.mapNotNull { (id, state) ->
    when (state.status) {
        QueryStatus.Loading -> QueryFeedback(id, "$id: Loading…")
        QueryStatus.Refetching -> QueryFeedback(id, "$id: Refreshing…")
        QueryStatus.Error -> QueryFeedback(id, "$id: ${state.error?.message ?: "Query failed"}", canRetry = true)
        else -> null
    }
}
