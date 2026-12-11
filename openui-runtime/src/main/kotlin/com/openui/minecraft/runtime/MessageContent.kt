package com.openui.minecraft.runtime

private const val PREFIX = "]]>openui:"
private const val CONTENT = "]]>openui:content"
private val marker = Regex("""(?m)(?:^\Q$PREFIX\E([a-z]+)|\Q$CONTENT\E())(?:\?[^\r\n]*)?(?:\r?\n|$)""")

/** Reads the program section of an OpenUI message. Unwrapped model deltas still use the fast path. */
internal class MessageContent {
    private var wrapped = false
    private var heldTail = false

    fun push(raw: StringBuilder, chunk: String, start: Int): String? {
        if (!wrapped) {
            val searchFrom = (start - PREFIX.length + 1).coerceAtLeast(0)
            wrapped = raw.indexOf(PREFIX, searchFrom) >= 0
        }
        val wasHeld = heldTail
        heldTail = couldEndWithMarker(raw, chunk)
        return if (wrapped || wasHeld || heldTail) extract(raw.toString(), complete = false) else null
    }

    private fun couldEndWithMarker(raw: StringBuilder, chunk: String): Boolean {
        if (']' !in chunk) return false
        val startOfSuffix = (raw.length - CONTENT.length + 1).coerceAtLeast(0)
        for (index in startOfSuffix until raw.length) {
            if (raw[index] != ']') continue
            val candidate = raw.substring(index)
            val atLineStart = index == 0 || raw[index - 1] == '\n'
            if (atLineStart && PREFIX.startsWith(candidate)) return true
            if (candidate.startsWith("]]>") && CONTENT.startsWith(candidate)) return true
        }
        return false
    }

    companion object {
        fun extract(raw: String, complete: Boolean = true): String {
            val source = if (complete) raw else withoutPartialMarker(raw)
            val matches = marker.findAll(source).toList()
            if (matches.isEmpty()) return source
            var cursor = 0
            var collect = true
            return buildString {
                for (match in matches) {
                    if (collect) append(source, cursor, match.range.first)
                    val kind = match.groupValues[1].ifEmpty { "content" }
                    if (kind != "end") {
                        if (kind == "content") clear()
                        collect = kind == "content"
                    }
                    cursor = match.range.last + 1
                }
                if (collect) append(source, cursor, source.length)
            }.trimEnd('\r', '\n')
        }

        private fun withoutPartialMarker(raw: String): String {
            val line = raw.lastIndexOf('\n') + 1
            val tail = raw.substring(line)
            if (tail.isEmpty()) return raw
            if (PREFIX.startsWith(tail) || tail.startsWith(PREFIX)) return raw.substring(0, line)
            val candidate = tail.lastIndexOf("]]>")
            if (candidate < 0) return raw
            val suffix = tail.substring(candidate)
            if (CONTENT.startsWith(suffix) || suffix == CONTENT || suffix.startsWith("$CONTENT?")) {
                return raw.substring(0, line + candidate)
            }
            return raw
        }
    }
}
