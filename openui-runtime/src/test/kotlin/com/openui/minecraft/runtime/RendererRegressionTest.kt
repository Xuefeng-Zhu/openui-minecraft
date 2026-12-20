package com.openui.minecraft.runtime

import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.get
import com.openui.lang.mergeStatements
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class RendererRegressionTest {
    private fun RenderFrame.text() = root?.props?.get("text")?.stringOrNull()

    @Test
    fun incompleteBindingCannotReceiveAnEdit() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(onAction = events::add).use { session ->
            session.push("root = Stack([field,send])\nsend = Button(\"Send\")\n\$name = \"default\"\n" +
                "field = Input(\"name\",\"Name\",\"text\",null,\$na")
            val id = assertNotNull(session.frame.node("field")).identity
            val spec = FieldSpec("input")
            val ada = OpenUIValue.of("Ada")
            assertFalse(session.mountField(id, spec))
            assertFalse(session.editField(id, spec, ada))
            session.push("me)\nlater = TextContent(\"hel")
            assertSame(id, session.frame.node("field")?.identity)
            assertTrue(session.mountField(id, spec))
            assertTrue(session.editField(id, spec, ada))
            session.push("lo\")")
            val send = assertNotNull(session.end().node("send"))
            assertTrue(session.press(send.identity, "Send").toCompletableFuture().join())
            assertEquals(
                OpenUIObject.of("\$name" to ada, "name" to OpenUIObject.of("value" to ada, "componentType" to OpenUIValue.of("input"))),
                events.single().formState,
            )
        }
    }

    @Test
    fun inlineFieldsBecomeEditableIndividually() {
        OpenUISession().use { session ->
            val fields = assertNotNull(session.push("root = Stack([Input(\"ready\"), Input(\"par").tree).children
            val spec = FieldSpec("input")
            assertTrue(session.mountField(fields.first().identity, spec))
            assertFalse(session.mountField(fields.last().identity, spec))
        }
    }

    @Test
    fun replacingSourceDropsOnlyPreviewDefaults() {
        val outside = "\$draft = \"outside\"\n"
        val root = "root = Button(\"Send\")"
        val saved = OpenUIObject.of("\$saved" to OpenUIValue.of("kept"))
        for (replacement in listOf("```openui\n$root\n```", "]]>openui:content\n$root\n]]>openui:end")) {
            val events = mutableListOf<ActionEvent>()
            OpenUISession(persistedState = saved, onAction = events::add).use { session ->
                fun send(frame: RenderFrame) {
                    assertTrue(session.press(assertNotNull(frame.tree).identity, "Send").toCompletableFuture().join())
                }
                session.push(outside)
                session.push(replacement)
                send(session.end())
                send(session.load(outside + replacement))
                assertEquals(listOf(saved, saved), events.map { it.formState })
            }
        }
    }

    @Test
    fun toolsAndTheirInputsSurviveLayoutEdits() {
        val calls = mutableListOf<OpenUIValue>()
        OpenUISession(tools = ToolProvider { _, args ->
            calls.add(args)
            CompletableFuture.completedFuture(OpenUIValue.of("ok"))
        }).use { session ->
            session.load("""
                root = TextContent("old")
                n = 8
                q = Query("read", {n:n}, {})
                m = Mutation("write", {n:n})
                stray = 42
            """.trimIndent())
            session.tick()
            val frame = session.applyPatch("""root = TextContent("new")""")
            assertEquals(QueryStatus.Success, frame.queries["q"]?.status)
            assertFalse("stray" in session.source)
            val button = assertNotNull(session.applyPatch("""root = Button("Run", @Run(m))""").tree)
            val run = session.press(button.identity, "Run")
            session.tick()
            assertTrue(run.toCompletableFuture().getNow(false))
            assertEquals(listOf(8.0, 8.0), calls.map { it["n"]?.numberOrNull() })
        }
    }

    @Test
    fun patchesUseOnlyPreparedStatementsEvenOnAnEmptyBase() {
        val base = "picked = TextContent(\"stray\")\n```openui\nroot = Stack([picked]) # (\n```"
        assertEquals("root = Stack([picked])", mergeStatements(base, "root = Stack([picked]) // ("))
        assertEquals("root = 2", mergeStatements("", "root = 1\nroot = 2\ngone = null"))
    }

    @Test
    fun computedArraysOmitMissingRefsButCountExplicitNulls() {
        OpenUISession().use { session ->
            val prefix = "root = TextContent(\"n=\" + @Count([a,b]) + \"/\" + @Count([null,b]))\na = TextContent(\"A\")"
            assertEquals("n=1/1", session.push(prefix).text())
            assertEquals("n=2/2", session.push("\nb = TextContent(\"B\")").text())
            assertEquals("n=2/2", session.end().text())
            assertEquals("hidden", session.load("root = TextContent(a.typeName == null ? \"hidden\" : \"leaked\")\na = TextContent(\"a\")").text())
        }
    }

    @Test
    fun multilineFalseBranchSurvivesEverySplitAndPatch() {
        val source = "root = false ? TextContent(\"yes\") :\n  TextContent(\"no\")\nother = 1"
        OpenUISession().use { session ->
            assertEquals("no", session.load(source).text())
            for (i in 1 until source.length) {
                session.push(source.take(i))
                assertEquals("no", session.push(source.drop(i)).text(), "split $i")
                assertEquals("no", session.end().text())
            }
            session.load("root = Stack([heading])\nheading = TextContent(\"old\")")
            val patched = session.applyPatch(source.replaceFirst("root", "heading"))
            assertEquals("no", patched.tree?.children?.single()?.element?.props?.get("text")?.stringOrNull())
        }
    }

    @Test
    fun nestedEachShadowsOnlyTheTemplate() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(onAction = events::add).use { session ->
            val frame = session.load("""root = TextContent("" + @Each([1,2],"x",@Each([8,9],"x",x)))""")
            assertEquals("8,9,8,9", frame.text())
            val buttons = session.load("""
                root = Stack(@Each([[8,9],[10]], "x", Stack(@Each(x, "x", Button("Pick", @ToAssistant("pick", {n:x}))))))
            """.trimIndent())
            for (group in assertNotNull(buttons.tree).children) {
                for (button in group.children) assertTrue(session.press(button.identity, "Pick").toCompletableFuture().join())
            }
            assertEquals(listOf(8.0, 9.0, 10.0), events.map { it.params["context"]?.get("n")?.numberOrNull() })
        }
    }

    @Test
    fun absentProviderReportsMissingToolAndNewProgramsResetErrors() {
        val reports = mutableListOf<List<OpenUIErrorCode>>()
        OpenUISession(onErrors = { errors -> reports.add(errors.map { it.code }) }).use { session ->
            val source = "root = TextContent(q)\nq = Query(\"unknown\", {}, \"fallback\")"
            repeat(2) {
                session.load(source)
                assertEquals("fallback", session.tick().text())
                assertEquals(QueryStatus.Error, session.frame.queries["q"]?.status)
            }
            assertEquals(listOf(listOf(OpenUIErrorCode.ToolNotFound), emptyList(), listOf(OpenUIErrorCode.ToolNotFound)), reports)
            session.load("root = Mystery()")
            session.load("root = Mystery()")
            assertTrue(reports[reports.lastIndex - 1].isEmpty())
            assertTrue(OpenUIErrorCode.UnknownComponent in reports.last())
        }
    }
}
