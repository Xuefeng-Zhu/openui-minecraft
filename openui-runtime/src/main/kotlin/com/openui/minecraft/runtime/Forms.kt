package com.openui.minecraft.runtime

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.lang.ReactiveAssign
import com.openui.lang.Store
import com.openui.lang.get
import com.openui.lang.parseStructuredRules
import com.openui.lang.validateRules

/** Prop names a native field uses to resolve its state and validation. */
public data class FieldSpec(
    public val componentType: String,
    public val nameProp: String = "name",
    public val valueProp: String = "value",
    public val rulesProp: String = "rules",
)

/** Returns the first failing §5.4 rule's message, or null when every rule passes. */
public fun validateField(value: OpenUIValue, rules: OpenUIValue): String? =
    validateRules(value, parseStructuredRules(rules))

internal class Forms(private var store: Store) {
    private val mounted = LinkedHashMap<NodeIdentity, FieldSpec>()
    private val checked = LinkedHashSet<NodeIdentity>()

    data class Field(
        val name: String,
        val componentType: String,
        val form: String?,
        val binding: ReactiveAssign?,
        val default: OpenUIValue,
        val rules: OpenUIValue,
    )

    fun field(node: RenderNode, spec: FieldSpec): Field? {
        val props = node.element.props
        val name = props[spec.nameProp].text() ?: return null
        val value = props[spec.valueProp].orNullValue()
        return Field(name, spec.componentType, node.formName, value as? ReactiveAssign, value, props[spec.rulesProp].orNullValue())
    }

    fun value(field: Field): OpenUIValue {
        field.binding?.let { return store.get(it.target).orNullValue() }
        val stored = if (field.form == null) store.get(field.name) else store.get(field.form)?.get(field.name)
        return stored?.get("value") ?: field.default
    }

    fun write(field: Field, value: OpenUIValue) {
        val item = wrapped(field, value)
        if (field.form == null) store.set(field.name, item)
        else store.set(field.form, store.get(field.form).asObject().with(field.name to item))
    }

    fun mount(id: NodeIdentity, spec: FieldSpec) {
        mounted[id] = spec
    }

    fun check(id: NodeIdentity) {
        checked += id
    }

    fun validate(scope: NodeIdentity?, nodes: Map<NodeIdentity, RenderNode>): Boolean {
        var valid = true
        for ((id, spec) in mounted) {
            val node = nodes[id] ?: continue
            if (node.formIdentity !== scope) continue
            val field = field(node, spec) ?: continue
            checked += id
            if (validateField(value(field), field.rules) != null) valid = false
        }
        return valid
    }

    fun errors(nodes: Map<NodeIdentity, RenderNode>): Map<NodeIdentity, String> {
        mounted.keys.retainAll(nodes.keys)
        checked.retainAll(nodes.keys)
        return buildMap {
            for (id in checked) {
                val field = field(nodes.getValue(id), mounted.getValue(id)) ?: continue
                val message = validateField(value(field), field.rules) ?: continue
                put(id, message)
            }
        }
    }

    fun replaceStore(store: Store) {
        this.store = store
    }

    fun clear() {
        mounted.clear()
        checked.clear()
    }

    fun payload(origin: RenderNode, nodes: Map<NodeIdentity, RenderNode>): OpenUIObject {
        val form = origin.formName
        val snapshot = store.snapshot
        val saved = if (form == null) {
            OpenUIObject(snapshot.keys.mapNotNull { key ->
                val value = snapshot[key]!!
                if (key.startsWith("$") || value["componentType"]?.stringOrNull() != null) key to value else null
            })
        } else {
            snapshot[form].asObject()
        }
        val visible = mounted.mapNotNull { (id, spec) ->
            val node = nodes[id]?.takeIf { it.formIdentity === origin.formIdentity } ?: return@mapNotNull null
            val field = field(node, spec) ?: return@mapNotNull null
            if (form == null && field.binding != null) return@mapNotNull null
            val value = value(field)
            if (value.isNull && saved[field.name] == null) return@mapNotNull null
            field.name to wrapped(field, value)
        }
        val fields = saved.with(*visible.toTypedArray())
        return if (form == null) fields else OpenUIObject.of(form to fields)
    }

    private fun wrapped(field: Field, value: OpenUIValue): OpenUIObject =
        OpenUIObject.of("value" to value, "componentType" to OpenUIValue.of(field.componentType))
}
