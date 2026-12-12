package com.openui.minecraft.fabric;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Observe native text draw calls, including the order and number of entries per frame. */
public final class PaintedText {
    public static boolean listening;
    public static final List<String> lines = new ArrayList<>();

    public static void expect(ClientGameTestContext context, String... expected) {
        context.runOnClient(client -> {
            lines.clear();
            listening = true;
        });
        context.waitFor(client -> !lines.isEmpty(), 100);
        context.runOnClient(client -> {
            listening = false;
            if (lines.size() % expected.length != 0) throw new AssertionError("Unexpected text count " + lines);
            for (int i = 0; i < lines.size(); i++) {
                if (!expected[i % expected.length].equals(lines.get(i))) {
                    throw new AssertionError("Expected " + List.of(expected) + ", drew " + lines);
                }
            }
        });
    }
}
