#!/usr/bin/env bash
# Build rồi chạy gRPC server trong container giới hạn 1 CPU, 3 GB.
# Dùng: ./scripts/run-grpc-server-limited.sh [port] [cổng metrics]
set -euo pipefail
cd "$(dirname "$0")/.."

PORT="${1:-50051}"
METRICS_PORT="${2:-8081}"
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
exec docker run --rm --init --name benchmark-grpc-server \
    --cpus=1 --memory=3g --memory-swap=3g \
    -p "127.0.0.1:$PORT:50051" -p "127.0.0.1:$METRICS_PORT:8081" \
    -v "$PWD/out/build:/app:ro" \
    "$IMAGE" java ${JAVA_OPTS:-} -cp "/app/classes:/app/lib/*" com.benchmark.server.grpc.GrpcServerMain 50051
