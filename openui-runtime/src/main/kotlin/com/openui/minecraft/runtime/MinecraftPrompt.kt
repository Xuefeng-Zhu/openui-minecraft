package com.openui.minecraft.runtime

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue

// Includes descriptors rendered by their parents as well as standalone components.
internal val minecraftPromptComponents = setOf(
    "Stack", "Tabs", "TabItem", "Card", "CardHeader", "InlineHeader", "Label", "TextContent", "Text", "BoldText",
    "Separator", "Callout", "TextCallout", "Tag", "TagBlock", "ImageGallery", "Slider", "Button", "Buttons",
    "Input", "TextArea", "Select", "SelectItem", "CheckBoxGroup", "CheckBoxItem", "SwitchGroup", "SwitchItem",
    "FormControl", "Form", "Table", "Col", "ListBlock", "ListItem",
    "BarChart", "LineChart", "PieChart", "Series",
)

private val componentUnion = Regex("""\b[A-Z]\w*(?: \| [A-Z]\w*)+""")

internal fun minecraftPromptSpec(spec: OpenUIObject, supported: Set<String>): OpenUIObject {
    val catalog = spec["components"].asObject()
    val components = OpenUIObject(catalog.keys.filter(supported::contains).map { name ->
        val entry = catalog[name].asObject()
        val signature = componentUnion.replace(entry["signature"].text().orEmpty()) { union ->
            union.value.split(" | ").filter(supported::contains).joinToString(" | ").ifEmpty { union.value }
        }
        val displayed = entry.with("signature" to OpenUIValue.of(signature))
        name to if (name == "Stack" || name == "Card") {
            displayed.with(
                "signature" to OpenUIValue.of(signature.substringBefore(", align?") + ")"),
                "description" to OpenUIValue.of("Arrange children in a column or a row. Narrow rows become columns."),
            )
        } else if (name == "Tag") {
            displayed.with(
                "signature" to OpenUIValue.of(signature.replace("icon?: Icon", "icon?: null")),
                "description" to OpenUIValue.of("Styled tag with a size and variant."),
            )
        } else if (name == "LineChart") {
            displayed.with("signature" to OpenUIValue.of(signature.replace(" | \"natural\"", "")))
        } else displayed
    })
    // The upstream examples and group notes target the React catalog and its rendering behavior.
    val examples = listOf(
        """
        root = Stack([title, table])
        title = TextContent("Village stock", "large-heavy")
        table = Table([Col("Item", ["Oak", "Stone"]), Col("Count", [24, 80], "number")])
        """.trimIndent(),
        """
        root = Stack([request])
        request = Form("request", Buttons([submit, cancel]), [name])
        name = FormControl("Destination", Input("destination", "Enter a destination", "text", {required: true}))
        submit = Button("Submit", @ToAssistant("Send request"))
        cancel = Button("Cancel", @ToAssistant("Cancel request"), "secondary")
        """.trimIndent(),
    )
    return spec.with(
        "components" to components,
        "componentGroups" to OpenUIValue.from(emptyList<String>()),
        "promptOptions" to OpenUIObject.of("examples" to OpenUIValue.from(examples)),
    )
}
