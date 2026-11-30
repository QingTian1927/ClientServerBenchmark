#!/usr/bin/env bash
# Build, compile test và chạy toàn bộ JUnit 5 test.
set -euo pipefail
cd "$(dirname "$0")/.."

JUNIT=lib/junit-platform-console-standalone-1.10.2.jar

./scripts/build.sh
mkdir -p out/build/test-classes
find src/test/java -name '*.java' > out/build/test-sources.txt
javac -encoding UTF-8 -cp "out/build/classes:$JUNIT" -d out/build/test-classes @out/build/test-sources.txt
java -jar "$JUNIT" execute --disable-banner --fail-if-no-tests \
    --class-path out/build/classes:out/build/test-classes \
    --scan-class-path out/build/test-classes
