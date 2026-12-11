package com.openui.minecraft.fabric

/** Keeps the instances requested by a layout pass, in the new layout's traversal order. */
internal class RetainedWidgets<K, W> {
    private var current = linkedMapOf<K, W>()
    private var next = linkedMapOf<K, W>()

    fun use(key: K, create: () -> W, update: (W) -> Unit): W {
        val widget = current[key] ?: create()
        update(widget)
        next[key] = widget
        return widget
    }

    fun finish(add: (W) -> Unit, remove: (W) -> Unit): List<W> {
        current.forEach { (key, widget) -> if (key !in next) remove(widget) }
        next.forEach { (key, widget) -> if (key !in current) add(widget) }
        current = next
        next = linkedMapOf()
        return current.values.toList()
    }
}
