#!/usr/bin/env bash
# Compiles and tests the platform-free :core module WITHOUT Gradle/Maven (this sandbox cannot reach Maven Central),
# using the Kotlin 2.0.21 compiler and libraries bundled inside the local Gradle 8.14.3 distribution.
# Usage: jvm-core-check.sh <project-root> [extra test source dir]
set -euo pipefail
ROOT=$1; EXTRA=${2:-}
L=/opt/gradle/lib
OUT=/tmp/keeper-core-build; rm -rf "$OUT"; mkdir -p "$OUT/main" "$OUT/test"
CCP="$L/kotlin-compiler-embeddable-2.0.21.jar:$L/kotlin-stdlib-2.0.21.jar:$L/kotlin-script-runtime-2.0.21.jar:$L/kotlin-reflect-2.0.21.jar:$L/kotlinx-coroutines-core-jvm-1.6.4.jar:$L/trove4j-1.0.20200330.jar:$L/annotations-24.0.1.jar:$L/kotlin-daemon-embeddable-2.0.21.jar"
LIBS="$L/kotlin-stdlib-2.0.21.jar:$L/kotlinx-serialization-core-jvm-1.6.2.jar:$L/kotlinx-serialization-json-jvm-1.6.2.jar"
kc() { java -Xmx1g -cp "$CCP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -Werror "$@"; }
echo "== compile main"
kc -cp "$LIBS" -d "$OUT/main" $(find "$ROOT/core/src/main/kotlin" -name '*.kt')
echo "== compile tests"
TESTSRC=$(find "$ROOT/core/src/test/kotlin" -name '*.kt'; [ -n "$EXTRA" ] && find "$EXTRA" -name '*.kt' || true)
kc -cp "$LIBS:$OUT/main:$L/junit-4.13.2.jar" -d "$OUT/test" $TESTSRC
echo "== run tests"
CLASSES=$(cd "$OUT/test" && find . -name '*Test.class' ! -name '*$*' | sed 's|^\./||; s|\.class$||; s|/|.|g' | sort)
HAM=$(ls $L/hamcrest*.jar 2>/dev/null | head -1 || true)
java -cp "$LIBS:$OUT/main:$OUT/test:$L/junit-4.13.2.jar${HAM:+:$HAM}" org.junit.runner.JUnitCore $CLASSES
