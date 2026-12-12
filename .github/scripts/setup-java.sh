#!/usr/bin/env bash
set -euo pipefail

echo '238e777fcddd7e34f9708186085def2abd6e08e658505b38718d79d74c21abd5  gradle/wrapper/gradle-wrapper.jar' | sha256sum --check
cd "$RUNNER_TEMP"
curl --fail --silent --show-error --location --retry 3 -o jdk.tar.gz \
  https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz
echo '760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0  jdk.tar.gz' | sha256sum --check
mkdir temurin
tar -xzf jdk.tar.gz --strip-components=1 -C temurin
echo "JAVA_HOME=$RUNNER_TEMP/temurin" >> "$GITHUB_ENV"
echo "$RUNNER_TEMP/temurin/bin" >> "$GITHUB_PATH"
