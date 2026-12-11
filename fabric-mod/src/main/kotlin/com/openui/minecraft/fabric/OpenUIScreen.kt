package com.openui.minecraft.fabric

import com.openui.minecraft.runtime.OpenUISession
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

/**
 * Empty client screen for Phase 1. The renderer will retain widgets by node identity and
 * reconcile session frames on the Minecraft client thread.
 */
public class OpenUIScreen(public val session: OpenUISession = OpenUISession()) : Screen(Component.literal("OpenUI"))
