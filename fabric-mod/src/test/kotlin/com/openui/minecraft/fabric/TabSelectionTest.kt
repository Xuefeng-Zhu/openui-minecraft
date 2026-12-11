package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.OpenUISession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TabSelectionTest {
    @Test
    fun keyboardSelectionWrapsAndSurvivesLabelPatches() {
        OpenUISession().use { session ->
            session.load(
                """
                root = Stack([tabs])
                tabs = Tabs([one, two])
                one = TabItem("one", "One", [TextContent("First body")])
                two = TabItem("two", "Two", [TextContent("Second body")])
                """.trimIndent(),
            )
            val selection = TabSelection {}
            val tabs = checkNotNull(session.frame.node("tabs"))
            assertEquals("one", selection.active(tabs))
            assertEquals("two", selection.move(tabs, "one", -1))
            session.applyPatch("""two = TabItem("two", "Renamed", [TextContent("Second body")])""")
            assertEquals("two", selection.active(checkNotNull(session.frame.node("tabs"))))
            session.applyPatch("two = null")
            assertEquals("one", selection.active(checkNotNull(session.frame.node("tabs"))))
        }
    }
}
