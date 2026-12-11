package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.FieldSpec
import com.openui.minecraft.runtime.NodeIdentity
import com.openui.minecraft.runtime.OpenUISession
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue

class RetainedWidgetsTest {
    private class Widget(var text: String = "", var cursor: Int = 0)

    @Test
    fun pendingSiblingDoesNotReplaceEditedWidget() {
        val session = OpenUISession()
        val widgets = RetainedWidgets<NodeIdentity, Widget>()
        val spec = FieldSpec("Input")
        val added = mutableListOf<Widget>()
        val removed = mutableListOf<Widget>()
        session.push("\$name = \"\"\nroot = Stack([name, later])\nname = Input(\"name\", \"Name\", \"text\", {}, \$name)\n")

        fun reconcile(): List<Widget> {
            session.frame.tree!!.children.forEach { node ->
                widgets.use(node.identity, ::Widget) { widget ->
                    val value = session.fieldValue(node.identity, spec)?.stringOrNull().orEmpty()
                    if (widget.text != value) {
                        widget.text = value
                        widget.cursor = value.length
                    }
                }
            }
            return widgets.finish(added::add, removed::add)
        }

        val focused = reconcile().single()
        val id = session.frame.node("name")!!.identity
        assertTrue(session.mountField(id, spec))
        assertTrue(session.editField(id, spec, com.openui.lang.OpenUIValue.of("Steve")))
        focused.text = "Steve"
        focused.cursor = 2
        session.push("later = TextContent(\"Hello\")\n")

        val updated = reconcile()
        assertEquals(2, updated.size)
        assertSame(focused, updated.first())
        assertEquals("Steve", focused.text)
        assertEquals(2, focused.cursor)
        assertEquals(2, added.size)
        assertTrue(removed.isEmpty())

        session.end()
        session.applyPatch("root = Stack([later])")
        assertSame(updated[1], reconcile().single())
        assertEquals(listOf(focused), removed)
    }
}
