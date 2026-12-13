# OpenUI Lang conformance

The tests below cover the Minecraft 26.4 renderer and its OpenUI Lang runtime.

| ID | Behavior | Test | Status |
| --- | --- | --- | --- |
| C1 | OpenUI 1.0 programs and mounted interactions match the published fixtures. | [Program and runtime fixtures](conformance/src/test/kotlin/com/openui/minecraft/conformance/FixtureTest.kt), [mounted fixtures](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/FormConformance.java) | Unverified |
| C2 | Signup displays validation errors and submits only its own fields with input metadata. | [Mounted signup](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/FormConformance.java) | Unverified |
| C6 | Rejected actions do nothing and omitted actions use the button default. | [Mounted action buttons](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/FormConformance.java) | Unverified |
| C15 | Streamed prefixes and completed results match the JavaScript reference, including cases where batch parsing differs. | [Streaming parity tests](openui-lang/src/test/kotlin/com/openui/lang/StreamingParityTest.kt) | Unverified |
| C17 | Text and resolved form controls appear before stream completion. | [Client streaming tests](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java) | Unverified |
| C24 | Ordered deltas complete once and interruption reports failure. | [Stream completion and interruption tests](fabric-mod/src/test/kotlin/com/openui/minecraft/fabric/LiveStreamTest.kt) | Pass |
| C26 | Mixed children render in order and nullable lists preserve valid items and siblings. | [Mounted nullable collections](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java) | Unverified |
| H1 | Native controls display nullable lists, support edits and retain focus. | [Client widget tests](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java) | Unverified |
| H2 | Extensions validate schemas, report setup failures and recover from failed renders. | [Library tests](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/LibraryTest.kt), [client recovery tests](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java) | Unverified |
| H3 | CI rejects logged errors on either stream and nonzero exits while accepting warnings. | [Process probes](.github/scripts/test-checked.py), [check workflow](.github/workflows/check.yml) | Pass |
| H4 | A fresh Fabric consumer renders Hello from the exported JAR. Offline demos show streaming progress, submit the typed destination and refresh warehouse stock after a write. | [Installation](fabric-mod/consumer/test.sh), [native Hello and warehouse](fabric-mod/consumer/InstalledRendererTest.java), [dashboard and form](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java), [instructions](README.md#hello-in-a-fresh-fabric-consumer) | Unverified |
| H5 | Chunked SSE preserves split UTF-8 and multiline deltas, displays replacement content without metadata and requires `[DONE]` before enabling actions. An interrupted preview remains disabled until a successful retry. | [HTTP stream tests](fabric-mod/src/test/kotlin/com/openui/minecraft/fabric/LiveStreamTest.kt) | Unverified |
| C27 | Patches retain independent tools and their inputs, respect fences and comments, and handle duplicate names and deletion on empty bases. | [Renderer regressions](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/RendererRegressionTest.kt) | Unverified |
| C28 | Computed arrays omit unresolved references, components hide internal fields, nested loops preserve scope and multiline conditionals survive stream splits. | [Renderer regressions](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/RendererRegressionTest.kt) | Unverified |
| C29 | Only complete fields accept edits during streaming. Replaced source drops obsolete preview defaults from page events. | [Renderer regressions](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/RendererRegressionTest.kt) | Unverified |
| C30 | Submission and mutation validation applies across button styles. Explicit cancellation and reset remain available. | [Session tests](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/SessionTest.kt) | Unverified |
| H6 | Missing tools report diagnostics. New programs reset error callbacks. | [Renderer regressions](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/RendererRegressionTest.kt) | Unverified |
| H7 | Widget update and draw failures report once and clear on recovery. | [Mounted recovery tests](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java) | Unverified |
| H8 | Vendored Kotlin, fixtures and library data match pinned snapshots. | [Snapshot checks](conformance/src/test/kotlin/com/openui/minecraft/conformance/VendorSnapshotTest.kt), [revision notice](openui-lang/NOTICE) | Unverified |

## Running the checks

- Run `./gradlew --no-daemon check :fabric-mod:build` with Java 25 to run the JVM tests and build the Fabric JAR. The [JavaScript oracle workflow](.github/workflows/oracle.yml) installs the reference packages and sets the environment variables needed to run all four streaming parity tests.
- Follow the [check workflow](.github/workflows/check.yml) to run `./gradlew --no-daemon :fabric-mod:runClientGameTest` and `bash fabric-mod/consumer/test.sh` under Xvfb with Fabric Loader 0.20.1. On minimal Debian images, install `libflite1` and `flite1-dev` for the Minecraft narrator.
- Run `python3 .github/scripts/test-checked.py` for the output and exit checks.
