#!/usr/bin/env bash
# Build rồi chạy gRPC server. Dùng: ./scripts/run-grpc-server.sh [port]
set -euo pipefail
cd "$(dirname "$0")/.."

./scripts/build.sh
# gRPC cần thêm thư viện lúc chạy: chép các jar ra một thư mục rồi đưa vào classpath.
./mvnw -B -q dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=out/build/lib
exec java ${JAVA_OPTS:-} -cp "out/build/classes:out/build/lib/*" com.benchmark.server.grpc.GrpcServerMain "$@"
