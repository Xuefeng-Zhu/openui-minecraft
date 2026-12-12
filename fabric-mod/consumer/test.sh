#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."

consumer=$(mktemp -d)
trap 'rm -rf "$consumer"' EXIT
tests="$consumer/src/gametest"
probe=com/openui/minecraft/fabric
mkdir -p "$consumer"/{gradle,libs} "$tests"/{java/example,resources} "$tests/java/$probe/mixin"

# Only the exported mod supplies renderer code and demo resources.
cp fabric-mod/build/libs/fabric-mod-0.1.0.jar "$consumer/libs/openui.jar"
cp fabric-mod/consumer/{settings,build}.gradle.kts gradle.properties "$consumer/"
cp gradle/libs.versions.toml "$consumer/gradle/"
cp fabric-mod/consumer/InstalledRendererTest.java "$tests/java/example/"
cp "fabric-mod/src/gametest/java/$probe/PaintedText.java" "$tests/java/$probe/"
cp "fabric-mod/src/gametest/java/$probe/mixin/"{Text,MessageBox}Mixin.java "$tests/java/$probe/mixin/"
cp fabric-mod/src/gametest/resources/openui-client-test.mixins.json "$tests/resources/"
sed 's/com.openui.minecraft.fabric.OpenUIClientGameTest/example.InstalledRendererTest/' \
    fabric-mod/src/gametest/resources/fabric.mod.json > "$tests/resources/fabric.mod.json"

./gradlew --no-daemon -p "$consumer" runClientGameTest

# A successful launch with no discovered test must not count as a pass.
for name in installed-hello installed-warehouse; do
    if ! compgen -G "$consumer/build/run/clientGameTest/screenshots/*$name.png" > /dev/null; then
        echo "Missing consumer screenshot: $name" >&2
        exit 1
    fi
done
