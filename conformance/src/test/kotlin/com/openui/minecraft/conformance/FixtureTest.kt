package com.openui.minecraft.conformance

import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIFunctionImpl
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.RuntimeLibrary
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.TestInstance
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
internal class FixtureTest {
    private val root = Path.of(requireNotNull(javaClass.getResource("/1.0/library.json")).toURI()).parent
    private val fixtures = root.directories().flatMap { it.directories() }
    private val library = RuntimeLibrary.fromJson(
        root.resolve("library.json").readText(),
        mapOf("Upper" to OpenUIFunctionImpl { OpenUIValue.of(it["text"]?.stringOrNull().orEmpty().uppercase()) }),
    )
    private val programs = ProgramFixtures(library)
    private val interactions = InteractionFixtures(library)
    private val levelTwo = fixtures.filter { it.resolve("interactions.json").exists() }
    private val passed = IntArray(2)

    @TestFactory
    fun level1(): List<DynamicTest> = cases(fixtures, 0, programs::check)

    @TestFactory
    fun level2(): List<DynamicTest> = cases(levelTwo, 1, interactions::check)

    @AfterAll
    fun report() {
        println("OpenUI 1.0 L1: ${passed[0]}/${fixtures.size} passed, ${fixtures.size - passed[0]} failed")
        println("OpenUI 1.0 L2: ${passed[1]}/${levelTwo.size} passed, ${levelTwo.size - passed[1]} failed")
    }

    private fun cases(paths: List<Path>, level: Int, check: (Path) -> Unit): List<DynamicTest> {
        check(paths.isNotEmpty()) { "Missing level ${level + 1} fixtures" }
        return paths.map { path ->
            DynamicTest.dynamicTest("${path.parent.name}/${path.name}") {
                check(path)
                passed[level]++
            }
        }
    }
}

private fun Path.directories(): List<Path> = Files.list(this).use { entries ->
    entries.filter { it.isDirectory() }.sorted().toList()
}

internal fun Path.json(name: String): OpenUIValue = OpenUIValue.fromJson(resolve(name).readText())

internal fun OpenUIValue?.obj(): OpenUIObject = this as OpenUIObject

internal fun OpenUIValue?.items(): List<OpenUIValue> = (this as OpenUIArray).items

internal fun OpenUIValue?.text(): String = requireNotNull(this?.stringOrNull())

// JSON objects compare by key, while LibrarySpec values preserve positional order.
internal fun OpenUIValue?.jsonValue(): Any? = when (this) {
    null, is OpenUIValue.Null -> null
    is OpenUIValue.Str -> value
    is OpenUIValue.Num -> if (value == 0.0) 0.0 else value.takeIf(Double::isFinite)
    is OpenUIValue.Bool -> value
    is OpenUIArray -> items.map { it.jsonValue() }
    is OpenUIObject -> keys.associateWith { get(it).jsonValue() }
    else -> OpenUIValue.fromJson(toJson()).jsonValue()
}
