package com.openui.minecraft.fabric

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.api.ModInitializer

/** Fabric entrypoint for future library and host registrations. */
public object OpenUIMod : ModInitializer {
    override fun onInitialize(): Unit = Unit
}

/** Client entrypoint for future screen and widget registration. */
public object OpenUIClient : ClientModInitializer {
    override fun onInitializeClient(): Unit = Unit
}
