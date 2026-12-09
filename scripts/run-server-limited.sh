#!/usr/bin/env bash
# Build rồi chạy HTTP server trong container bị giới hạn 1 CPU, 3 GB. Dùng: ./scripts/run-server-limited.sh [port]
# Thêm tham số JVM qua biến JAVA_OPTS, ví dụ: JAVA_OPTS="-Dsun.net.httpserver.nodelay=true"
# CPUSET=0 ghim thêm container vào một lõi, dùng để thí nghiệm ảnh hưởng của việc bị chặn CPU (throttle).
set -euo pipefail
cd "$(dirname "$0")/.."

PORT="${1:-8080}"
IMAGE="${IMAGE:-eclipse-temurin:17-jre}"

if ! docker info >/dev/null 2>&1; then
    echo "Docker chưa chạy. Hãy mở Docker Desktop rồi thử lại." >&2
    exit 1
fi
if ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
    echo "Chưa có image $IMAGE trên máy. Tải một lần bằng: docker pull $IMAGE" >&2
    exit 1
fi

./scripts/build.sh
# --memory-swap bằng --memory để container không được dùng thêm swap.
exec docker run --rm --init --name benchmark-server \
    --cpus=1 --memory=3g --memory-swap=3g ${CPUSET:+--cpuset-cpus="$CPUSET"} \
    -p "127.0.0.1:$PORT:8080" \
    -v "$PWD/out/build/classes:/app:ro" \
    "$IMAGE" java ${JAVA_OPTS:-} -cp /app com.benchmark.server.http.ServerMain 8080
