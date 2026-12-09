#!/usr/bin/env bash
# Mở N kết nối WebSocket im lặng vào server echo (1 CPU, 3 GB) và đo số thread, bộ nhớ, độ trễ, đợt gửi đồng loạt.
# Dùng: ./scripts/ws-connections.sh <thread|vertx> [số kết nối, mặc định 1000]
# Server và client là hai container trên cùng mạng Docker, không đi qua cổng mở ra máy chủ (đường đó nghẽn khi có
# hàng nghìn kết nối cùng lúc, đã gặp khi đo).
set -euo pipefail
cd "$(dirname "$0")/.."

KIND="${1:?dùng: $0 <thread|vertx> [N]}"
N="${2:-1000}"
IMAGE=benchmark-server:dev
NET=bench-net
SERVER=benchmark-conn
CLIENT=benchmark-conn-client

case "$KIND" in
    thread) MAIN=com.benchmark.server.ws.EchoWebSocketServer; OPTS="-Dws.bind=0.0.0.0 -Dws.backlog=4096" ;;
    vertx)  MAIN=com.benchmark.server.vertx.VertxWebSocketServer; OPTS="" ;;
    *) echo "loại server phải là thread hoặc vertx" >&2; exit 1 ;;
esac

./scripts/build.sh
docker build -q -t "$IMAGE" . >/dev/null
docker network create "$NET" >/dev/null 2>&1 || true
docker rm -f "$SERVER" "$CLIENT" >/dev/null 2>&1 || true

docker run -d --rm --init --name "$SERVER" --network "$NET" --cpus=1 --memory=3g --memory-swap=3g \
    --entrypoint java "$IMAGE" $OPTS -cp "/app/classes:/app/lib/*" "$MAIN" 8090 >/dev/null
trap 'docker rm -f "$SERVER" "$CLIENT" >/dev/null 2>&1 || true' EXIT
sleep 4

stat() { docker exec "$SERVER" sh -c 'p=$(pgrep java | head -1); echo "$(ls /proc/$p/task | wc -l) $(cat /sys/fs/cgroup/memory.current)"'; }
read -r T0 M0 <<<"$(stat)"

docker run -d --name "$CLIENT" --network "$NET" "$IMAGE" com.benchmark.client.WsConnectionsMain \
    "ws://$SERVER:8090" "$N" 300 8 >/dev/null
for _ in $(seq 1 600); do
    docker logs "$CLIENT" 2>&1 | grep -q HOLDING && break
    [ "$(docker inspect -f '{{.State.Running}}' "$CLIENT")" = true ] || break
    sleep 0.5
done
sleep 3
read -r T1 M1 <<<"$(stat)"
while [ "$(docker inspect -f '{{.State.Running}}' "$CLIENT")" = true ]; do sleep 1; done

echo "$KIND N=$N  thread của server: $T0 -> $T1  bộ nhớ cgroup: $((M0 / 1048576)) MB -> $((M1 / 1048576)) MB"
docker logs "$CLIENT" 2>&1 | grep -v '^HOLDING'
