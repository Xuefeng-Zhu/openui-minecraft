package com.openui.minecraft.conformance

import com.openui.lang.OpenUIValue
import com.openui.lang.get
import com.openui.minecraft.runtime.ActionEvent
import com.openui.minecraft.runtime.FieldSpec
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.RenderNode
import com.openui.minecraft.runtime.RuntimeLibrary
import com.openui.minecraft.runtime.ToolProvider
import java.nio.file.Path
import java.util.concurrent.CompletableFuture.completedFuture
import kotlin.io.path.readText
import kotlin.test.assertEquals

internal class InteractionFixtures(private val library: RuntimeLibrary) {
    fun check(path: Path) {
        val fixture = path.json("interactions.json")
        val steps = fixture["interactions"].items()
        val expected = fixture["expected"].obj()
        val tools = mutableMapOf<String, OpenUIValue>()
        val calls = mutableListOf<Map<String, Any?>>()
        val events = mutableListOf<ActionEvent>()
        val provider = ToolProvider { name, args ->
            tools[name]?.let { result ->
                val call = mapOf("tool" to name, "args" to args.jsonValue())
                if (calls.lastOrNull() != call) calls += call
                completedFuture(result)
            }
        }
        OpenUISession(library, tools = provider, onAction = events::add).use { session ->
            val setup = steps.takeWhile { it["tool"] != null }
            setup.forEach { tools[it["tool"].text()] = requireNotNull(it["result"]) }
            session.load(path.resolve("input.oui").readText())
            session.tick()
            mountInputs(session, session.frame.tree)
            for (step in steps.drop(setup.size)) {
                when {
                    step["tool"] != null -> tools[step["tool"].text()] = requireNotNull(step["result"])
                    step["type"] != null -> {
                        val (id, value) = step["type"].items()
                        val node = session.frame.node(id.text()) ?: error("Input $id is not mounted")
                        assertEquals("Input", node.element.typeName)
                        session.editField(node.identity, FieldSpec("input"), value)
                    }
                    step["click"] != null -> {
                        val id = step["click"].text()
                        val node = session.frame.node(id) ?: error("Button $id is not mounted")
                        assertEquals("Button", node.element.typeName)
                        session.press(node.identity, node.element.props["label"].text())
                    }
                    else -> error("Unknown interaction: $step")
                }
                session.tick()
                mountInputs(session, session.frame.tree)
            }
            val expectedEvents = expected["events"].items()
            assertEquals(expectedEvents.size, events.size, "event count: $events")
            for ((want, got) in expectedEvents.zip(events)) {
                val fields = mapOf(
                    "type" to got.type,
                    "humanFriendlyMessage" to got.humanFriendlyMessage,
                    "params" to got.params.jsonValue(),
                    "formName" to got.formName,
                    "formState" to got.formState.jsonValue(),
                )
                for (name in want.obj().keys) assertEquals(want[name].jsonValue(), fields[name], "event $name")
            }
            expected["state"]?.obj()?.let { want ->
                for (key in want.keys) assertEquals(want[key].jsonValue(), session.frame.state[key].jsonValue(), "state $key")
            }
            expected["toolCalls"]?.let { assertEquals(it.jsonValue(), calls, "tool calls") }
        }
    }

    private fun mountInputs(session: OpenUISession, node: RenderNode?) {
        if (node == null) return
        if (node.element.typeName == "Input") session.mountField(node.identity, FieldSpec("input"))
        node.children.forEach { mountInputs(session, it) }
    }
}
