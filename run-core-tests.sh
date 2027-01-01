#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 AfroPsycho
# Compiles and runs the pure Kotlin core tests without Gradle, using the jars that ship with Gradle.
# Only for quick checks where Gradle cannot download dependencies. Normal way: ./gradlew :core:test
set -euo pipefail
GRADLE_LIB="${GRADLE_LIB:-/opt/gradle-8.14.3/lib}"
cd "$(dirname "$0")"
OUT="$(mktemp -d)"
KC="$GRADLE_LIB/kotlin-compiler-embeddable-2.0.21.jar:$GRADLE_LIB/kotlin-stdlib-2.0.21.jar:$GRADLE_LIB/kotlin-reflect-2.0.21.jar:$GRADLE_LIB/kotlin-script-runtime-2.0.21.jar:$GRADLE_LIB/trove4j-1.0.20200330.jar:$GRADLE_LIB/kotlin-daemon-embeddable-2.0.21.jar:$GRADLE_LIB/annotations-24.0.1.jar:$GRADLE_LIB/kotlinx-coroutines-core-jvm-1.6.4.jar"
STD="$GRADLE_LIB/kotlin-stdlib-2.0.21.jar"
mkdir -p "$OUT/main" "$OUT/test"
java -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -cp "$STD" -d "$OUT/main" core/src/main/kotlin
java -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -cp "$STD:$GRADLE_LIB/junit-4.13.2.jar:$OUT/main" -d "$OUT/test" core/src/test/kotlin
java -cp "$OUT/main:$OUT/test:$STD:$GRADLE_LIB/junit-4.13.2.jar:$GRADLE_LIB/hamcrest-core-1.3.jar" org.junit.runner.JUnitCore $(cd core/src/test/kotlin && find . -name '*Test.kt' | sed 's#^\./##;s#/#.#g;s#\.kt$##')
