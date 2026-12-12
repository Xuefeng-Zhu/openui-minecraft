package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.OpenUISession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class StackChildrenTest {
    @Test
    fun stackRendersLiteralsAndComponentsInOrderWhileSkippingHolesAndObjects() {
        OpenUISession().use { session ->
            val frame = session.load("""root = Stack(["A", null, [42, missing, true], item, {label: "hidden"}])
                |item = TextContent("B")
            """.trimMargin())
            val children = stackChildren(checkNotNull(frame.tree))
            assertEquals(listOf(StackChild.Text("A"), StackChild.Text("42"), StackChild.Text("true")), children.take(3))
            assertSame(frame.node("item"), (children.last() as StackChild.Component).node)
            assertEquals(4, children.size)
        }
    }
}
