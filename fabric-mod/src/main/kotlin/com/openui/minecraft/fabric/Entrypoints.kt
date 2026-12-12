package com.openui.minecraft.fabric

import com.mojang.blaze3d.Blaze3D
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.openui.minecraft.runtime.ActionEvent
import com.openui.minecraft.runtime.OpenUISession
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ConfirmLinkScreen
import net.minecraft.network.chat.Component
import java.net.URI

public object OpenUIMod : ModInitializer {
    override fun onInitialize(): Unit = Unit
}

public object OpenUIClient : ClientModInitializer {
    private const val DEFAULT_RATE = 10
    private var requestedScreen: ((Minecraft) -> Unit)? = null

    override fun onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            val demos = literal("demo").executes { request(Demo.DASHBOARD, DEFAULT_RATE) }
            for (demo in Demo.entries) {
                demos.then(literal(demo.commandName)
                    .executes { request(demo, DEFAULT_RATE) }
                    .then(argument("charsPerTick", IntegerArgumentType.integer(1, 200))
                        .executes { request(demo, IntegerArgumentType.getInteger(it, "charsPerTick")) }))
            }
            val stream = literal("stream").then(argument("url", StringArgumentType.greedyString())
                .executes { context ->
                    val uri = runCatching { URI(StringArgumentType.getString(context, "url")) }.getOrNull()
                    if (uri == null || uri.host == null || uri.scheme?.lowercase() !in setOf("http", "https")) {
                        context.source.sendError(Component.literal("Enter an HTTP or HTTPS stream URL."))
                        return@executes 0
                    }
                    requestedScreen = { client -> openStream(client, uri) }
                    1
                })
            dispatcher.register(literal("openui").then(demos).then(stream))
        }

        val key = KeyMappingHelper.registerKeyMapping(KeyMapping(
            "key.openui.demo", InputConstants.KEY_G, KeyMapping.Category.MISC,
        ))
        ClientTickEvents.END_CLIENT_TICK.register { client ->
            while (key.consumeClick()) {
                if (client.gui.screen() == null && client.player != null) request(Demo.DASHBOARD, DEFAULT_RATE)
            }
            requestedScreen?.let { open ->
                requestedScreen = null
                open(client)
            }
        }
    }

    private fun request(demo: Demo, rate: Int): Int {
        requestedScreen = { client -> openDemo(client, demo, rate) }
        return 1
    }

    /** Loads a complete program without requiring the nested session API on the caller's classpath. */
    @JvmStatic
    public fun openSource(client: Minecraft, source: String): OpenUIScreen {
        val screen = OpenUIScreen()
        screen.session.load(source)
        client.gui.setScreen(screen)
        return screen
    }

    /** Opens the bundled replay on the client thread. A world is optional. */
    public fun openDemo(client: Minecraft, demo: Demo, charsPerTick: Int): OpenUIScreen =
        openDemo(client, demo, charsPerTick) {}

    /** Observes the action payload after the demo host handles it. */
    public fun openDemo(
        client: Minecraft,
        demo: Demo,
        charsPerTick: Int,
        observeAction: (ActionEvent) -> Unit,
    ): OpenUIScreen {
        require(charsPerTick in 1..200)
        val replay = DemoReplay(demo.source(), charsPerTick)
        lateinit var screen: OpenUIScreen
        val onAction: (ActionEvent) -> Unit = {
            handleAction(client, screen, it)
            observeAction(it)
        }
        val session = when (demo) {
            Demo.TOOLS -> toolsDemoSession(onAction)
            Demo.QUERY -> OpenUISession(demoLibrary, tools = queryDemoTools(), onAction = onAction)
            else -> OpenUISession(demoLibrary, onAction = onAction)
        }
        screen = OpenUIScreen(session, onTick = replay::tick, status = replay::status)
        client.gui.setScreen(screen)
        return screen
    }

    private fun openStream(client: Minecraft, uri: URI) {
        val stream = LiveStream(uri)
        lateinit var screen: OpenUIScreen
        val session = liveCommandSession { handleAction(client, screen, it) }
        screen = OpenUIScreen(session, onTick = stream::tick, status = { stream.status(session.frame) }, onClose = stream::close)
        client.gui.setScreen(screen)
    }

    private fun handleAction(client: Minecraft, screen: OpenUIScreen, event: ActionEvent) {
        when (event.type) {
            "continue_conversation" -> chat(client, "ToAssistant: ${event.humanFriendlyMessage}")
            "open_url" -> {
                val url = event.params["url"]?.stringOrNull().orEmpty()
                val uri = runCatching { URI(url) }.getOrNull()
                if (uri == null || uri.host == null || uri.scheme?.lowercase() !in setOf("http", "https")) {
                    chat(client, "Invalid link: $url")
                } else if (client.gui.screen() === screen) {
                    val confirm = object : ConfirmLinkScreen({ accepted ->
                        screen.showingConfirmation = false
                        if (accepted) Blaze3D.openUri(uri)
                        client.gui.setScreen(screen)
                    }, uri, false) {
                        override fun removed() {
                            if (screen.showingConfirmation) screen.closeSession()
                        }
                    }
                    screen.showingConfirmation = true
                    client.gui.setScreen(confirm)
                }
            }
            else -> chat(client, "${event.type} ${event.params}")
        }
    }

    private fun chat(client: Minecraft, message: String) {
        client.gui.hud.getChat().addClientSystemMessage(Component.literal("[OpenUI] $message"))
    }
}
