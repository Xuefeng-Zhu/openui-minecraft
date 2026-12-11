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
    fun identicalQueriesShareFetchAndCoalesceRetries() {
        val calls = mutableListOf<CompletableFuture<OpenUIValue>>()
        OpenUISession(tools = ToolProvider { _, _ ->
            CompletableFuture<OpenUIValue>().also(calls::add)
        }).use { session ->
            session.load(
                """
                root = Stack([TextContent(a), TextContent(b)])
                a = Query("read", {x: 1, y: 2}, "A")
                b = Query("read", {y: 2, x: 1}, "B")
                """.trimIndent(),
            )
            assertEquals(1, calls.size)
            assertEquals("A", session.frame.queries.getValue("a").data.stringOrNull())
            assertEquals("B", session.frame.queries.getValue("b").data.stringOrNull())
            repeat(3) { assertTrue(session.retryQuery(if (it == 0) "a" else "b")) }
            assertEquals(1, calls.size)
            calls[0].complete(OpenUIValue.of("first"))
            session.tick()
            assertEquals(2, calls.size)
            assertTrue(session.frame.queries.values.all { it.status == QueryStatus.Refetching })
            calls[1].completeExceptionally(IllegalStateException("offline"))
            session.tick()
            assertEquals(listOf("a", "b"), session.frame.queries.values.map { it.error?.statementId })
            assertTrue(session.retryQuery("b"))
            calls[2].complete(OpenUIValue.of("last"))
            session.tick()
            assertEquals(3, calls.size)
            assertTrue(session.frame.queries.values.all { it == QueryState(QueryStatus.Success, OpenUIValue.of("last")) })
        }
    }

    @Test
    fun changingOneSharedQueryKeepsTheOtherAndRejectsTheStaleResult() {
        val calls = mutableListOf<CompletableFuture<OpenUIValue>>()
        OpenUISession(tools = ToolProvider { _, _ ->
            CompletableFuture<OpenUIValue>().also(calls::add)
        }).use { session ->
            session.load(
                """
                root = Stack([TextContent(a), TextContent(b)])
                a = Query("read", {id: 1}, "A")
                b = Query("read", {id: 1}, "B")
                """.trimIndent(),
            )
            session.applyPatch("""a = Query("read", {id: 2}, "A")""")
            assertEquals(2, calls.size)
            calls[1].complete(OpenUIValue.of("new"))
            calls[0].complete(OpenUIValue.of("old"))
            session.tick()
            assertEquals("new", session.frame.queries.getValue("a").data.stringOrNull())
            assertEquals("old", session.frame.queries.getValue("b").data.stringOrNull())
        }
    }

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
    fun labelPatchPreservesPendingPlanAndSuccessfulMutation() {
        val result = CompletableFuture<OpenUIValue>()
        val events = mutableListOf<ActionEvent>()
        OpenUISession(tools = ToolProvider { _, _ -> result }, onAction = events::add).use { session ->
            session.load(saveProgram)
            val button = assertNotNull(session.frame.node("go"))
            val plan = session.press(button.identity, "Save").toCompletableFuture()
            session.applyPatch("""go = Button("Save now", plan)""")
            assertFalse(plan.isDone)
            assertEquals("loading", session.frame.node("status")?.element?.props?.get("text")?.stringOrNull())
            result.complete(OpenUIValue.of("saved"))
            session.tick()
            assertTrue(plan.join())
            assertEquals("Done", events.single().humanFriendlyMessage)
            session.applyPatch("""go = Button("Save again", plan)""")
            assertEquals("success", session.frame.node("status")?.element?.props?.get("text")?.stringOrNull())
        }
    }

    @Test
    fun replacingOrDeletingMutationStopsItsPendingPlan() {
        for (patch in listOf("""save = Mutation("replacement", {})""", "save = null")) {
            val result = CompletableFuture<OpenUIValue>()
            val events = mutableListOf<ActionEvent>()
            OpenUISession(tools = ToolProvider { _, _ -> result }, onAction = events::add).use { session ->
                session.load(saveProgram)
                val button = assertNotNull(session.frame.node("go"))
                val plan = session.press(button.identity, "Save").toCompletableFuture()
                session.applyPatch(patch)
                assertTrue(plan.isDone)
                assertFalse(plan.join())
                result.complete(OpenUIValue.of("stale"))
                session.tick()
                val status = session.frame.node("status")?.element?.props?.get("text")?.stringOrNull()
                assertTrue(status.isNullOrEmpty() || status == "idle")
                assertTrue(events.isEmpty())
            }
        }
    }

    private val saveProgram = """
        root = Stack([go, status])
        go = Button("Save", plan)
        plan = Action([@Run(save), @ToAssistant("Done")])
        save = Mutation("save", {})
        status = TextContent(save.status)
    """.trimIndent()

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
