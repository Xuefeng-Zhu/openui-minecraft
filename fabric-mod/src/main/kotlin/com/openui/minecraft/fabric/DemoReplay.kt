package com.openui.minecraft.fabric

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.openui.minecraft.runtime.ActionEvent
import com.openui.minecraft.runtime.ComponentSpec
import com.openui.minecraft.runtime.OpenUISession
import com.openui.minecraft.runtime.RuntimeLibrary
import com.openui.minecraft.runtime.ToolProvider
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Bundled offline replays that the client can open without a world. */
public enum class Demo(public val commandName: String) {
    DASHBOARD("dashboard"),
    FORM("form"),
    QUERY("query"),
    TOOLS("tools");

    internal fun source(): String = checkNotNull(javaClass.getResource("/assets/openui/demos/$commandName.oui"))
        .readText(Charsets.UTF_8)
}

internal fun toolsDemoSession(onAction: (ActionEvent) -> Unit): OpenUISession {
    val tools = object : ToolProvider {
        private var stock = 12

        override fun availableNames(): Set<String> = setOf("stock", "add_crate")

        override fun call(name: String, args: OpenUIValue): CompletableFuture<OpenUIValue>? {
            val data = when (name) {
                "stock" -> OpenUIValue.of(stock)
                "add_crate" -> OpenUIValue.of(++stock)
                else -> return null
            }
            return CompletableFuture.completedFuture(data)
        }
    }
    lateinit var session: OpenUISession
    session = OpenUISession(demoLibrary, tools = tools, onAction = { event ->
        if (event.type == "continue_conversation" && event.humanFriendlyMessage == "Stock updated") {
            session.applyPatch("""heading = CardHeader("Village warehouse", "Stock updated")""")
        }
        onAction(event)
    })
    return session
}

internal fun queryDemoTools(): ToolProvider {
    var attempts = 0
    return ToolProvider { name, _ ->
        if (name != "stock") return@ToolProvider null
        val attempt = ++attempts
        CompletableFuture.supplyAsync({
            if (attempt == 1) error("Warehouse unavailable")
            OpenUIValue.of("24 crates")
        }, CompletableFuture.delayedExecutor(750, TimeUnit.MILLISECONDS))
    }
}

/** ProgressBar is a Minecraft extension to the bundled OpenUI library. */
internal val demoLibrary: RuntimeLibrary by lazy {
    val schema = OpenUIValue.fromJson(
        """{"type":"object","properties":{"value":{"type":"number"},"max":{"type":"number"},"label":{"type":"string"}},"required":["value"]}""",
    ) as OpenUIObject
    RuntimeLibrary.default().withComponent(
        ComponentSpec("ProgressBar", "ProgressBar(value: number, max?: number, label?: string)",
            "Shows progress toward a target", schema),
    )
}

internal class DemoReplay(private val source: String, private val charsPerTick: Int) {
    private val partialEnd = source.indexOf("TextContent(\"Hel").takeIf { it >= 0 }?.plus("TextContent(\"Hel".length)
    private var pauseTicks = 0
    private var offset = 0
    var done = false
        private set

    fun tick(session: OpenUISession) {
        if (done) return
        if (pauseTicks > 0) {
            pauseTicks--
            return
        }
        if (offset == source.length) {
            session.end()
            done = true
            return
        }
        val boundary = partialEnd?.takeIf { it > offset } ?: source.length
        var next = minOf(offset + charsPerTick, boundary)
        if (next < boundary && Character.isHighSurrogate(source[next - 1])) next++
        session.push(source.substring(offset, next))
        offset = next
        if (offset == partialEnd) pauseTicks = 8
    }

    fun status(): String = if (done) "Replay (offline) - complete"
        else "Replay (offline) - streaming ${offset * 100 / source.length}%"
}
