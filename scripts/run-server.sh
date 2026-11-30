#!/usr/bin/env bash
# Build rồi chạy HTTP server. Dùng: ./scripts/run-server.sh [port]
set -euo pipefail
cd "$(dirname "$0")/.."

./scripts/build.sh
exec java -cp out/build/classes com.benchmark.server.http.ServerMain "$@"
