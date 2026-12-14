#!/usr/bin/env bash
# Chạy HBase standalone trong container riêng, tách khỏi giới hạn 1 CPU của server benchmark.
#
# Cần: HBASE_HOME trỏ tới thư mục đã giải nén của HBase (có bin/hbase), ví dụ
#   export HBASE_HOME=$HOME/hbase-2.6.7
# Gói tải từ https://dlcdn.apache.org/hbase/2.6.7/hbase-2.6.7-bin.tar.gz (khoảng 359 MB),
# kiểm tra bằng checksum sha512 ở https://downloads.apache.org/hbase/2.6.7/.
#
# Tài nguyên cấp cho HBase (ghi lại khi đo): CPUS, MEMORY, HEAP (có thể đổi bằng biến môi trường).
set -euo pipefail

cd "$(dirname "$0")/.."
: "${HBASE_HOME:?Hãy đặt HBASE_HOME tới thư mục HBase đã giải nén}"
[ -x "$HBASE_HOME/bin/hbase" ] || { echo "Không thấy $HBASE_HOME/bin/hbase" >&2; exit 1; }

CPUS="${CPUS:-2}"
MEMORY="${MEMORY:-3g}"
HEAP="${HEAP:-1G}"
NETWORK="${NETWORK:-bench-net}"
CONF_DIR="$PWD/hbase"

docker network inspect "$NETWORK" >/dev/null 2>&1 || docker network create "$NETWORK" >/dev/null
docker rm -f hbase >/dev/null 2>&1 || true

# --memory-swap bằng --memory để container không lén dùng swap.
docker run -d --name hbase --hostname hbase --network "$NETWORK" \
  --cpus="$CPUS" --memory="$MEMORY" --memory-swap="$MEMORY" \
  -p 127.0.0.1:16010:16010 \
  -e HBASE_CONF_DIR=/conf -e HBASE_LOG_DIR=/data/logs -e HBASE_HEAPSIZE="$HEAP" \
  -v "$HBASE_HOME":/opt/hbase:ro -v "$CONF_DIR":/conf:ro -v hbase-data:/data \
  eclipse-temurin:17-jre /opt/hbase/bin/hbase master start >/dev/null

echo "HBase đang khởi động (cpus=$CPUS memory=$MEMORY heap=$HEAP)..."
for _ in $(seq 1 60); do
  if curl -fs http://127.0.0.1:16010/ >/dev/null 2>&1; then
    echo "HBase sẵn sàng. Giao diện: http://127.0.0.1:16010"
    echo "Shell: docker exec -it -e HBASE_CONF_DIR=/conf -e HBASE_LOG_DIR=/tmp/shell-logs hbase /opt/hbase/bin/hbase shell"
    exit 0
  fi
  sleep 2
done
echo "HBase chưa sẵn sàng sau 120 giây. Xem log: docker logs hbase" >&2
exit 1
