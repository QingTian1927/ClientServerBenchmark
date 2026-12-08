#!/usr/bin/env bash
# Compile main sources vào out/build/classes bằng Maven (cấu hình trong pom.xml).
set -euo pipefail
cd "$(dirname "$0")/.."

JAVAC_MAJOR=$(javac -version 2>&1 | sed -E 's/^javac (1\.)?([0-9]+).*/\2/')
if [ "$JAVAC_MAJOR" -lt 17 ]; then
    echo "Cần JDK 17 trở lên, javac hiện tại là phiên bản $JAVAC_MAJOR. Trong tab Terminal này hãy gõ: jdk17" >&2
    exit 1
fi

./mvnw -B -q clean compile
echo "Build OK -> out/build/classes"
