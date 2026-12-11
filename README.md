# openui-minecraft

Render [OpenUI Lang](https://github.com/thesysdev/openui) as native Minecraft Java Edition UI while an LLM answer streams. Built as a Fabric mod for the [Burn The Chat](https://www.burnthechat.com/) buildathon, Renderer track.

> **Status: early development.** The language runtime and conformance suite are done. The in-game renderer and live LLM streaming are in progress. See [Implemented](#implemented) and [In progress](#in-progress).

## Why Fabric

Bedrock's script forms are three fixed modal dialogs. They can't nest, can't show tables or charts, and can't be updated in place once shown, so incremental streaming is impossible. A Fabric client mod gets full Screens and custom widgets, can read an SSE stream on the JVM, and can be tested in a real client with Fabric's client game test API.

## Implemented

- **Language core** (`:openui-lang`): the official OpenUI Lang for Kotlin parser, evaluator, state store, validation and statement merge, vendored unchanged from upstream.
- **Minecraft-free runtime** (`:openui-runtime`, `OpenUISession`):
  - streaming `push(chunk)` / `end()` with pending references omitted (§4.5) and stable node identity across chunks and edits
  - reactive state and bindings; built-in actions (`@ToAssistant`, `@OpenUrl`, `@Set`, `@Reset`, `@Run`) and custom actions
  - forms with the nine validation rules
  - queries and mutations through a pluggable `ToolProvider`, with loading, error and retry state
  - live editing / patching (§7) that keeps user-entered state
  - parser diagnostics with the spec's error codes
  - a system prompt generated from the active library, and an API for registering custom components
  - the bundled default library (82 components plus `FollowUpBlock` / `FollowUpItem`)
- **Conformance** (`:conformance`): every OpenUI 1.0 fixture under JUnit 5, streamed and batch.

| Suite | Result |
| --- | --- |
| OpenUI 1.0 level 1 | 59/59 |
| OpenUI 1.0 level 2 (headless interactions) | 12/12 |
| Runtime unit tests | 14 passed |
| Vendored language tests | 14 passed, 4 Node parity tests skipped (need built `lang-core`) |

- **Fabric mod skeleton** (`:fabric-mod`): mod id `openui`, entrypoints and an empty `OpenUIScreen`. It builds and nests the runtime JARs, but renders nothing yet.

## In progress

- Native renderer: component families mapped to Screens and widgets, focus and scroll kept while streaming, theming, keyboard navigation and narration, query error and retry UI.
- Client game tests with real screenshots under Xvfb.
- In-game streaming from an OpenAI-compatible endpoint (an `/openui ask` command), tool provider for game data, diagnostics overlay.
- A gap review against the official React, Swift and Kotlin renderers.

Nothing has been run in a real game client yet.

## Build

Requires JDK 25 (Minecraft 26.4 targets Java 25).

```sh
./gradlew check            # language tests, runtime tests, conformance
./gradlew :fabric-mod:build
```

| Dependency | Version |
| --- | --- |
| Minecraft Java Edition | 26.4 |
| Fabric Loader | 0.20.1 |
| Fabric API | 0.169.3+26.4 |
| Fabric Language Kotlin | 1.14.4+kotlin.2.5.0 |
| Fabric Loom | 1.19.7 |
| Kotlin | 2.5.0 |
| Gradle | 9.8.0 |

## Layout

```text
openui-lang/      vendored OpenUI Lang for Kotlin (upstream, MIT)
openui-runtime/   OpenUISession, forms, actions, queries, prompt, library
conformance/      OpenUI 1.0 fixtures, level 1 and level 2 runners
fabric-mod/       the Fabric client mod
```

## Notices

Third-party material and its licenses are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
