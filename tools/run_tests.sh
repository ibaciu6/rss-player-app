#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$PWD/toolchain/jdk}"
mkdir -p build/test
toolchain/kotlinc/bin/kotlinc -jvm-target 17 -include-runtime \
  -d build/test/tests.jar \
  app/src/main/java/ro/ibaciu/player/AdBlocker.kt \
  app/src/test/java/ro/ibaciu/player/AdBlockerTest.kt
"$JAVA_HOME/bin/java" -jar build/test/tests.jar
