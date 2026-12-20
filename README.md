# OpenUI for Minecraft

OpenUI is a client-side Fabric mod that turns OpenUI Lang into native Minecraft screens. The live HTTP reader combines queued deltas into one `OpenUISession` update per client tick and applies the final bytes before completing the response. The screen lays out the current tree and keeps existing controls in place while more content streams in.

**Demo video (84 s):** [docs/demo.mp4](docs/demo.mp4). It shows an AI building assistant planning the materials for a village wall: a validated supply request, a Retry, and a reserved crate. Replies are a scripted local stream with sample data.

## Try it

Use **Minecraft Java Edition 26.4** with Java 25. Install Fabric Loader 0.20.1 or newer for 26.4. Put the mod JAR, Fabric API 0.169.3+26.4 or newer for 26.4, and Fabric Language Kotlin 1.14.4+kotlin.2.5.0 or newer in the instance's `mods` directory.

Join a world and open chat.

- `/openui demo` or **G** opens the dashboard. The key is rebindable under **Options → Controls → Key Binds → Miscellaneous**.
- `/openui demo form` opens the supply request form. Try submitting with an empty destination, then fill it in and submit again.
- `/openui demo query` opens a local stock lookup that fails once. Select **Retry** to fetch the stock count.
- `/openui demo tools` opens a local warehouse example. Select **Add a crate** to run a mutation, refresh the stock count, and apply a patch to the heading.
- `/openui demo dashboard 20` replays the dashboard at 20 characters per client tick. Each demo accepts 1–200 characters per tick and defaults to 10.
- `/openui stream <url>` opens a live OpenUI Lang response from an HTTP or HTTPS endpoint.

The status line identifies the bundled replays as offline. The dashboard pauses briefly on `Hel` and fills in forward-referenced content while streaming continues. Use the mouse wheel to scroll and Tab or Shift+Tab to move between controls.

## Live HTTP input

The client sends a GET request and chooses framing from the response's `Content-Type`.

- `text/plain` streams OpenUI source directly, preserving quotes and line endings.
- `text/event-stream` appends each event's raw `data` payload. Consecutive `data` lines in one event are joined with a newline. To end a delta with a newline, add an empty `data:` line to that event.
- `text/event-stream; openui-delta=json` decodes each event payload as one JSON string.
- `application/x-ndjson` decodes each nonblank line as one JSON string. JSON strings carry exact deltas, including escaped newlines and partial words.

SSE requires a `data: [DONE]` event. Clean EOF completes plain text and NDJSON. NDJSON also accepts an unquoted `[DONE]` marker. If SSE ends before `[DONE]`, a JSON delta is malformed, or the HTTP transfer fails, the preview stays visible with actions disabled and the status line reports the error. Reopen the stream command to retry. Closing the screen cancels the read.

The built-in stream command has no registered tools. When an action or query needs one, the status line names the unavailable tool. Query defaults stay visible.

An SSE endpoint can send this response with `Content-Type: text/event-stream; openui-delta=json`.

```text
data: "root = Stack([greeting])\ngreeting = TextContent(\"Hel"

data: "lo\")"

data: [DONE]

```

## Build and run from source

Set `JAVA_HOME` to a Java 25 JDK and put its `bin` directory on `PATH`. Run from the repository root:

```sh
./gradlew :fabric-mod:build
./gradlew :fabric-mod:runClient
```

The installable JAR is `fabric-mod/build/libs/fabric-mod-0.1.0.jar`. Loom's development client uses an offline dev profile. Run `./gradlew --no-daemon check :fabric-mod:build` for the JVM tests and the mod build.

See [OpenUI Lang conformance](CONFORMANCE.md) for renderer checks and test commands.

## Hello in a fresh Fabric consumer

Build with `./gradlew --no-daemon clean :fabric-mod:build`. The exported `fabric-mod/build/libs/fabric-mod-0.1.0.jar` contains the parser and runtime as nested JARs, along with the language files and offline programs under `assets/openui/`. Gradle needs network access on first setup to download the toolchain dependencies and game assets. The demos need no API key or server.

In a Java 25 Fabric Loom project for the versions above, copy the exported JAR to `libs/openui.jar`. Add `implementation(files("libs/openui.jar"))` alongside the Fabric dependencies in `build.gradle.kts`. Declare `"openui": "*"` in your client mod's `fabric.mod.json` dependencies. From a client-thread callback such as a key binding, run this Java statement with the current Minecraft instance.

```java
com.openui.minecraft.fabric.OpenUIClient.openSource(client, "root = TextContent(\"Hello\")");
```

The screen displays **Hello**. For distribution, install OpenUI and its Fabric dependencies alongside the consumer in the instance's `mods` directory. The session API in the Kotlin example below is available when developing against the source modules.

## Client game tests

On Linux, install Xvfb, xauth, and Mesa's EGL and OpenGL libraries. On Debian or Ubuntu, install `xvfb xauth libegl1 libegl-mesa0 libgl1-mesa-dri libglx-mesa0`. From the repository root, run the Fabric client game test with Java 25.

```sh
LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 SDL_VIDEODRIVER=x11 SDL_VIDEO_FORCE_EGL=1 \
  timeout 600 xvfb-run -a -s '-screen 0 1280x720x24' \
  ./gradlew --no-daemon :fabric-mod:runClientGameTest
```

After building the JAR, run the isolated [consumer test](fabric-mod/consumer/InstalledRendererTest.java) under the same display setup.

```sh
LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 ALSOFT_DRIVERS=null SDL_VIDEODRIVER=x11 SDL_VIDEO_FORCE_EGL=1 \
  python3 .github/scripts/checked.py timeout 600 xvfb-run -a -s '-screen 0 1280x720x24' \
  bash fabric-mod/consumer/test.sh
```

The script creates a temporary standalone Loom project, installs the JAR and runs the Hello example. It checks native text output, clicks **Add a crate** in the bundled warehouse and checks that **Stock: 12 crates** becomes **Stock: 13 crates**. The temporary profile and its screenshots are removed on exit.

The test task selects OpenGL in its isolated profile. SDL uses EGL to create Minecraft's sRGB window on Xvfb. Startup errors and failed assertions exit with a nonzero status without waiting for a dialog. The test opens the bundled replays from the title screen through the same opener as `/openui demo`. It checks the partial `Hel` greeting and completed dashboard, form validation and the submitted `North Ridge` destination, and input identity, text, focus, and caret through a burst of HTTP deltas. It also clicks Retry after a failed query and checks tab selection and focus with the arrow keys.

The test writes PNGs to `fabric-mod/build/run/clientGameTest/screenshots/`. CI uploads them as the `minecraft-client-screenshots` artifact.

For a manual headless launch, pass Minecraft's graphics backend argument to the development client.

```sh
LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 SDL_VIDEODRIVER=x11 SDL_VIDEO_FORCE_EGL=1 \
  timeout 600 xvfb-run -a -s '-screen 0 1280x720x24' \
  ./gradlew --no-daemon :fabric-mod:runClient --args='--graphicsBackend opengl'
```

## Implemented

- Incremental evaluation, retained vanilla buttons and editors, vertical scrolling, and vanilla widget narration.
- Native stacks, cards and headings, wrapped text, tags, separators, callouts, forms, tables, lists, and tabs. Stacks render strings, numbers, and booleans in order with components. Table cells that hold components, such as buttons, render as those components. Focus a tab header and use the left or right arrow to switch tabs. The dashboard includes a Minecraft-specific `ProgressBar` component.
- Image galleries page through pairs of resource-pack textures. External URLs display their alt text or source offline. Sliders support multiple values and skip null entries while preserving their positions in the data.
- Single-line and multiline edits, cycling selects, checkbox and switch groups, two-way bindings, and form validation. The demo displays assistant and custom actions in local chat and asks for confirmation before opening HTTP(S) links.
- Action buttons become active after successful stream completion. Actions that message the assistant, send a custom event, or run a mutation validate their form, whatever the button style. Cancel buttons and actions that only set or reset local state can run with empty required fields.
- Shared query requests, visible loading and retry, and patch reconciliation for mutation results and pending actions.
- A completed live response with no renderable root shows the statement and diagnostic code in the status line. A renderable root keeps its valid children, and failed queries still offer Retry.
- The default system prompt advertises the Minecraft renderer's components and child descriptors. Other catalog components, such as area and radar charts, still parse, show placeholder labels, and report a `render-error` warning through `onRenderErrors` while they are on screen.
- Native grouped and stacked bar charts, straight and stepped line charts, and pie and donut charts. Charts update when their evaluated data changes. The `natural` line variant draws straight segments.

## Test coverage

The standalone check runs the OpenUI 1.0 fixtures and the JVM tests. The optional **JavaScript oracle** workflow uses `@openuidev/lang-core@1.3.0` and `@openuidev/react-ui@0.20.3`. It requires all four differential tests to pass, including a comparison of 30,000 stream prefixes.

## Embed the renderer

Create the session and screen on the Minecraft client thread. Register a renderer by component type. The renderer reads evaluated props from its context and returns a measured layout. For a new OpenUI Lang component type, also call `RuntimeLibrary.withComponent(ComponentSpec(...))` and pass the resulting library into the session.

```kotlin
val renderers = MinecraftRendererRegistry.defaults()
    .register("TextContent") { context ->
        context.text(context.prop("text")?.stringOrNull().orEmpty(), bold = true)
    }
val session = OpenUISession(onAction = { event -> /* handle event in your mod */ })
val screen = OpenUIScreen(session, registry = renderers)
Minecraft.getInstance().gui.setScreen(screen)

session.push("""root = Stack([TextContent("Hel""")
session.push("""lo")])""")
session.end()
```

Schedule asynchronous chunks on the client thread and stop feeding them when the screen closes. The screen ticks the session and closes it when removed.

Use `OpenUIScreen(onRenderErrors = { errors -> … })` to observe renderer diagnostics. The screen keeps the last successfully drawn subtree at the same layout width when measurement or drawing fails. Its retained controls stay inactive until recovery. The callback reports the active `render-error` diagnostics and clears them after a successful draw.

Unfinished field calls stay read-only while their name or binding can still change. A completed field can accept edits while later siblings stream in. Form submissions and mutation writes validate mounted fields regardless of button style. The bundled Cancel convention uses a button labeled `Cancel` with a single `@ToAssistant` message starting with the word `Cancel`. Hosts can replace this rule with `OpenUISession(isCancel = { node -> … })` for translated or custom labels, or pass `validate = false` to `press` for a single action.

The warehouse demo shows how to supply a `ToolProvider` through `OpenUISession(tools = …)`. The provider reads and writes in-memory stock, and the action plan refreshes the query after the write succeeds. The host handles the confirmation event and calls `applyPatch` with the completed heading update. [Demo provider and host wiring](fabric-mod/src/main/kotlin/com/openui/minecraft/fabric/DemoReplay.kt) · [OpenUI Lang program](fabric-mod/src/main/resources/assets/openui/demos/tools.oui)

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for upstream MIT notices.
