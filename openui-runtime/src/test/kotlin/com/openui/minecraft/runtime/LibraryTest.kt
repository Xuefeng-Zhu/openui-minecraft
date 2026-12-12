package com.openui.minecraft.runtime

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.get
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class LibraryTest {
    @Test
    fun defaultPromptAdvertisesRenderableComponentsAndChildDescriptors() {
        val library = RuntimeLibrary.default()
        val prompt = library.systemPrompt()
        for (type in listOf("Stack", "Tabs", "TabItem", "Form", "SelectItem", "CheckBoxItem", "SwitchItem", "Col",
            "BarChart", "LineChart", "PieChart", "Series")) {
            assertContains(prompt, "$type(")
        }
        for (type in listOf("AreaChart", "Icon", "EditableTable", "FollowUpItem")) {
            assertFalse(Regex("\\b$type\\b").containsMatchIn(prompt), type)
        }
        OpenUISession(library).use { session ->
            session.load("""root = Stack([BarChart(["One"], [Series("Value", [1])])])""")
            assertEquals("BarChart", session.frame.tree?.children?.single()?.element?.typeName)
        }
    }

    @Test
    fun allNineRulesAcceptAndRejectValues() {
        val rules = listOf(
            listOf("required", true, "text", ""),
            listOf("email", true, "a@b.co", "a @b.co"),
            listOf("url", true, "https://example.org", "/relative"),
            listOf("numeric", true, "12abc", "  "),
            listOf("minLength", 2, "ab", "a"),
            listOf("maxLength", 2, "ab", "abc"),
            listOf("min", 2, 2, 1),
            listOf("max", 2, 2, 3),
            listOf("pattern", "^[a-z]+$", "abc", "ABC"),
        )
        for ((name, arg, valid, invalid) in rules) {
            val spec = OpenUIValue.from(mapOf(name to arg))
            assertNull(validateField(OpenUIValue.from(valid), spec), name.toString())
            assertNotNull(validateField(OpenUIValue.from(invalid), spec), name.toString())
        }
    }

    @Test
    fun registeredComponentIsParsedAndAdvertisedByTheSameLibrary() {
        val component = ComponentSpec(
            "PlayerBadge", "PlayerBadge(name: string)", "Labels one player",
            OpenUIValue.fromJson("""{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""") as OpenUIObject,
        )
        val default = RuntimeLibrary.default()
        assertEquals(84, (default.spec["components"] as OpenUIObject).size)
        val library = default.withComponent(component)
        val prompt = library.systemPrompt(PromptOptions(tools = listOf("playerStats"), editMode = true))
        assertEquals(prompt, library.systemPrompt(PromptOptions(tools = listOf("playerStats"), editMode = true)))
        assertContains(prompt, "PlayerBadge(name: string)")
        assertContains(prompt, "TextContent(")
        assertContains(prompt, "@Each(")
        assertContains(prompt, "playerStats")
        assertContains(prompt, "changed statements")
        assertTrue(prompt.indexOf("## Components") < prompt.indexOf("## Examples"))
        OpenUISession(library).use { session ->
            session.load("root = Stack([badge])\nbadge = PlayerBadge(\"Alex\")")
            assertEquals("PlayerBadge", session.frame.node("badge")?.element?.typeName)
            assertEquals(OpenUIValue.of("Alex"), session.frame.root?.props?.get("children")?.get(0)?.getName())
            assertTrue(session.frame.errors.isEmpty())
        }
    }

    private fun OpenUIValue.getName(): OpenUIValue? = (this as? com.openui.lang.OpenUIElement)?.props?.get("name")
}
