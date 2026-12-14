package com.openui.minecraft.fabric;

import com.mojang.blaze3d.platform.InputConstants;
import com.openui.lang.OpenUIError;
import com.openui.lang.OpenUIErrorCode;
import com.openui.lang.OpenUIArray;
import com.openui.minecraft.runtime.ActionEvent;
import com.openui.minecraft.runtime.OpenUISession;
import com.openui.minecraft.runtime.QueryStatus;
import com.openui.minecraft.runtime.RenderFrame;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import kotlin.Unit;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

public final class OpenUIClientGameTest implements FabricClientGameTest {
    private static void nativeInteractions(ClientGameTestContext context) {
        var view = context.computeOnClient(client -> {
            var screen = new OpenUIScreen();
            screen.getSession().load("""
                root = ImageGallery([{src:"one",alt:"One"},null,{src:"two",alt:"Two"},{src:"three",alt:"Three"}])
                """);
            client.gui.setScreen(screen);
            return screen;
        });
        PaintedText.expect(context, "One", "Two");
        click(context, view, context.computeOnClient(client -> widget(view, Button.class, "Next")));
        PaintedText.expect(context, "Three");
        click(context, view, context.computeOnClient(client -> widget(view, Button.class, "Previous")));
        PaintedText.expect(context, "One", "Two");
        context.runOnClient(client -> view.getSession().load("""
            root = Stack([Callout("info","Bound","Temporary",$show),Callout("info","Fixed","Persistent")])
            $show = true
            """));
        PaintedText.expect(context, "Temporary", "Persistent");
        context.waitFor(client -> Boolean.FALSE.equals(view.getSession().getFrame().getState().get("$show").boolOrNull()), 160);
        PaintedText.expect(context, "Persistent");
        context.runOnClient(client -> view.getSession().load("""
            root = Stack([Label("Label"),Text("text","Plain"),BoldText("text","Bold"),Separator(),Tag("Chip",null,"lg","info"),TextCallout("warning","Warning","Notice"),switches,items,remove])
            $done = false
            switches = SwitchGroup("choices",[SwitchItem("Sound","","sound",false)])
            items = ListBlock([ListItem("Example",null,null,"Select",@Set($done,true))])
            remove = Button("Remove",null,"primary","destructive","large")
            """));
        PaintedText.expect(context, "Label", "Plain", "Bold", "Chip", "Notice", "Example");
        var action = context.computeOnClient(client -> {
            var remove = widget(view, Button.class, "Remove");
            var select = widget(view, Button.class, "Select");
            require(remove.getHeight() == 24 && remove.getY() >= select.getY() + select.getHeight(), "Button layout");
            require(remove.getMessage().getStyle().getColor() != null, "Missing destructive color");
            widget(view, Button.class, "Sound: Off");
            return select;
        });
        click(context, view, action);
        context.waitFor(client -> Boolean.TRUE.equals(view.getSession().getFrame().getState().get("$done").boolOrNull()), 40);
    }

    private static void streamingControls(ClientGameTestContext context) {
        var view = context.computeOnClient(client -> {
            var screen = new OpenUIScreen();
            client.gui.setScreen(screen);
            return screen;
        });
        var session = view.getSession();
        var chunks = List.of("root = TextContent(\"S", "tr", "eaming", " now\")");
        var values = List.of("S", "Str", "Streaming", "Streaming now");
        for (int i = 0; i < chunks.size(); i++) {
            var chunk = chunks.get(i);
            context.runOnClient(client -> session.push(chunk));
            PaintedText.expect(context, values.get(i));
        }
        context.runOnClient(client -> session.end());
        var lines = FormConformance.SIGNUP.split("\n");
        for (int i = 0; i < lines.length; i++) {
            var chunk = lines[i] + (i == lines.length - 1 ? "" : "\n");
            context.runOnClient(client -> session.push(chunk));
            context.waitTick();
            if (i == 1) PaintedText.expect(context, "Sign up");
            if (i == 5) context.runOnClient(client -> {
                widget(view, EditBox.class, "name");
                widget(view, EditBox.class, "email");
            });
        }
        for (boolean finished : List.of(false, true)) {
            if (finished) context.runOnClient(client -> session.end());
            context.waitTick();
            context.runOnClient(client -> {
                for (var label : List.of("Submit", "Cancel")) {
                    require(widget(view, Button.class, label).active == finished, label + " activation");
                }
            });
        }
    }

    private static void nullableCollections(ClientGameTestContext context) {
        var screen = context.computeOnClient(client -> {
            var view = new OpenUIScreen();
            view.getSession().push("root = Stack([\"badge\", null, [42, missing, false], TextContent(\"tail\")])");
            client.gui.setScreen(view);
            return view;
        });
        PaintedText.expect(context, "badge", "42", "false", "tail");
        var session = screen.getSession();
        context.runOnClient(client -> session.end());
        for (String property : List.of("tags", "images", "defaultValue")) {
            String block = switch (property) {
                case "tags" -> "TagBlock([\"A\",null,\"B\"])";
                case "images" -> """
                    ImageGallery([{src:"https://example.org/a.jpg",alt:"A"},null,{src:"https://example.org/b.jpg",alt:"B"}])""";
                default -> "Slider(\"score\",\"discrete\",0,10,1,[1,null,3],\"Scores\")";
            };
            context.runOnClient(client -> session.push("root = Stack([block,TextContent(\"OK\")])\nblock = " + block));
            for (boolean finished : List.of(false, true)) {
                if (finished) context.runOnClient(client -> session.end());
                boolean slider = property.equals("defaultValue");
                if (slider) PaintedText.expect(context, "OK");
                else PaintedText.expect(context, "A", "B", "OK");
                context.runOnClient(client -> {
                    var frame = session.getFrame();
                    require(frame.getErrors().isEmpty(), "Unexpected diagnostics " + frame.getErrors());
                    var items = (OpenUIArray) frame.node("block").getElement().getProps().get(property);
                    require(items.getSize() == 3 && items.get(1).isNull(), "Lost middle null in " + property);
                    expectWidgets(screen, slider ? 2 : 0);
                    if (slider) {
                        widget(screen, AbstractSliderButton.class, "Scores: 1");
                        widget(screen, AbstractSliderButton.class, "Scores: 3");
                    }
                });
            }
        }
        var second = context.computeOnClient(client -> widget(screen, AbstractSliderButton.class, "Scores: 3"));
        var point = context.computeOnClient(client -> new double[] {
            (second.getX() + second.getWidth() * 0.4) * client.getWindow().getScreenWidth() / screen.width,
            (second.getY() + second.getHeight() / 2.0) * client.getWindow().getScreenHeight() / screen.height
        });
        context.getInput().setCursorPos(point[0], point[1]);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
        context.waitTick();
        context.runOnClient(client -> {
            widget(screen, AbstractSliderButton.class, "Scores: 1");
            require(widget(screen, AbstractSliderButton.class, "Scores: 4") == second, "Slider remounted");
            var score = (com.openui.lang.OpenUIObject) session.getFrame().getState().get("score");
            require("[1,null,4]".equals(score.get("value").toJson()), "Wrong edited values " + score);
        });
        PaintedText.expect(context, "OK");
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        context.waitForScreen(TitleScreen.class);
        context.getInput().resizeWindow(1280, 720);
        context.runOnClient(client -> client.options.guiScale().set(2));
        nullableCollections(context);
        streamingControls(context);
        nativeInteractions(context);
        FormConformance.check(context);
        dashboard(context);
        form(context);
        retainsFocusedInputDuringHttpBurst(context);
        retainsLastGoodComponentOnRenderFailure(context);
        retriesFailedWidgets(context);
        mixedStackChildren(context);
        updatesChartsAndKeepsTableAcrossPatch(context);
        retriesQuery(context);
        switchesTabsWithArrowKeys(context);
        context.setScreen(TitleScreen::new);
        closesScreensInWorld(context);
    }

    private static void closesScreensInWorld(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksDownload();
            context.waitFor(client -> client.player != null && client.gui.screen() == null, 300);
            var closes = new int[1];
            context.runOnClient(client -> {
                var first = new OpenUIScreen(new OpenUISession(), MinecraftRendererRegistry.Companion.defaults(),
                    new OpenUITheme(), owner -> Unit.INSTANCE, () -> "", () -> {
                        closes[0]++;
                        return Unit.INSTANCE;
                    });
                client.gui.setScreen(first);
                var dashboard = OpenUIClient.INSTANCE.openDemo(client, Demo.DASHBOARD, 200);
                require(client.gui.screen() == dashboard, "Replacing OpenUI dismissed the new screen");
                require(closes[0] == 1, "Screen replacement must run the cleanup callback exactly once");
            });
            context.getInput().pressKey(InputConstants.KEY_ESCAPE);
            context.runOnClient(client -> {
                require(client.gui.screen() == null, "Escape did not return to the world");
                require(closes[0] == 1, "Closing the dashboard repeated the previous screen's cleanup");
            });
        }
    }

    private static void dashboard(ClientGameTestContext context) {
        var screen = context.computeOnClient(client -> OpenUIClient.INSTANCE.openDemo(client, Demo.DASHBOARD, 200));
        context.waitFor(client -> {
            var frame = screen.getSession().getFrame();
            return frame.getStreaming() && "Hel".equals(streamedText(frame));
        }, 100);
        context.runOnClient(client -> expectWidgets(screen, 0));
        context.takeScreenshot("dashboard-streaming");
        context.runOnClient(client -> {
            var frame = screen.getSession().getFrame();
            require(frame.getStreaming() && "Hel".equals(streamedText(frame)),
                "The streaming screenshot missed the partial greeting");
        });

        context.waitFor(client -> !screen.getSession().getFrame().getStreaming(), 200);
        context.runOnClient(client -> {
            require("Hello from OpenUI".equals(streamedText(screen.getSession().getFrame())),
                "Dashboard did not finish streaming its greeting");
            expectWidgets(screen, 1);
        });
        context.takeScreenshot("dashboard-complete");
    }

    private static void form(ClientGameTestContext context) {
        var events = new ArrayList<ActionEvent>();
        var screen = context.computeOnClient(client -> OpenUIClient.INSTANCE.openDemo(client, Demo.FORM, 200, event -> {
            events.add(event);
            return Unit.INSTANCE;
        }));
        context.waitFor(client -> !screen.getSession().getFrame().getStreaming()
            && screen.getSession().getFrame().getTree() != null, 100);
        var destination = context.computeOnClient(client -> {
            expectWidgets(screen, 5);
            var editor = widget(screen, EditBox.class, "destination");
            require(editor.getValue().isEmpty(), "A fresh destination must be empty");
            return editor;
        });
        var send = context.computeOnClient(client -> widget(screen, Button.class, "Send request"));
        var input = context.getInput();
        var initialDestination = "North";
        click(context, screen, destination);
        input.typeChars(initialDestination);
        context.runOnClient(client -> {
            require(initialDestination.equals(destination.getValue()), "Typing did not update the native input");
            expectBoundDestination(screen, initialDestination);
        });
        context.takeScreenshot("form-bound");

        // Fabric's synthetic key events omit the held modifier flags needed for select-all.
        for (int i = 0; i < initialDestination.length(); i++) {
            input.pressKey(InputConstants.KEY_BACKSPACE);
        }
        context.runOnClient(client -> {
            require(destination.getValue().isEmpty(),
                "Backspace should clear the native input, got '" + destination.getValue() + "'");
            expectBoundDestination(screen, "");
        });
        click(context, screen, send);
        context.runOnClient(client -> {
            var frame = screen.getSession().getFrame();
            var field = frame.node("destination").getChildren().getFirst();
            require(screen.getFocused() == send, "The invalid submit click missed the send button");
            require(frame.getFieldErrors().containsKey(field.getIdentity()),
                "Submitting an empty destination should show a validation error");
            require(events.isEmpty(), "Invalid request emitted an action");
            require(Boolean.FALSE.equals(frame.getState().get("$sent").boolOrNull()),
                "The invalid request was submitted");
        });
        context.takeScreenshot("form-validation");

        click(context, screen, destination);
        input.typeChars("North Ridge");
        click(context, screen, send);
        context.runOnClient(client -> {
            var frame = screen.getSession().getFrame();
            expectBoundDestination(screen, "North Ridge");
            require(events.size() == 1 && "continue_conversation".equals(events.getFirst().getType()),
                "Expected one supply request, got " + events);
            var payload = events.getFirst().getParams().get("context");
            require(payload instanceof com.openui.lang.OpenUIObject fields
                && "North Ridge".equals(text(fields.get("destination"))), "Wrong submitted destination " + payload);
            require(frame.getFieldErrors().isEmpty(), "The corrected destination still has a validation error");
            require(Boolean.TRUE.equals(frame.getState().get("$sent").boolOrNull()),
                "The valid request did not run the submit action");
        });
        context.takeScreenshot("form-submitted");
    }

    private static void retainsFocusedInputDuringHttpBurst(ClientGameTestContext context) {
        int burstSize = 48;
        var release = new CountDownLatch(1);
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, 0);
                var body = exchange.getResponseBody();
                body.write("""
                    root = Stack([field, sibling])
                    $name = ""
                    field = Input("name", "Enter a name", "text", {}, $name)
                    """.getBytes(StandardCharsets.UTF_8));
                body.flush();
                if (!release.await(15, TimeUnit.SECONDS)) throw new IOException("Client did not release the burst");
                String burst = "sibling = Button(\"Preview\")\n".repeat(burstSize - 1)
                    + "sibling = Button(\"New sibling\", @ToAssistant(\"Continue\"))";
                body.write(burst.getBytes(StandardCharsets.UTF_8));
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        try (var stream = new LiveStream(uri)) {
            var evaluations = new int[1];
            var maxEvaluationsPerTick = new int[1];
            var screen = context.computeOnClient(client -> {
                var session = new OpenUISession();
                session.subscribe(frame -> {
                    evaluations[0]++;
                    return Unit.INSTANCE;
                });
                var view = new OpenUIScreen(session, MinecraftRendererRegistry.Companion.defaults(), new OpenUITheme(),
                    owner -> {
                        int before = evaluations[0];
                        stream.tick(owner);
                        maxEvaluationsPerTick[0] = Math.max(maxEvaluationsPerTick[0], evaluations[0] - before);
                        return Unit.INSTANCE;
                    }, () -> stream.status(session.getFrame()), () -> {
                        stream.close();
                        return Unit.INSTANCE;
                    });
                client.gui.setScreen(view);
                return view;
            });
            context.waitFor(client -> screen.children().size() == 1, 100);
            var editor = context.computeOnClient(client -> widget(screen, EditBox.class, "name"));
            click(context, screen, editor);
            context.getInput().typeChars("Oak");
            context.getInput().pressKey(InputConstants.KEY_LEFT);
            context.runOnClient(client -> {
                require(editor.getCursorPosition() == 2, "The left arrow did not move the caret");
                evaluations[0] = 0;
                maxEvaluationsPerTick[0] = 0;
                release.countDown();
            });
            context.waitFor(client -> stream.getDone(), 100);
            context.runOnClient(client -> {
                var frame = screen.getSession().getFrame();
                require(frame.getActionsEnabled() && "Stack".equals(frame.getRoot().getTypeName()),
                    "The burst did not complete its root");
                expectWidgets(screen, 2);
                widget(screen, Button.class, "New sibling");
                require(maxEvaluationsPerTick[0] <= 2 && evaluations[0] < burstSize,
                    "The burst was evaluated too often: " + evaluations[0] + " frames, up to "
                        + maxEvaluationsPerTick[0] + " per tick");
                require(widget(screen, EditBox.class, "name") == editor, "The input widget was replaced");
                require(screen.getFocused() == editor && editor.isFocused(), "The streamed sibling stole focus");
                require("Oak".equals(editor.getValue()), "The streamed sibling changed the typed text");
                require(editor.getCursorPosition() == 2, "The streamed sibling moved the caret");
            });
            context.takeScreenshot("retained-sibling");
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    private static void retriesQuery(ClientGameTestContext context) {
        var screen = context.computeOnClient(client -> OpenUIClient.INSTANCE.openDemo(client, Demo.QUERY, 200));
        context.waitFor(client -> {
            var stock = screen.getSession().getFrame().getQueries().get("stock");
            return stock != null && stock.getStatus() == QueryStatus.Error;
        }, 100);
        var retry = context.computeOnClient(client -> {
            var stock = screen.getSession().getFrame().getQueries().get("stock");
            require("Unknown".equals(text(stock.getData())), "The failed query lost its default");
            return widget(screen, Button.class, "Retry");
        });
        click(context, screen, retry);
        context.waitFor(client -> screen.getSession().getFrame().getQueries().get("stock").getStatus()
            == QueryStatus.Success, 100);
        context.runOnClient(client -> {
            var stock = screen.getSession().getFrame().getQueries().get("stock");
            require("24 crates".equals(text(stock.getData())), "Retry did not update the query result");
            expectWidgets(screen, 0);
        });
    }

    private static void retainsLastGoodComponentOnRenderFailure(ClientGameTestContext context) {
        var painted = new String[1];
        var reports = new ArrayList<List<OpenUIError>>();
        var screen = context.computeOnClient(client -> {
            var session = new OpenUISession();
            session.load("""
                root = Stack([preview, Button("Sibling")])
                preview = TextContent("good")
                """);
            var registry = MinecraftRendererRegistry.Companion.defaults().register("TextContent", render -> {
                var value = text(render.prop("text"));
                if ("measure fails".equals(value)) throw new IllegalStateException(value);
                var label = new MinecraftLayout(14, (graphics, x, y) -> {
                    if ("paint fails".equals(value)) throw new IllegalStateException(value);
                    graphics.text(render.getFont(), value, x, y, render.getTheme().getText(), false);
                    painted[0] = value;
                    return Unit.INSTANCE;
                });
                var control = render.widget(20, () -> Button.builder(Component.literal("Preview control"), button -> {}).build(),
                    button -> Unit.INSTANCE);
                return render.column(new MinecraftLayout[] {label, control}, 2);
            });
            var view = new OpenUIScreen(session, registry, new OpenUITheme(), owner -> Unit.INSTANCE,
                () -> "", () -> Unit.INSTANCE, errors -> {
                    reports.add(errors);
                    return Unit.INSTANCE;
                });
            client.gui.setScreen(view);
            return view;
        });
        context.waitFor(client -> "good".equals(painted[0]), 100);
        var sibling = context.computeOnClient(client -> widget(screen, Button.class, "Sibling"));
        var retained = context.computeOnClient(client -> widget(screen, Button.class, "Preview control"));
        for (var phase : List.of("measure fails", "paint fails")) {
            int reportsBefore = context.computeOnClient(client -> reports.size());
            context.runOnClient(client -> {
                painted[0] = null;
                screen.getSession().applyPatch("preview = TextContent(\"" + phase + "\")");
            });
            context.waitFor(client -> "good".equals(painted[0]) && reports.size() > reportsBefore, 100);
            context.runOnClient(client -> {
                require(reports.size() == reportsBefore + 1, "The renderer reported the same failure twice");
                var error = reports.getLast().getFirst();
                require(error.getCode() == OpenUIErrorCode.RenderError && "preview".equals(error.getStatementId())
                    && "TextContent".equals(error.getComponent()) && error.getMessage().contains(phase),
                    "The render error did not identify the failing component and phase");
                require(widget(screen, Button.class, "Sibling") == sibling, "The sibling was remounted");
                require(widget(screen, Button.class, "Preview control") == retained && !retained.active,
                    "The retained control was replaced or left active");
                screen.getSession().applyPatch("preview = TextContent(\"recovered\")");
            });
            context.waitFor(client -> "recovered".equals(painted[0]) && reports.getLast().isEmpty(), 100);
            context.runOnClient(client -> require(retained.active, "The retained control did not reactivate"));
            context.runOnClient(client -> screen.getSession().applyPatch("preview = TextContent(\"good\")"));
            context.waitFor(client -> "good".equals(painted[0]), 100);
        }
        int before = context.computeOnClient(client -> reports.size());
        for (int attempt = 0; attempt < 2; attempt++) {
            context.runOnClient(client -> {
                painted[0] = null;
                screen.getSession().applyPatch("root = TextContent(\"measure fails\")");
            });
            context.waitFor(client -> "good".equals(painted[0]) && reports.size() > before, 100);
            context.runOnClient(client -> {
                require(reports.size() == before + 1, "Repeated replacement errors");
                require("root".equals(reports.getLast().getFirst().getStatementId()), "Missing root diagnostic");
                require(widget(screen, Button.class, "Sibling") == sibling && !sibling.active,
                    "Failed root replacement lost the sibling or left it interactive");
            });
        }
        context.runOnClient(client -> screen.getSession().applyPatch("root = TextContent(\"fixed\")"));
        context.waitFor(client -> "fixed".equals(painted[0]) && reports.getLast().isEmpty(), 100);
    }

    private static void retriesFailedWidgets(ClientGameTestContext context) {
        for (var phase : List.of("update", "draw")) {
            var reports = new ArrayList<List<OpenUIError>>();
            var failed = new boolean[1];
            var view = context.computeOnClient(client -> {
                var session = new OpenUISession();
                session.load("root = TextContent(\"test\")");
                var registry = MinecraftRendererRegistry.Companion.defaults().register("TextContent", render ->
                    render.widget(20, () -> new EditBox(render.getFont(), render.getWidth(), 20, Component.literal("Test")) {
                        @Override
                        public void extractWidgetRenderState(net.minecraft.client.gui.GuiGraphicsExtractor graphics) {
                            if ("draw".equals(phase) && !failed[0]) {
                                failed[0] = true;
                                throw new IllegalStateException(phase);
                            }
                            super.extractWidgetRenderState(graphics);
                        }
                    }, widget -> {
                        if ("update".equals(phase) && !failed[0]) {
                            failed[0] = true;
                            throw new IllegalStateException(phase);
                        }
                        return Unit.INSTANCE;
                    }));
                var screen = new OpenUIScreen(session, registry, new OpenUITheme(), owner -> Unit.INSTANCE,
                    () -> "", () -> Unit.INSTANCE, errors -> {
                        reports.add(errors);
                        return Unit.INSTANCE;
                    });
                client.gui.setScreen(screen);
                return screen;
            });
            context.waitFor(client -> reports.size() >= 2, 100);
            context.runOnClient(client -> {
                require(reports.size() == 2 && reports.getFirst().size() == 1 && reports.getLast().isEmpty(),
                    "Expected one widget error and a recovery");
                var error = reports.getFirst().getFirst();
                require(error.getCode() == OpenUIErrorCode.RenderError && "root".equals(error.getStatementId())
                    && error.getMessage().contains(phase), "Missing widget failure details");
                require(view.children().stream().anyMatch(child -> child instanceof EditBox box && box.active),
                    "Recovered editor is disabled");
            });
        }
    }

    private static void switchesTabsWithArrowKeys(ClientGameTestContext context) {
        var screen = context.computeOnClient(client -> {
            var view = new OpenUIScreen();
            view.getSession().load("""
                root = Stack([Tabs([one, two])])
                one = TabItem("one", "One", [Buttons([Button("First body")])])
                two = TabItem("two", "Two", [Buttons([Button("Second body")])])
                """);
            client.gui.setScreen(view);
            return view;
        });
        var first = context.computeOnClient(client -> {
            expectWidgets(screen, 3);
            widget(screen, Button.class, "First body");
            return widget(screen, Button.class, "One");
        });
        var second = context.computeOnClient(client -> widget(screen, Button.class, "Two"));
        click(context, screen, first);
        context.getInput().pressKey(InputConstants.KEY_RIGHT);
        context.runOnClient(client -> {
            expectWidgets(screen, 3);
            widget(screen, Button.class, "Second body");
            require(screen.getFocused() == second && second.isFocused(), "The right arrow did not focus the next tab");
        });
        context.getInput().pressKey(InputConstants.KEY_LEFT);
        context.runOnClient(client -> {
            widget(screen, Button.class, "First body");
            require(screen.getFocused() == first && first.isFocused(), "The left arrow did not return to the first tab");
        });
    }

    private static void mixedStackChildren(ClientGameTestContext context) {
        context.runOnClient(client -> {
            var screen = new OpenUIScreen();
            screen.getSession().load("""
                root = Stack(["A", null, 42, unknown, true, TextContent("B")])
                """);
            client.gui.setScreen(screen);
        });
        context.takeScreenshot("mixed-stack");
    }

    private static void updatesChartsAndKeepsTableAcrossPatch(ClientGameTestContext context) {
        var screen = context.computeOnClient(client -> {
            var view = new OpenUIScreen();
            view.getSession().load("""
                root = Stack([range, graphs, table])
                $range = "short"
                range = Select("range", [SelectItem("short", "Short"), SelectItem("long", "Long")], "Range", null, $range)
                graphs = Stack([bars, trend], "row")
                bars = BarChart(labels, [Series("Crates", values)])
                trend = LineChart(labels, [Series("Views", values)])
                labels = $range == "short" ? ["Mon", "Tue"] : ["May", "Jun"]
                values = $range == "short" ? [1, 4] : [4, 1]
                table = Table([Col("Status", ["Open", "Closed"]), Col("Count", [3, 1], "number")])
                """);
            client.gui.setScreen(view);
            return view;
        });
        var table = context.computeOnClient(client -> screen.getSession().getFrame().node("table").getIdentity());
        var before = screenshot(context, "charts-before");
        var select = context.computeOnClient(client -> widget(screen, Button.class, "Short  ›"));
        click(context, screen, select);
        context.runOnClient(client -> {
            var frame = screen.getSession().getFrame();
            for (var id : List.of("bars", "trend")) {
                var labels = (OpenUIArray) frame.node(id).getElement().getProps().get("labels");
                require("May".equals(text(labels.get(0))), id + " did not get the new labels");
            }
        });
        var updated = screenshot(context, "charts-updated");
        int middle = before.getWidth() / 2;
        require(changedChartPixels(before, updated, 0, middle) > 400, "Bar marks did not move");
        require(changedChartPixels(before, updated, middle, before.getWidth()) > 100, "Line marks did not move");

        context.runOnClient(client -> {
            var frame = screen.getSession().applyPatch("""
                root = Stack([range, graphs, Stack([donut, table], "row")])
                donut = PieChart(["Open", "Closed"], [3, 1], "donut")
                """);
            require(frame.node("table").getIdentity() == table, "Adding the donut rebuilt the table");
            require(frame.node("donut") != null, "The patch did not add the donut");
        });
        var patched = screenshot(context, "charts-patched");
        int green = 0;
        for (int y = 0; y < patched.getHeight(); y++) {
            for (int x = 0; x < middle; x++) {
                if ((patched.getRGB(x, y) & 0xffffff) == 0xa6dc86) green++;
            }
        }
        require(green > 400, "The donut's second slice was not painted");
    }

    static BufferedImage screenshot(ClientGameTestContext context, String name) {
        try {
            return ImageIO.read(context.takeScreenshot(name).toFile());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static int changedChartPixels(BufferedImage before, BufferedImage after, int start, int end) {
        int changed = 0;
        for (int y = 0; y < before.getHeight() / 2; y++) {
            for (int x = start; x < end; x++) {
                boolean oldMark = (before.getRGB(x, y) & 0xffffff) == 0x94caff;
                boolean newMark = (after.getRGB(x, y) & 0xffffff) == 0x94caff;
                if (oldMark != newMark) changed++;
            }
        }
        return changed;
    }

    static void click(ClientGameTestContext context, OpenUIScreen screen, AbstractWidget widget) {
        double[] position = context.computeOnClient(client -> {
            var window = client.getWindow();
            return new double[] {
                (widget.getX() + widget.getWidth() / 2.0) * window.getScreenWidth() / screen.width,
                (widget.getY() + widget.getHeight() / 2.0) * window.getScreenHeight() / screen.height
            };
        });
        context.getInput().setCursorPos(position[0], position[1]);
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static <T extends AbstractWidget> T widget(OpenUIScreen screen, Class<T> type, String name) {
        return screen.children().stream().filter(type::isInstance).map(type::cast)
            .filter(widget -> widget.getMessage().getString().equals(name))
            .findFirst().orElseThrow(() -> new AssertionError("Missing native widget " + name));
    }

    private static void expectBoundDestination(OpenUIScreen screen, String value) {
        var feedback = screen.getSession().getFrame().node("feedback");
        require(feedback.getChildren().stream().anyMatch(child ->
            ("Destination: " + value).equals(text(child.getElement().getProps().get("text")))),
            "The bound destination label did not update to " + value);
    }

    private static String text(com.openui.lang.OpenUIValue value) {
        return value == null ? null : value.stringOrNull();
    }

    private static String streamedText(RenderFrame frame) {
        var node = frame.node("streamed");
        return node == null ? null : text(node.getElement().getProps().get("text"));
    }

    private static void expectWidgets(OpenUIScreen screen, int expected) {
        long actual = screen.children().stream().filter(AbstractWidget.class::isInstance).count();
        require(actual == expected, "Expected " + expected + " native widgets, found " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
