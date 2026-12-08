#!/usr/bin/env bash
# Build, compile test và chạy toàn bộ JUnit 5 test.
set -euo pipefail
cd "$(dirname "$0")/.."

./scripts/build.sh
./mvnw -B test
