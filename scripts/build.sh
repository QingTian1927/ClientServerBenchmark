#!/usr/bin/env bash
# Compile main sources vào out/build/classes. Tạm dùng javac cho tới khi chốt build tool.
set -euo pipefail
cd "$(dirname "$0")/.."

rm -rf out/build
mkdir -p out/build/classes
find src/main/java -name '*.java' > out/build/main-sources.txt
javac -encoding UTF-8 -Xlint:all -d out/build/classes @out/build/main-sources.txt
echo "Build OK -> out/build/classes"
