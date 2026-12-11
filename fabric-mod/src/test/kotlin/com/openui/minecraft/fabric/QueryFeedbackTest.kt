package com.openui.minecraft.fabric

import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.ToolProvider
import java.util.concurrent.CompletableFuture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueryFeedbackTest {
    @Test
    fun failedQueryKeepsDefaultsAndRetryRepaints() {
        val calls = mutableListOf<CompletableFuture<OpenUIValue>>()
        OpenUISession(tools = ToolProvider { _, _ ->
            CompletableFuture<OpenUIValue>().also(calls::add)
        }).use { session ->
            session.load(
                """
                root = Stack([TextContent(stock)])
                stock = Query("stock", {}, "Unknown")
                """.trimIndent(),
            )
            assertEquals("stock: Loading…", queryFeedback(session.frame).single().message)
            assertFalse(queryFeedback(session.frame).single().canRetry)
            calls[0].completeExceptionally(IllegalStateException("Warehouse unavailable"))
            session.tick()
            assertEquals("Unknown", session.frame.tree?.children?.single()?.element?.props?.get("text")?.stringOrNull())

            val error = queryFeedback(session.frame).single()
            assertEquals("stock: Warehouse unavailable", error.message)
            assertTrue(error.canRetry)
            assertTrue(error.retry(session))
            assertEquals("stock: Loading…", queryFeedback(session.frame).single().message)
            calls[1].complete(OpenUIValue.of("24 crates"))
            session.tick()
            assertTrue(queryFeedback(session.frame).isEmpty())
            assertEquals("24 crates", session.frame.tree?.children?.single()?.element?.props?.get("text")?.stringOrNull())
        }
    }
}
