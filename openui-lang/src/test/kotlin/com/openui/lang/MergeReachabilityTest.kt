package com.openui.lang

import kotlin.test.Test
import kotlin.test.assertEquals

class MergeReachabilityTest {
    @Test
    fun stateDefaultKeepsItsInputsWhenOnlyTheRootIsPatched() {
        val merged = mergeStatements("root = Stack([])\nn = 9\n\$x = n\ndead = Stack([])\n", "root = Stack([])\n")
        assertEquals(listOf("root", "n", "\$x"), merged.lines().map { it.substringBefore(" =") })
        val library = Library.fromJson(javaClass.getResource("/stack-input-library.json")!!.readText())
        val store = Store().apply { initialize(library.parse(merged).stateDeclarations, OpenUIObject.Empty) }
        assertEquals(9.0, store.snapshot["\$x"]?.numberOrNull())
    }
}
