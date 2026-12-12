package com.openui.minecraft.fabric;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.openui.lang.OpenUIObject;
import com.openui.lang.OpenUIValue;
import com.openui.minecraft.runtime.ActionEvent;
import com.openui.minecraft.runtime.OpenUISession;
import com.openui.minecraft.runtime.RuntimeLibrary;
import com.openui.minecraft.runtime.ToolProvider;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import kotlin.Unit;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;

final class FormConformance {
    private static void rejectedActions(ClientGameTestContext context) {
        var events = new ArrayList<ActionEvent>();
        var spec = JsonParser.parseString(new OpenUISession().getLibrary().getSpec().toJson()).getAsJsonObject();
        spec.getAsJsonObject("schema").add("actions", JsonParser.parseString("""
            {"CopyToClipboard":{"params":{"type":"object","properties":{
                "text":{"type":"string"},"format":{"type":"string","enum":["plain","markdown"],"default":"plain"}
            },"required":["text"]}}}
            """));
        var library = RuntimeLibrary.Companion.fromJson(spec.toString(), Map.of());
        var screen = open(context, library, """

            root = Stack([literal, invalid, dynamic, unset, composite, omitted])
            $format = "invalid"
            literal = Button("Copy", @CopyToClipboard(7))
            invalid = Button("Copy", @CopyToClipboard("text", "invalid"))
            dynamic = Button("Copy", @CopyToClipboard("text", $format))
            unset = Button("Copy", @CopyToClipboard($unset))
            composite = Button("Copy", Action([@CopyToClipboard(7)]))
            omitted = Button("Send")
            """, null, (OpenUIObject) OpenUIValue.Companion.from(Map.of()), events);
        var buttons = context.computeOnClient(client -> screen.children().stream()
            .filter(Button.class::isInstance).map(Button.class::cast).toList());
        equal(6, buttons.size(), "Mounted action buttons");
        for (var button : buttons.subList(0, 5)) {
            OpenUIClientGameTest.click(context, screen, button);
            context.waitTick();
            equal(button, context.computeOnClient(client -> screen.getFocused()), "Rejected action focus");
            equal(0, events.size(), "Rejected action fired");
        }
        submit(context, screen, "omitted");
        equal(1, events.size(), "Omitted action count");
        equal("Send", events.getFirst().getHumanFriendlyMessage(), "Default message");
        equal("continue_conversation", events.getFirst().getType(), "Default action");
    }

    static final String SIGNUP = """
        root = Stack([title, form])
        title = TextContent("Sign up", "large-heavy")
        form = Form("signup", actions, [nameField, emailField])
        nameField = FormControl("Name", Input("name", "Your name", "text", {required: true}))
        emailField = FormControl("Email", Input("email", "you@example.com", "email", {required: true, email: true}))
        actions = Buttons([submitBtn, cancelBtn], "row")
        submitBtn = Button("Submit", @ToAssistant("Sign me up"), "primary")
        cancelBtn = Button("Cancel", @ToAssistant("Cancel sign up"), "secondary")
        """.stripTrailing();

    static void check(ClientGameTestContext context) {
        var failures = new ArrayList<AssertionError>();
        try {
            interactionFixtures(context);
        } catch (AssertionError failure) {
            failures.add(failure);
        }
        try {
            scopedSignup(context);
            rejectedActions(context);
        } catch (AssertionError failure) {
            failures.add(failure);
        }
        if (!failures.isEmpty()) {
            var failure = new AssertionError("Mounted form conformance failed");
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
    }

    private static void interactionFixtures(ClientGameTestContext context) {
        try {
            var root = Path.of(FormConformance.class.getResource("/1.0/library.json").toURI()).getParent();
            var library = RuntimeLibrary.Companion.fromJson(Files.readString(root.resolve("library.json")),
                Map.of("Upper", args -> OpenUIValue.Companion.of(args.get("text").stringOrNull().toUpperCase(Locale.ROOT))));
            try (var paths = Files.walk(root)) {
                var cases = paths.filter(path -> path.getFileName().toString().equals("interactions.json"))
                    .sorted().toList();
                equal(12, cases.size(), "Number of interaction fixtures");
                var failures = new ArrayList<AssertionError>();
                for (var fixture : cases) {
                    try {
                        replay(context, library, fixture);
                    } catch (AssertionError failure) {
                        failures.add(new AssertionError(root.relativize(fixture).toString(), failure));
                    }
                }
                if (!failures.isEmpty()) {
                    var failure = new AssertionError("OpenUI 1.0 mounted interaction fixtures failed");
                    failures.forEach(failure::addSuppressed);
                    throw failure;
                }
            }
        } catch (IOException | URISyntaxException failure) {
            throw new AssertionError("Could not load OpenUI 1.0 fixtures", failure);
        }
    }

    private static void replay(ClientGameTestContext context, RuntimeLibrary library, Path fixture) throws IOException {
        var data = JsonParser.parseString(Files.readString(fixture)).getAsJsonObject();
        var steps = data.getAsJsonArray("interactions");
        var expected = data.getAsJsonObject("expected");
        var source = Files.readString(fixture.resolveSibling("input.oui"));
        var results = new HashMap<String, OpenUIValue>();
        var calls = new ArrayList<JsonObject>();
        var events = new ArrayList<ActionEvent>();
        ToolProvider provider = (tool, args) -> {
            var result = results.get(tool);
            if (result == null) return null;
            var call = new JsonObject();
            call.addProperty("tool", tool);
            call.add("args", json(args));
            if (calls.isEmpty() || !calls.getLast().equals(call)) calls.add(call);
            return CompletableFuture.completedFuture(result);
        };
        int first = 0;
        while (first < steps.size() && steps.get(first).getAsJsonObject().has("tool")) {
            setTool(results, steps.get(first++).getAsJsonObject());
        }
        var screen = open(context, library, source, provider, OpenUIObject.Companion.getEmpty(), events);
        for (int i = first; i < steps.size(); i++) {
            var step = steps.get(i).getAsJsonObject();
            if (step.has("tool")) {
                context.runOnClient(client -> setTool(results, step));
            } else if (step.has("type")) {
                var typing = step.getAsJsonArray("type");
                var editor = target(context, screen, typing.get(0).getAsString(), "name", EditBox.class);
                var value = typing.get(1).getAsString();
                // A fixture types one replacement value, so notify the native responder once.
                context.runOnClient(client -> editor.setValue(value));
                context.waitTick();
                equal(value, context.computeOnClient(client -> editor.getValue()), "Native editor value");
            } else if (step.has("click")) {
                submit(context, screen, step.get("click").getAsString());
            } else {
                throw new AssertionError("Unknown interaction " + step);
            }
        }
        var actualEvents = context.computeOnClient(client -> List.copyOf(events));
        var expectedEvents = expected.getAsJsonArray("events");
        equal(expectedEvents.size(), actualEvents.size(), "Event count");
        for (int i = 0; i < actualEvents.size(); i++) {
            var event = expectedEvents.get(i).getAsJsonObject();
            var actual = eventJson(actualEvents.get(i));
            for (var key : event.keySet()) equal(event.get(key), actual.get(key), "Event " + i + " " + key);
        }
        if (expected.has("state")) {
            var state = context.computeOnClient(client -> screen.getSession().getFrame().getState());
            var want = expected.getAsJsonObject("state");
            for (var key : want.keySet()) {
                var value = state.get(key);
                if (value == null) throw new AssertionError("Missing state key " + key);
                equal(want.get(key), json(value), "State " + key);
            }
        }
        if (expected.has("toolCalls")) {
            var actualCalls = context.computeOnClient(client -> List.copyOf(calls));
            equal(expected.getAsJsonArray("toolCalls").asList(), actualCalls, "Tool calls");
        }
    }

    private static void scopedSignup(ClientGameTestContext context) {
        var events = new ArrayList<ActionEvent>();
        RuntimeLibrary library;
        try (var defaults = new OpenUISession()) {
            library = defaults.getLibrary();
        }
        // Unrelated page state must stay out of the scoped submission.
        var persisted = (OpenUIObject) OpenUIValue.Companion.from(Map.of("$page", "outside"));
        var screen = open(context, library, SIGNUP, null, persisted, events);
        equal("outside", context.computeOnClient(client -> screen.getSession().getFrame().getState()
            .get("$page").stringOrNull()), "Unrelated page state");
        var name = target(context, screen, "nameField", "name", EditBox.class, true);
        var email = target(context, screen, "emailField", "name", EditBox.class, true);
        var nameId = context.computeOnClient(client -> screen.getSession().getFrame().node("nameField")
            .getChildren().getFirst().getIdentity());
        var emailId = context.computeOnClient(client -> screen.getSession().getFrame().node("emailField")
            .getChildren().getFirst().getIdentity());
        submit(context, screen, "submitBtn");
        equal(Set.of(nameId, emailId), context.computeOnClient(client -> screen.getSession().getFrame()
            .getFieldErrors().keySet()), "Empty signup errors");
        equal(List.of(), context.computeOnClient(client -> List.copyOf(events)), "Empty signup events");
        var empty = OpenUIClientGameTest.screenshot(context, "signup-empty");
        equal(true, showsError(context, screen, name, empty), "Empty name error is visible");
        equal(true, showsError(context, screen, email, empty), "Empty email error is visible");

        replace(context, screen, name, "Ada");
        replace(context, screen, email, "bad");
        submit(context, screen, "submitBtn");
        equal(Set.of(emailId), context.computeOnClient(client -> screen.getSession().getFrame()
            .getFieldErrors().keySet()), "Invalid email errors");
        equal(List.of(), context.computeOnClient(client -> List.copyOf(events)), "Invalid email events");
        var invalid = OpenUIClientGameTest.screenshot(context, "signup-invalid-email");
        equal(false, showsError(context, screen, name, invalid), "Corrected name error is cleared");
        equal(true, showsError(context, screen, email, invalid), "Invalid email error is visible");

        replace(context, screen, email, "ada@example.org");
        submit(context, screen, "submitBtn");
        equal(Set.of(), context.computeOnClient(client -> screen.getSession().getFrame()
            .getFieldErrors().keySet()), "Corrected signup errors");
        var actual = context.computeOnClient(client -> events.stream().map(FormConformance::eventJson).toList());
        equal(List.of(JsonParser.parseString("""
            {"type":"continue_conversation","humanFriendlyMessage":"Sign me up","params":{},"formName":"signup",
             "formState":{"signup":{"name":{"value":"Ada","componentType":"input"},
                                    "email":{"value":"ada@example.org","componentType":"input"}}}}
            """)), actual, "Signup event");
    }

    private static boolean showsError(ClientGameTestContext context, OpenUIScreen screen, EditBox editor,
                                      BufferedImage image) {
        var bounds = context.computeOnClient(client -> {
            int below = editor.getY() + editor.getHeight();
            return new int[] {
                editor.getX() * image.getWidth() / screen.width,
                (editor.getX() + editor.getWidth()) * image.getWidth() / screen.width,
                below * image.getHeight() / screen.height,
                (below + 3 + client.font.lineHeight) * image.getHeight() / screen.height
            };
        });
        int color = new OpenUITheme().getError() & 0xffffff;
        for (int y = bounds[2]; y < bounds[3]; y++) {
            for (int x = bounds[0]; x < bounds[1]; x++) {
                if ((image.getRGB(x, y) & 0xffffff) == color) return true;
            }
        }
        return false;
    }

    private static OpenUIScreen open(ClientGameTestContext context, RuntimeLibrary library, String source,
                                     ToolProvider tools, OpenUIObject persisted, List<ActionEvent> events) {
        var screen = context.computeOnClient(client -> {
            var session = new OpenUISession(library, tools, persisted, frame -> Unit.INSTANCE, event -> {
                events.add(event);
                return Unit.INSTANCE;
            }, errors -> Unit.INSTANCE);
            session.load(source);
            var view = new OpenUIScreen(session);
            client.gui.setScreen(view);
            return view;
        });
        context.waitTick();
        return screen;
    }

    private static void submit(ClientGameTestContext context, OpenUIScreen screen, String id) {
        var button = target(context, screen, id, "label", Button.class);
        OpenUIClientGameTest.click(context, screen, button);
        context.waitTick();
        equal(button, context.computeOnClient(client -> screen.getFocused()), "Clicked button " + id);
    }

    private static void replace(ClientGameTestContext context, OpenUIScreen screen, EditBox editor, String value) {
        var old = context.computeOnClient(client -> editor.getValue());
        OpenUIClientGameTest.click(context, screen, editor);
        var input = context.getInput();
        input.pressKey(InputConstants.KEY_END);
        for (int i = 0; i < old.length(); i++) input.pressKey(InputConstants.KEY_BACKSPACE);
        input.typeChars(value);
        context.waitTick();
        equal(value, context.computeOnClient(client -> editor.getValue()), "Native editor value");
    }

    private static <T extends AbstractWidget> T target(ClientGameTestContext context, OpenUIScreen screen,
                                                       String id, String prop, Class<T> type) {
        return target(context, screen, id, prop, type, false);
    }

    private static <T extends AbstractWidget> T target(ClientGameTestContext context, OpenUIScreen screen,
                                                       String id, String prop, Class<T> type, boolean child) {
        var matches = context.computeOnClient(client -> {
            var node = screen.getSession().getFrame().node(id);
            if (node == null) return List.<T>of();
            if (child) node = node.getChildren().getFirst();
            var label = node.getElement().getProps().get(prop).stringOrNull();
            return screen.children().stream().filter(type::isInstance).map(type::cast)
                .filter(widget -> widget.getMessage().getString().equals(label)).toList();
        });
        equal(1, matches.size(), "Mounted " + type.getSimpleName() + " for " + id);
        return matches.getFirst();
    }

    private static void setTool(Map<String, OpenUIValue> results, JsonObject step) {
        results.put(step.get("tool").getAsString(), OpenUIValue.Companion.fromJson(step.get("result").toString()));
    }

    private static JsonObject eventJson(ActionEvent event) {
        var json = new JsonObject();
        json.addProperty("type", event.getType());
        json.addProperty("humanFriendlyMessage", event.getHumanFriendlyMessage());
        json.add("params", json(event.getParams()));
        json.addProperty("formName", event.getFormName());
        json.add("formState", json(event.getFormState()));
        return json;
    }

    private static JsonElement json(OpenUIValue value) {
        return value == null ? JsonNull.INSTANCE : JsonParser.parseString(value.toJson());
    }

    private static void equal(Object expected, Object actual, String check) {
        if (!expected.equals(actual)) {
            throw new AssertionError(check + " expected " + expected + ", got " + actual);
        }
    }
}
