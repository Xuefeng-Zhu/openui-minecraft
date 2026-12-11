package com.openui.minecraft.runtime

import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIValue
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class ToolLifecycleTest {
    @Test
    fun dependentQueryWaitsThroughFailureAndStartsAfterRetry() {
        val lookup = CompletableFuture<OpenUIValue>()
        val retry = CompletableFuture<OpenUIValue>()
        val calls = mutableListOf<Pair<String, OpenUIValue>>()
        val provider = ToolProvider { name, args ->
            calls += name to args
            when (name) {
                "parent" -> if (calls.size == 1) lookup else retry
                else -> CompletableFuture.completedFuture(OpenUIValue.of("child"))
            }
        }
        OpenUISession(tools = provider).use { session ->
            session.load(
                """
                root = Stack([TextContent(detail)])
                detail = Query("child", {id: parent.id}, "waiting")
                parent = Query("parent", {}, {id: 0})
                """.trimIndent(),
            )
            assertEquals(listOf("parent"), calls.map { it.first })
            lookup.completeExceptionally(IllegalStateException("offline"))
            session.tick()
            assertEquals(QueryStatus.Waiting, session.frame.queries["detail"]?.status)
            assertTrue(session.retryQuery("parent"))
            retry.complete(OpenUIValue.from(mapOf("id" to 7)))
            session.tick()
            assertEquals("child" to OpenUIValue.from(mapOf("id" to 7)), calls.last())
            session.tick()
            assertEquals(QueryStatus.Success, session.frame.queries["detail"]?.status)
        }
    }

    @Test
    fun cyclesKeepDefaultsAndBlockDependentCalls() {
        val calls = mutableListOf<String>()
        OpenUISession(tools = ToolProvider { name, _ -> calls += name; null }).use { session ->
            session.load(
                """
                root = Stack([TextContent(a), TextContent(c)])
                a = Query("a", {b: b}, "A")
                b = Query("b", {a: a}, "B")
                c = Query("c", {a: a}, "C")
                """.trimIndent(),
            )
            assertTrue(calls.isEmpty())
            assertTrue(session.frame.errors.any { it.code == OpenUIErrorCode.QueryCycle })
            assertEquals(QueryState(QueryStatus.Waiting, OpenUIValue.of("C")), session.frame.queries["c"])
        }
    }

    @Test
    fun mutationRunsOnceAndPlanContinuesWithResult() {
        val result = CompletableFuture<OpenUIValue>()
        val events = mutableListOf<ActionEvent>()
        var calls = 0
        OpenUISession(tools = ToolProvider { _, _ -> calls++; result }, onAction = events::add).use { session ->
            session.load(
                """
                root = Stack([go])
                go = Button("Go", Action([@Run(save), @Set(${'$'}outcome, save.data.id), @ToAssistant("Done")]))
                save = Mutation("save", {})
                """.trimIndent(),
            )
            val button = assertNotNull(session.frame.node("go"))
            val first = session.press(button.identity, "Go").toCompletableFuture()
            assertFalse(first.isDone)
            assertFalse(session.press(button.identity, "Go").toCompletableFuture().join())
            assertEquals(1, calls)
            assertTrue(events.isEmpty())
            result.complete(OpenUIValue.from(mapOf("id" to 7)))
            session.tick()
            assertTrue(first.join())
            assertEquals(7.0, events.single().formState["\$outcome"]?.numberOrNull())
        }
    }

    @Test
    fun replacingProgramDiscardsLateMutationContinuations() {
        val result = CompletableFuture<OpenUIValue>()
        val events = mutableListOf<ActionEvent>()
        OpenUISession(tools = ToolProvider { _, _ -> result }, onAction = events::add).use { session ->
            session.load(
                """
                root = Stack([go])
                go = Button("Go", Action([@Run(save), @ToAssistant("Done")]))
                save = Mutation("save", {})
                """.trimIndent(),
            )
            val button = assertNotNull(session.frame.node("go"))
            val old = session.press(button.identity, "Go").toCompletableFuture()
            session.load("root = Stack([])")
            assertFalse(old.join())
            result.complete(OpenUIValue.NULL)
            session.tick()
            assertTrue(events.isEmpty())
        }
    }
}
