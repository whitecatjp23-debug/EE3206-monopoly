#!/usr/bin/env bash
# Compile and run model tests and focused JavaFX integration regressions.
# No JUnit is required: tests use explicit assertions.
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="$DIR/out/test-classes"
JFX="${JAVAFX_LIB:-$DIR/lib/javafx}"
mkdir -p "$OUT"

compile_flags=(--release 21 --module-path "$JFX" --add-modules javafx.controls,javafx.swing -cp "$DIR/lib/*" -d "$OUT")
echo "Compiling application and tests..."
SOURCES=()
while IFS= read -r -d '' source; do SOURCES+=("$source"); done < <(find "$DIR/src/main/java" "$DIR/src/test/java" -name '*.java' -print0)
javac "${compile_flags[@]}" "${SOURCES[@]}"

echo "Running tests..."
java --module-path "$JFX" --add-modules javafx.controls,javafx.swing -cp "$OUT" monopoly.test.AllTests
java --module-path "$JFX" --add-modules javafx.controls,javafx.swing -cp "$OUT" oopgroup.MonopolyIntegrationRegressionTests
