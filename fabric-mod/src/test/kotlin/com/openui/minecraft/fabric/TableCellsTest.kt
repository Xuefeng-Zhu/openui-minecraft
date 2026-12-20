package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.ActionEvent
import com.openui.minecraft.runtime.OpenUISession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TableCellsTest {
    @Test
    fun elementCellsRenderAsComponentsAndDispatchTheirAction() {
        val events = mutableListOf<ActionEvent>()
        OpenUISession(onAction = events::add).use { session ->
            val frame = session.load("""root = Table([name, action])
                |name = Col("Item", ["Oak", null])
                |action = Col("Action", [Button("Buy", @ToAssistant("buy"))])
            """.trimMargin())
            assertEquals(listOf(StackChild.Text("Oak"), StackChild.Text("")), tableCells(checkNotNull(frame.node("name"))))
            val button = tableCells(checkNotNull(frame.node("action"))).single() as StackChild.Component
            assertEquals("Button", button.node.identity.componentType)
            assertTrue(session.press(button.node.identity, "Buy").toCompletableFuture().join())
            assertEquals(listOf("buy"), events.map { it.humanFriendlyMessage })
        }
    }
}
