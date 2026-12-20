package com.openui.minecraft.runtime

import com.openui.lang.OpenUIActionPlanValue
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.get
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class SessionTest {
    private val library = RuntimeLibrary.default()

    @Test
    fun nativeButtonsGateStreamingAndValidateSubmissionsRegardlessOfStyle() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(onAction = events::add).use { session ->
            session.push(
                """
                root = Form("contact", Buttons([cancel, reset, submit, send, write]), [FormControl("Name", name)])
                name = Input("name", "", "text", {required: true})
                cancel = Button("Cancel", Action([@ToAssistant("Cancel")]), "secondary")
                reset = Button("Reset", Action([@Reset(${'$'}draft)]))
                send = Button("Send", @ToAssistant("save"), "secondary")
                write = Button("Save", @Run(save), "secondary")
                save = Mutation("save", {})
                submit = Button("Submit", Action([@ToAssistant("Submit")]))
                ${'$'}draft = "original"
                """.trimIndent(),
            )
            fun press(id: String) = session.press(assertNotNull(session.frame.node(id)).identity, id)
                .toCompletableFuture().join()

            assertFalse(press("cancel"))
            assertTrue(events.isEmpty())
            session.end()
            val field = assertNotNull(session.frame.node("name")).identity
            assertTrue(session.mountField(field, FieldSpec("Input")))
            session.setState("\$draft", OpenUIValue.of("edited"))
            assertTrue(press("cancel"))
            assertTrue(press("reset"))
            assertEquals("original", session.frame.state["\$draft"]?.stringOrNull())
            assertFalse(press("submit"))
            assertFalse(press("send"))
            val write = assertNotNull(session.frame.node("write")).identity
            val result = session.press(write, "Save").toCompletableFuture()
            assertTrue(result.isDone)
            assertFalse(result.join())
            assertEquals(listOf("Cancel"), events.map { it.humanFriendlyMessage })
        }
    }

    @Test
    fun partialStringsAndCallsRevealForwardRefsWithoutReplacingNodes() {
        OpenUISession(library).use { session ->
            session.push("root = Stack([heading, later])\nheading = TextContent(\"Hel")
            val root = assertNotNull(session.frame.node("root"))
            val heading = assertNotNull(session.frame.node("heading"))
            assertEquals("Hel", heading.element.props["text"]?.stringOrNull())
            assertEquals(1, (root.element.props["children"] as OpenUIArray).size)
            assertNull(session.frame.node("later"))

            session.push("lo\")\nlater = TextContent(\"World")
            assertSame(root.identity, session.frame.node("root")?.identity)
            assertSame(heading.identity, session.frame.node("heading")?.identity)
            val later = assertNotNull(session.frame.node("later"))
            assertEquals("Hello", session.frame.node("heading")?.element?.props?.get("text")?.stringOrNull())
            session.push("\")")
            session.end()
            assertSame(later.identity, session.frame.node("later")?.identity)
        }
    }

    @Test
    fun plainActionListIsPreservedWithoutDispatchingItsSteps() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(library, onAction = events::add).use { session ->
            session.push("\$saved = false\nroot = Stack([save])\nsave = Button(\"Save\", [@Set(\$saved, true), @ToAss")
            session.push("istant(\"Saved\")])")
            session.end()

            val save = assertNotNull(session.frame.node("save"))
            val actions = assertIs<OpenUIArray>(save.element.props["action"])
            assertEquals(listOf(1, 1), actions.items.map { assertIs<OpenUIActionPlanValue>(it).steps.size })
            assertTrue(session.frame.errors.isEmpty())
            assertFalse(session.press(save.identity, "Save").toCompletableFuture().join())
            assertEquals(OpenUIValue.of(false), session.frame.state["\$saved"])
            assertTrue(events.isEmpty())
        }
    }

    @Test
    fun partialDefaultsUpdateUnlessTheUserWroteTheState() {
        val prefix = "root = Stack([TextContent(\$note)])\n\$note = \"par"
        val tail = "tial\""
        OpenUISession(library).use { session ->
            session.push(prefix)
            assertEquals(OpenUIValue.of("par"), session.frame.state["\$note"])
            session.push(tail)
            session.end()
            assertEquals(OpenUIValue.of("partial"), session.frame.state["\$note"])
        }
        OpenUISession(library).use { session ->
            session.push(prefix)
            session.setState("\$note", OpenUIValue.of("typed"))
            session.push(tail)
            session.end()
            assertEquals(OpenUIValue.of("typed"), session.frame.state["\$note"])
            assertEquals(OpenUIValue.of("partial"), session.frame.stateDefaults["\$note"])
        }
    }

    @Test
    fun markerChunksKeepOnlyTheLastContentSection() {
        OpenUISession(library).use { session ->
            session.push("]]")
            session.push(">openui:content?library=default\nroot = Stack([old])\nold = TextContent(\"old")
            assertNotNull(session.frame.node("old"))
            session.push("]]>openui:content")
            assertNotNull(session.frame.node("old"))
            session.push("\nroot = Stack([fresh])\nfresh = TextContent(\"new\")\n]]>openui:context\nold = TextContent(\"hidden\")\n")
            session.push("]]>openui:end")
            session.end()
            assertNull(session.frame.node("old"))
            assertNotNull(session.frame.node("fresh"))
            assertTrue(session.frame.orphans.isEmpty())
        }
    }

    @Test
    fun patchKeepsUserStateAndExistingIdentity() {
        OpenUISession(library).use { session ->
            session.load("\$note = \"before\"\nroot = Stack([title])\ntitle = TextContent(\$note)")
            val title = assertNotNull(session.frame.node("title"))
            session.setState("\$note", OpenUIValue.of("typed"))
            session.applyPatch("\$note = \"new default\"\ntitle = TextContent(\$note + \"!\")")
            assertEquals(OpenUIValue.of("typed!"), session.frame.node("title")?.element?.props?.get("text"))
            assertSame(title.identity, session.frame.node("title")?.identity)
        }
    }

    @Test
    fun queryErrorsKeepDefaultsAndRetryClearsDiagnostics() {
        val calls = mutableListOf<CompletableFuture<OpenUIValue>>()
        val errors = mutableListOf<List<OpenUIErrorCode>>()
        OpenUISession(
            library,
            tools = ToolProvider { _, _ -> CompletableFuture<OpenUIValue>().also(calls::add) },
            onErrors = { errors += it.map { diagnostic -> diagnostic.code } },
        ).use { session ->
            session.push("root = Stack([TextContent(data.value)])\ndata = Query(\"one\", {}, {value: \"default\"})")
            assertTrue(calls.isEmpty())
            session.end()
            assertEquals(QueryStatus.Loading, session.frame.queries["data"]?.status)
            calls.single().completeExceptionally(IllegalStateException("offline"))
            session.tick()
            assertEquals(QueryStatus.Error, session.frame.queries["data"]?.status)
            assertEquals(OpenUIValue.of("default"), session.frame.queries["data"]?.data?.get("value"))
            assertEquals(listOf(OpenUIErrorCode.ToolError), errors.single())
            session.tick()
            assertEquals(1, calls.size)
            assertTrue(session.retryQuery("data"))
            calls.last().complete(OpenUIObject.of("value" to OpenUIValue.of("ready")))
            session.tick()
            assertEquals(QueryStatus.Success, session.frame.queries["data"]?.status)
            assertEquals(OpenUIValue.of("ready"), session.frame.queries["data"]?.data?.get("value"))
            assertTrue(errors.last().isEmpty())
        }
    }

    @Test
    fun staleQueryResultsCannotReplaceCurrentResults() {
        val calls = mutableListOf<CompletableFuture<OpenUIValue>>()
        OpenUISession(library, tools = ToolProvider { _, _ -> CompletableFuture<OpenUIValue>().also(calls::add) }).use { session ->
            session.load("\$filter = \"old\"\nroot = Stack([TextContent(data.value)])\ndata = Query(\"get\", {filter: \$filter}, {})")
            session.setState("\$filter", OpenUIValue.of("new"))
            assertEquals(2, calls.size)
            val fresh = OpenUIValue.from(mapOf("value" to "new"))
            calls[1].complete(fresh)
            calls[0].complete(OpenUIValue.from(mapOf("value" to "old")))
            session.tick()
            assertEquals(fresh, session.frame.queries["data"]?.data)
        }
    }

    @Test
    fun untouchedRequiredFieldBlocksSubmitUntilFilled() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(library, onAction = events::add).use { session ->
            session.load(
                """
                root = Stack([contact])
                contact = Form("contact", Buttons([send]), [FormControl("Name", name)])
                name = Input("name", null, null, {required: true})
                send = Button("Send")
                """.trimIndent(),
            )
            val name = assertNotNull(session.frame.node("name")).identity
            val send = assertNotNull(session.frame.node("send")).identity
            val field = FieldSpec("input")
            session.mountField(name, field)
            assertFalse(session.press(send, "Send").toCompletableFuture().join())
            assertNotNull(session.frame.fieldErrors[name])
            session.editField(name, field, OpenUIValue.of("Steve"))
            assertTrue(session.press(send, "Send").toCompletableFuture().join())
            assertEquals("contact", events.single().formName)
            assertEquals(OpenUIValue.of("Steve"), events.single().formState["contact"]?.get("name")?.get("value"))
            assertNull(session.frame.fieldErrors[name])
        }
    }

    @Test
    fun reusedReferenceStreamedIntoEarlierFormKeepsLaterFormWidget() {
        fun editors(session: OpenUISession): Map<String?, RenderNode> {
            val out = LinkedHashMap<String?, RenderNode>()
            fun walk(node: RenderNode) {
                if (node.identity.statementId == "editor") out[node.formName] = node
                node.children.forEach(::walk)
            }
            session.frame.tree?.let(::walk)
            return out
        }
        OpenUISession(library).use { session ->
            session.push(
                """
                root = Stack([first, second])
                second = Form("B", Buttons([]), [FormControl("Wood", editor)])
                editor = Input("wood", "")
                
                """.trimIndent() + "\n",
            )
            val spec = FieldSpec("Input")
            val inB = assertNotNull(editors(session)["B"]).identity
            assertTrue(session.editField(inB, spec, OpenUIValue.of("Oak")))
            session.push("first = Form(\"A\", Buttons([]), [FormControl(\"Wood\", editor)])\n")
            val after = editors(session)
            assertEquals(setOf("A", "B"), after.keys)
            assertSame(inB, after.getValue("B").identity)
            assertEquals("B", session.frame.node(inB)?.formName)
            assertTrue(session.editField(inB, spec, OpenUIValue.of("OakX")))
            session.end()
            val a = assertNotNull(editors(session)["A"]).identity
            assertTrue(session.mountField(a, spec))
            assertEquals(OpenUIValue.of("OakX"), session.fieldValue(inB, spec))
            assertTrue(session.fieldValue(a, spec)?.stringOrNull().isNullOrEmpty())
        }
    }

    @Test
    fun boundPageLevelFieldIsSentWithItsNameAndType() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(library, onAction = events::add).use { session ->
            session.load(
                """
                ${'$'}v = ""
                root = Stack([name, send, preset])
                name = Input("name", "Name", "text", {}, ${'$'}v)
                send = Button("Send")
                preset = Button("Preset", Action([@Set(${'$'}v, "Alex"), @ToAssistant("Preset")]))
                """.trimIndent(),
            )
            val name = assertNotNull(session.frame.node("name")).identity
            val spec = FieldSpec("Input")
            assertTrue(session.mountField(name, spec))
            assertTrue(session.editField(name, spec, OpenUIValue.of("Steve")))
            assertTrue(session.press(assertNotNull(session.frame.node("send")).identity, "Send").toCompletableFuture().join())
            val typed = events.last().formState
            assertEquals(OpenUIValue.of("Steve"), typed["\$v"])
            assertEquals(OpenUIValue.of("Steve"), typed["name"]?.get("value"))
            assertEquals(OpenUIValue.of("Input"), typed["name"]?.get("componentType"))

            assertTrue(session.press(assertNotNull(session.frame.node("preset")).identity, "Preset").toCompletableFuture().join())
            val set = events.last().formState
            assertEquals(OpenUIValue.of("Alex"), set["\$v"])
            assertEquals(OpenUIValue.of("Alex"), set["name"]?.get("value"))
        }
    }

    @Test
    fun hostSuppliedCancelRuleSkipsValidation() {
        val events = mutableListOf<ActionEvent>()
        val annuler: (RenderNode) -> Boolean = { it.element.props["label"]?.stringOrNull() == "Annuler" }
        OpenUISession(library, onAction = events::add, isCancel = annuler).use { session ->
            session.load(
                """
                root = Form("contact", Buttons([annuler, cancel]), [FormControl("Nom", name)])
                name = Input("name", "", "text", {required: true})
                annuler = Button("Annuler", @ToAssistant("Formulaire annulé"), "secondary")
                cancel = Button("Cancel", @ToAssistant("Cancel"), "secondary")
                """.trimIndent(),
            )
            assertTrue(session.mountField(assertNotNull(session.frame.node("name")).identity, FieldSpec("Input")))
            fun press(id: String) = session.press(assertNotNull(session.frame.node(id)).identity, id)
                .toCompletableFuture().join()
            assertTrue(press("annuler"))
            assertFalse(press("cancel"))
            assertEquals(listOf("Formulaire annulé"), events.map { it.humanFriendlyMessage })
        }
    }
}
