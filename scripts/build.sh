#!/usr/bin/env bash
# Compile main sources vào out/build/classes. Tạm dùng javac cho tới khi chốt build tool.
set -euo pipefail
cd "$(dirname "$0")/.."

# Phần client (M3) dùng java.net.http.HttpClient nên cần JDK 11 trở lên.
JAVAC_MAJOR=$(javac -version 2>&1 | sed -E 's/^javac (1\.)?([0-9]+).*/\2/')
if [ "$JAVAC_MAJOR" -lt 11 ]; then
    echo "Cần JDK 11 trở lên, javac hiện tại là phiên bản $JAVAC_MAJOR. Trong tab Terminal này hãy gõ: jdk17" >&2
    exit 1
fi

rm -rf out/build
mkdir -p out/build/classes
find src/main/java -name '*.java' > out/build/main-sources.txt
javac -encoding UTF-8 -Xlint:all -d out/build/classes @out/build/main-sources.txt
echo "Build OK -> out/build/classes"
