package com.openui.minecraft.conformance

import com.openui.lang.ActionStep
import com.openui.lang.OpenUIActionPlanValue
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIElement
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.ReactiveAssign
import com.openui.lang.get
import com.openui.minecraft.runtime.RuntimeLibrary
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.validateField
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class ProgramFixtures(private val library: RuntimeLibrary) {
    fun check(path: Path) {
        if (path.resolve("validation.json").exists()) {
            for ((index, test) in path.json("validation.json")["cases"].items().withIndex()) {
                val valid = validateField(requireNotNull(test["value"]), requireNotNull(test["rules"])) == null
                assertEquals(test["valid"]?.boolOrNull(), valid, "validation case $index")
            }
            return
        }
        val expected = path.json("expected.json").obj()
        if (path.resolve("chunks.json").exists()) {
            val chunks = path.json("chunks.json").items().map { it.text() }
            OpenUISession(library).use { session ->
                chunks.forEach(session::push)
                session.end()
                compare(path.name, expected, session, "streamed")
            }
            OpenUISession(library).use { session ->
                session.load(chunks.joinToString(""))
                compare(path.name, expected, session, "batch")
            }
        } else {
            OpenUISession(library).use { session ->
                session.load(path.resolve("input.oui").readText())
                val patch = path.resolve("patch.oui")
                if (patch.exists()) session.applyPatch(patch.readText())
                compare(path.name, expected, session, "batch")
            }
        }
    }

    private fun compare(id: String, expected: OpenUIObject, session: OpenUISession, mode: String) {
        val frame = session.frame
        val root = summarize(frame.root, session)
        assertEquals(expected["root"].jsonValue(), root, "$mode root")
        val errors = frame.errors.map(::errorFields)
        assertEquals(expected["errors"].items().size, errors.size, "$mode diagnostic count: $errors")
        assertClaims(expected["errors"].items(), errors, "$mode errors")
        expected["errorObjects"]?.let { assertClaims(it.items(), errors, "$mode errorObjects") }
        assertEquals(expected["unresolved"].items().map { it.text() }.toSet(), frame.unresolved.toSet(), "$mode unresolved")
        assertEquals(expected["orphans"].items().map { it.text() }.toSet(), frame.orphans.toSet(), "$mode orphans")
        assertEquals(expected["incomplete"]?.boolOrNull(), frame.incomplete, "$mode incomplete")
        expected["state"]?.let {
            assertEquals(it.jsonValue(), frame.stateDefaults.jsonValue(), "$mode defaults")
            if (expected["statements"] == null) {
                assertEquals(it.jsonValue(), frame.state.jsonValue(), "$mode initialized state")
            }
        }
        expected["statements"]?.let {
            val names = Regex("""^(\$?\w+)\s*=(?!=)""", RegexOption.MULTILINE)
                .findAll(session.source).map { match -> match.groupValues[1] }.toList()
            assertEquals(it.items().map { value -> value.text() }, names, "$mode statements")
        }
        if ("-roundtrip-" in id && frame.root != null) {
            val serialized = session.serializeTree()
            OpenUISession(library).use { copy ->
                copy.load(serialized)
                assertEquals(root, summarize(copy.frame.root, copy), "$mode roundtrip of $serialized")
            }
        }
    }

    private fun assertClaims(expected: List<OpenUIValue>, actual: List<Map<String, String?>>, label: String) {
        val pool = actual.toMutableList()
        for (entry in expected.map { it.obj() }.sortedByDescending { it.size }) {
            val index = pool.indexOfFirst { candidate -> entry.keys.all { candidate[it] == entry[it]?.stringOrNull() } }
            assertTrue(index >= 0, "$label missing $entry in $pool")
            pool.removeAt(index)
        }
    }

    private fun errorFields(error: OpenUIError): Map<String, String?> = mapOf(
        "source" to error.source.wire,
        "code" to error.code.wire,
        "statementId" to error.statementId,
        "path" to error.path?.takeIf(String::isNotEmpty),
        "component" to error.component,
    )

    private fun summarize(value: OpenUIValue?, session: OpenUISession): Any? = when (value) {
        is OpenUIElement -> mapOf(
            "type" to value.typeName,
            "props" to value.props.keys.associateWith { summarize(value.props[it], session) }.filterValues { it != null },
        )
        is OpenUIActionPlanValue -> mapOf("actions" to value.steps.map { summarizeStep(it, session) })
        is ReactiveAssign -> mapOf("\$binding" to value.target)
        is OpenUIObject -> value.keys.associateWith { summarize(value[it], session) }
        is OpenUIArray -> value.items.map { summarize(it, session) }
        else -> value.jsonValue()
    }

    private fun summarizeStep(step: ActionStep, session: OpenUISession): Map<String, Any?> {
        val (name, args) = when (step) {
            is ActionStep.ContinueConversation ->
                "ToAssistant" to (listOf(step.message) + listOfNotNull(summarize(step.context, session)))
            is ActionStep.OpenUrl -> "OpenUrl" to listOf(step.url)
            is ActionStep.Run -> "Run" to listOf(step.statementId)
            is ActionStep.SetState -> "Set" to listOf(step.target, summarize(session.evaluateSetValue(step), session))
            is ActionStep.Reset -> "Reset" to step.targets
            is ActionStep.Custom -> step.name to library.actionParameters(step.name).map { summarize(step.params[it], session) }
            is ActionStep.Unknown -> error("Unexpected action step: ${step.raw}")
        }
        return mapOf("action" to name, "args" to args)
    }
}
