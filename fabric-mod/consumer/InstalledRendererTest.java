package example;

import com.mojang.blaze3d.platform.InputConstants;
import com.openui.minecraft.fabric.Demo;
import com.openui.minecraft.fabric.OpenUIClient;
import com.openui.minecraft.fabric.PaintedText;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;

public final class InstalledRendererTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitForScreen(TitleScreen.class);
        context.getInput().resizeWindow(1280, 720);
        context.runOnClient(client -> {
            client.options.guiScale().set(2);
            OpenUIClient.openSource(client, "root = TextContent(\"Hello\")");
        });
        PaintedText.expect(context, "Hello");
        context.takeScreenshot("installed-hello");

        var screen = context.computeOnClient(client -> OpenUIClient.INSTANCE.openDemo(client, Demo.TOOLS, 200));
        context.waitFor(client -> screen.children().stream().anyMatch(child ->
            child instanceof Button button && button.active && "Add a crate".equals(button.getMessage().getString())), 100);
        PaintedText.expect(context, "Village warehouse", "Stock: 12 crates");
        var point = context.computeOnClient(client -> {
            var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> "Add a crate".equals(b.getMessage().getString())).findFirst().orElseThrow();
            var window = client.getWindow();
            return new double[] {
                (button.getX() + button.getWidth() / 2.0) * window.getScreenWidth() / screen.width,
                (button.getY() + button.getHeight() / 2.0) * window.getScreenHeight() / screen.height
            };
        });
        context.getInput().setCursorPos(point[0], point[1]);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.runOnClient(client -> {
            PaintedText.lines.clear();
            PaintedText.listening = true;
        });
        context.waitFor(client -> PaintedText.lines.contains("Stock: 13 crates"), 100);
        PaintedText.expect(context, "Village warehouse", "Stock: 13 crates");
        context.takeScreenshot("installed-warehouse");
        context.setScreen(TitleScreen::new);
    }
}
