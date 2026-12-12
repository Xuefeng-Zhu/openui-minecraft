# OpenUI Lang conformance

The tests below cover the Minecraft 26.4 renderer and its OpenUI Lang runtime. Unverified means the complete behavior has no confirmed result.

| ID | Behavior | Test | Status |
| --- | --- | --- | --- |
| C1 | OpenUI 1.0 programs and mounted interactions match the published fixtures. | [Program and runtime fixtures](conformance/src/test/kotlin/com/openui/minecraft/conformance/FixtureTest.kt), [mounted fixtures](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/FormConformance.java) | Pass |
| C2 | Signup displays validation errors and submits only its own fields with input metadata. | [Mounted signup](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/FormConformance.java) | Pass |
| C6 | Rejected actions do nothing and omitted actions use the button default. | [Session action tests](openui-runtime/src/test/kotlin/com/openui/minecraft/runtime/SessionTest.kt) | Unverified |
| C15 | Completed streams match batch parsing across chunk boundaries. | [Streaming parity tests](openui-lang/src/test/kotlin/com/openui/lang/StreamingParityTest.kt) | Unverified |
| C17 | Text and resolved form controls appear before stream completion. | [Client streaming tests](fabric-mod/src/gametest/java/com/openui/minecraft/fabric/OpenUIClientGameTest.java) | Unverified |
| C24 | Ordered deltas complete once and interruption reports failure. | [Stream completion and interruption tests](fabric-mod/src/test/kotlin/com/openui/minecraft/fabric/LiveStreamTest.kt) | Unverified |
| C26 | Mixed children render in order and nullable lists preserve valid items and siblings. | [Mixed stack children test](fabric-mod/src/test/kotlin/com/openui/minecraft/fabric/StackChildrenTest.kt) | Unverified |
