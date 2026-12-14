#!/usr/bin/env bash
# Ghi N row vào HBase từ một container client trên cùng mạng Docker rồi in tốc độ và độ trễ của lệnh ghi.
# Cần HBase đang chạy (./scripts/run-hbase.sh). Dùng: ./scripts/hbase-write.sh [số row=5000] [số thread=1] [bucket=4]
# Client chạy trong container vì region server báo địa chỉ bằng tên "hbase", chỉ phân giải được trong mạng Docker.
set -euo pipefail
cd "$(dirname "$0")/.."

COUNT="${1:-5000}"
THREADS="${2:-1}"
BUCKETS="${3:-4}"
IMAGE=benchmark-server:dev
NET=bench-net

docker ps --format '{{.Names}}' | grep -qx hbase || { echo "HBase chưa chạy: ./scripts/run-hbase.sh" >&2; exit 1; }

# Tạo bảng nếu chưa có (chia sẵn region theo bucket 0..3). Shell ở chế độ -n in cả stack trace và thoát lỗi khi
# tạo bảng đã tồn tại, nên phải hỏi "exists" trước.
hbase_shell() {
    docker exec -i -e HBASE_CONF_DIR=/conf -e HBASE_LOG_DIR=/tmp/shell-logs hbase /opt/hbase/bin/hbase shell -n 2>&1
}
if printf "exists 'work'\n" | hbase_shell | grep -q "does not exist"; then
    printf "create 'work','m',SPLITS=>['1','2','3']\n" | hbase_shell | grep -q "Created table" ||
        { echo "Không tạo được bảng work" >&2; exit 1; }
fi

./scripts/build.sh
docker build -q -t "$IMAGE" . >/dev/null
docker run --rm --network "$NET" "$IMAGE" com.benchmark.hbase.HBaseWriteMain hbase "$COUNT" "$THREADS" "$BUCKETS"
