# OpenUI for Minecraft

OpenUI is a client-side Fabric mod that turns OpenUI Lang into native Minecraft screens. An `OpenUISession` evaluates each chunk as it arrives. The screen lays out the current tree and keeps existing controls in place while more content streams in.

## Try it

Use **Minecraft Java Edition 26.4** with Java 25. Install Fabric Loader 0.20.1 or newer for 26.4. Put the mod JAR, Fabric API 0.169.3+26.4 or newer for 26.4, and Fabric Language Kotlin 1.14.4+kotlin.2.5.0 or newer in the instance's `mods` directory.

Join a world and open chat:

- `/openui demo` or **G** opens the dashboard. The key is rebindable under **Options → Controls → Key Binds → Miscellaneous**.
- `/openui demo form` opens the supply request form. Try submitting with an empty destination, then fill it in and submit again.
- `/openui demo dashboard 20` replays the dashboard at 20 characters per client tick. Both named demos accept 1–200 characters per tick and default to 10.

The status line identifies the bundled replays as offline. The dashboard pauses briefly on `Hel` and fills in forward-referenced content while streaming continues. Use the mouse wheel to scroll and Tab or Shift+Tab to move between controls.

## Build and run from source

Set `JAVA_HOME` to a Java 25 JDK and put its `bin` directory on `PATH`. Run from the repository root:

```sh
./gradlew :fabric-mod:build
./gradlew :fabric-mod:runClient
```

The installable JAR is `fabric-mod/build/libs/fabric-mod-0.1.0.jar`. Loom's development client uses an offline dev profile. Run `./gradlew --no-daemon check :fabric-mod:build` for the JVM tests and the mod build.

## Client game tests

On Linux, install Xvfb, xauth, and Mesa's EGL and OpenGL libraries. On Debian or Ubuntu, install `xvfb xauth libegl1 libegl-mesa0 libgl1-mesa-dri libglx-mesa0`. From the repository root, run the Fabric client game test with Java 25.

```sh
LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 SDL_VIDEODRIVER=x11 SDL_VIDEO_FORCE_EGL=1 \
  timeout 600 xvfb-run -a -s '-screen 0 1280x720x24' \
  ./gradlew --no-daemon :fabric-mod:runClientGameTest
```

The test task selects OpenGL in its isolated profile. SDL uses EGL to create Minecraft's sRGB window on Xvfb. Startup errors and failed assertions exit with a nonzero status without waiting for a dialog. The test opens both bundled replays from the title screen through the same opener as `/openui demo`. It checks the partial `Hel` greeting and the final dashboard, types into the form and checks the bound destination label, submits an empty destination to trigger validation, and sends a corrected request. It also streams a new sibling next to a focused input and checks widget identity, text, focus, and caret position.

The test writes PNGs to `fabric-mod/build/run/clientGameTest/screenshots/`. CI uploads them as the `minecraft-client-screenshots` artifact.

For a manual headless launch, pass Minecraft's graphics backend argument to the development client.

```sh
LIBGL_ALWAYS_SOFTWARE=1 LP_NUM_THREADS=2 SDL_VIDEODRIVER=x11 SDL_VIDEO_FORCE_EGL=1 \
  timeout 600 xvfb-run -a -s '-screen 0 1280x720x24' \
  ./gradlew --no-daemon :fabric-mod:runClient --args='--graphicsBackend opengl'
```

## Implemented

- Incremental evaluation, retained vanilla buttons and editors, vertical scrolling, and vanilla widget narration.
- Native stacks, cards and headings, wrapped text, tags, separators, callouts, forms, tables, and lists. The dashboard includes a Minecraft-specific `ProgressBar` component.
- Single-line and multiline edits, cycling selects, checkbox and switch groups, two-way bindings, and form validation. The demo displays assistant and custom actions in local chat and asks for confirmation before opening HTTP(S) links.
- Registry placeholders for unsupported catalog components.

## In progress

Live model streaming, native graphics for the rest of the component catalog, and query-loading and retry controls.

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

Verified: conformance L1 59/59 and L2 12/12, runtime and Fabric unit tests, and the Fabric client game test (dashboard streaming, form binding/validation/submit, retained widgets) in a real Minecraft client under Xvfb. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for upstream MIT notices.
