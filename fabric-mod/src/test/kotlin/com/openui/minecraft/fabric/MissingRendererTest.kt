package com.openui.minecraft.fabric

import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSeverity
import com.openui.minecraft.runtime.OpenUISession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MissingRendererTest {
    @Test
    fun knownTypeWithoutRendererIsReported() {
        OpenUISession().use { session ->
            val frame = session.load("root = Stack([when])\nwhen = DatePicker(\"when\")")
            val registry = MinecraftRendererRegistry.defaults()
            assertNull(registry.missingRenderer(checkNotNull(frame.tree)))
            val error = registry.missingRenderer(checkNotNull(frame.node("when")))!!
            assertEquals(OpenUIErrorCode.RenderError, error.code)
            assertEquals(OpenUIErrorSeverity.Warning, error.severity)
            assertEquals("when", error.statementId)
            assertEquals("DatePicker", error.component)
        }
    }
}
