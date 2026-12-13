package com.openui.minecraft.runtime

import com.openui.lang.Library
import com.openui.lang.OpenUIError
import com.openui.lang.OpenUIErrorCode
import com.openui.lang.OpenUIErrorSource
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIFunctionImpl
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.get

/**
 * A component's prompt signature and ordered JSON Schema definition. A form component may name the
 * prop that scopes fields and button actions in its descendants.
 */
public data class ComponentSpec(
    public val name: String,
    public val signature: String,
    public val description: String,
    public val schema: OpenUIObject,
    public val formNameProp: String? = null,
)

/** The active LibrarySpec, shared by the parser and the system-prompt generator. */
public class RuntimeLibrary private constructor(
    public val spec: OpenUIObject,
    private val functions: Map<String, OpenUIFunctionImpl>,
    internal val formNameProps: Map<String, String>,
    private val promptComponents: Set<String>? = null,
    internal val setupError: OpenUIError? = null,
    private val extensionSchemas: Map<String, OpenUIObject> = emptyMap(),
) {
    internal val parser: Library = Library.fromSpec(parserSpec(spec, extensionSchemas), functions)

    /** Returns a new library with [component] registered. Existing sessions keep their library. */
    public fun withComponent(component: ComponentSpec): RuntimeLibrary {
        val name = component.name
        require(name.matches(Regex("[A-Z][A-Za-z0-9_]*"))) { "Invalid component name: $name" }
        require(!parser.isCallName(name) && name !in functions) { "Reserved name: $name" }
        val schema = spec["schema"] as? OpenUIObject ?: OpenUIObject.Empty
        val definitions = schema["\$defs"] as? OpenUIObject ?: OpenUIObject.Empty
        val components = spec["components"] as? OpenUIObject ?: OpenUIObject.Empty
        require(components[name] == null && definitions[name] == null) { "Component already defined: $name" }

        require(component.schema["type"].text() == "object") { "$name schema must have type object" }
        val fields = component.schema["properties"]
        require(fields is OpenUIObject) { "$name schema.properties must be an object" }
        for (key in fields.keys) {
            val field = fields[key]
            require(field is OpenUIObject) { "$name schema.properties.$key must be a schema object" }
            val type = field["type"] ?: continue
            require(type.text() in setOf("string", "number", "integer", "boolean", "array", "object", "null")) {
                "$name schema.properties.$key has invalid type $type"
            }
        }
        component.schema["required"]?.let { required ->
            require(required is OpenUIArray && required.items.all { it.text() in fields.keys }) {
                "$name schema.required must list declared properties"
            }
        }

        // The parser fills omitted defaults only for required slots. Keep the public schema optional.
        val defaults = fields.keys.filter { fields[it]?.get("default") != null }.map { OpenUIValue.of(it) }
        val required = component.schema["required"].asItems()
        val compiled = component.schema.with("required" to OpenUIArray((required + defaults).distinct()))
        val properties = schema["properties"] as? OpenUIObject ?: OpenUIObject.Empty
        val updatedSchema = schema.with(
            "\$defs" to definitions.with(name to component.schema),
            "properties" to properties.with(name to OpenUIObject.of("\$ref" to OpenUIValue.of("#/\$defs/$name"))),
        )
        val entry = OpenUIObject.of(
            "signature" to OpenUIValue.of(component.signature),
            "description" to OpenUIValue.of(component.description),
        )
        val formProps = component.formNameProp?.let { formNameProps + (name to it) } ?: formNameProps
        return RuntimeLibrary(
            spec.with("components" to components.with(name to entry), "schema" to updatedSchema),
            functions, formProps, promptComponents?.plus(name), setupError, extensionSchemas + (name to compiled),
        )
    }

    /** The positional names of an action's arguments. */
    public fun actionParameters(name: String): List<String> =
        (spec["schema"]?.get("actions")?.get(name)?.get("params")?.get("properties") as? OpenUIObject)?.keys.orEmpty()

    /** Generates instructions for the host's component catalog and the supplied options. */
    public fun systemPrompt(options: PromptOptions = PromptOptions()): String =
        generatePrompt(promptComponents?.let { minecraftPromptSpec(spec, it) } ?: spec, options)

    public companion object {
        private val formProps = mapOf("Form" to "name")

        private val bundled: RuntimeLibrary by lazy { loadBundled("openui-library.json") }

        internal fun loadBundled(path: String): RuntimeLibrary = try {
            val resource = checkNotNull(RuntimeLibrary::class.java.getResourceAsStream(path)) {
                "Missing resource. Include it in the runtime JAR."
            }
            val spec = readSpec(resource.bufferedReader().use { it.readText() })
            require(spec["schema"]?.get("\$defs") is OpenUIObject && spec["components"] is OpenUIObject) {
                "Expected schema definitions and a component catalog"
            }
            RuntimeLibrary(spec, emptyMap(), formProps, minecraftPromptComponents)
        } catch (failure: Exception) {
            val error = OpenUIError(OpenUIErrorSource.Runtime, OpenUIErrorCode.RuntimeError,
                "Cannot load $path: ${failure.message ?: failure.javaClass.simpleName}", path = path)
            RuntimeLibrary(OpenUIObject.Empty, emptyMap(), formProps, setupError = error)
        }

        /** Loads the 82 default library components and the two chat follow-up components. */
        public fun default(): RuntimeLibrary = bundled

        /** Compiles an exported LibrarySpec, with optional implementations of its custom functions. */
        public fun fromJson(json: String, functions: Map<String, OpenUIFunctionImpl> = emptyMap()): RuntimeLibrary =
            RuntimeLibrary(readSpec(json), functions.toMap(), formProps)

        private fun readSpec(json: String): OpenUIObject =
            OpenUIValue.fromJson(json) as? OpenUIObject ?: error("LibrarySpec must be an object")
    }
}

// Section 6.3 lets a plain array of action calls reach the component as data. The Kotlin parser
// checks component unions, so its parser-only ActionExpression schema also needs an array case.
private fun parserSpec(source: OpenUIObject, extensions: Map<String, OpenUIObject>): OpenUIObject {
    val original = source["schema"] as? OpenUIObject ?: return source
    val definitions = original["\$defs"].asObject().with(*extensions.toList().toTypedArray())
    val schema = original.with("\$defs" to definitions)
    val spec = source.with("schema" to schema)
    val action = definitions["ActionExpression"] as? OpenUIObject ?: return spec
    val union = if (action["anyOf"] is OpenUIArray) "anyOf" else "oneOf"
    val options = action[union] as? OpenUIArray ?: return spec
    val actionList = OpenUIObject.of("type" to OpenUIValue.of("array"), "items" to action)
    return spec.with("schema" to schema.with(
        "\$defs" to definitions.with("ActionExpression" to action.with(union to OpenUIArray(options.items + actionList))),
    ))
}

internal fun OpenUIObject.with(vararg updated: Pair<String, OpenUIValue>): OpenUIObject =
    OpenUIObject(keys.map { it to get(it)!! } + updated)

internal fun OpenUIValue?.asObject(): OpenUIObject = (this as? OpenUIObject) ?: OpenUIObject.Empty

internal fun OpenUIValue?.asItems(): List<OpenUIValue> = (this as? OpenUIArray)?.items.orEmpty()

internal fun OpenUIValue?.text(): String? = this?.stringOrNull()

internal fun OpenUIValue?.orNullValue(): OpenUIValue = this ?: OpenUIValue.NULL
