package com.openui.minecraft.fabric

import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.ActionEvent
import com.openui.minecraft.runtime.FieldSpec
import com.openui.minecraft.runtime.OpenUISession
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue

class DemoReplayTest {
    @Test
    fun toolsDemoWritesRefreshesAndPatchesTheHeading() {
        val events = mutableListOf<ActionEvent>()
        toolsDemoSession { events += it }.use { session ->
            val replay = DemoReplay(Demo.TOOLS.source(), 200)
            while (!replay.done) replay.tick(session)
            session.tick()
            assertEquals("Stock: 12 crates", session.frame.node("stockText")?.element?.props?.get("text")?.stringOrNull())
            val button = checkNotNull(session.frame.node("restock")).identity
            val count = checkNotNull(session.frame.node("stockText")).identity
            val write = session.press(button, "Add a crate").toCompletableFuture()
            assertFalse(write.isDone)
            session.tick()
            session.tick()
            assertTrue(write.join())
            assertEquals("Stock: 13 crates", session.frame.node("stockText")?.element?.props?.get("text")?.stringOrNull())
            assertEquals("Stock updated", session.frame.node("heading")?.element?.props?.get("subtitle")?.stringOrNull())
            assertEquals("Stock updated", events.single().humanFriendlyMessage)
            assertSame(count, session.frame.node("stockText")?.identity)
            assertSame(button, session.frame.node("restock")?.identity)
        }
    }

    @Test
    fun dashboardShowsPartialTextAndForwardReferencesBeforeEnd() {
        val session = OpenUISession(demoLibrary)
        val replay = DemoReplay(Demo.DASHBOARD.source(), 200)
        var partial = false
        var hello = false
        var forwardReference = false
        var ticks = 0
        while (!replay.done && ticks++ < 80) {
            replay.tick(session)
            val frame = session.frame
            if (!frame.streaming) continue
            val text = frame.node("streamed")?.element?.props?.get("text")?.stringOrNull()
            if (text == "Hel") {
                partial = true
                assertNull(frame.node("overview"))
            }
            if (text?.startsWith("Hello") == true) hello = true
            if (frame.node("overview") != null) forwardReference = true
        }
        assertTrue(replay.done)
        assertTrue(partial)
        assertTrue(hello)
        assertTrue(forwardReference)
        assertTrue(session.frame.errors.isEmpty(), session.frame.errors.toString())
    }

    @Test
    fun formRequiresDestinationAndDispatchesTheBundledAction() {
        val events = mutableListOf<ActionEvent>()
        val session = OpenUISession(demoLibrary, onAction = { events += it })
        session.load(Demo.FORM.source())
        assertTrue(session.frame.errors.isEmpty(), session.frame.errors.toString())
        val field = checkNotNull(session.frame.node("destination")).children.single()
        val button = checkNotNull(session.frame.node("actions")).children.single()
        val spec = FieldSpec("Input")
        assertTrue(session.mountField(field.identity, spec))
        assertFalse(session.press(button.identity, "Send request").toCompletableFuture().join())
        assertNotNull(session.frame.fieldErrors[field.identity])
        assertTrue(events.isEmpty())

        assertTrue(session.editField(field.identity, spec, OpenUIValue.of("Workshop")))
        assertTrue(session.press(button.identity, "Send request").toCompletableFuture().join())
        assertEquals(true, session.frame.state["\$sent"]?.boolOrNull())
        assertEquals("Supply request submitted", events.single().humanFriendlyMessage)
        assertEquals("request", events.single().formName)
    }
}
