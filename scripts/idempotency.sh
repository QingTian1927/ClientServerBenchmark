#!/usr/bin/env bash
# Đo ghi trùng khi client gọi lại sau timeout: server ghi một row vào HBase cho mỗi lần xử lý.
# Hạ timeout của client xuống thấp để một phần request bị timeout dù server vẫn ghi xong (mô phỏng mất phản hồi),
# rồi so số row trong HBase với số request client đã gửi, khi KHÔNG và khi CÓ gửi mã Idempotency-Key.
# Mỗi lượt: xoá bảng work, server mới, khởi động nóng 10 giây (đếm row sau đó làm mốc), đo 30 giây, chờ 5 giây cho
# các lần ghi còn dang dở xong, rồi đếm row; số row của lượt đo là hiệu hai lần đếm. Hai chế độ xen kẽ trong cùng một vòng.
#
# Cần HBase đang chạy (container hbase), đã build (./scripts/build.sh) và docker build -t benchmark-server:dev .
# Dùng:   ./scripts/idempotency.sh <timeoutMillis> <rps> <số vòng> [maxRetries]
# Ví dụ:  ./scripts/idempotency.sh 15 500 3
set -euo pipefail
cd "$(dirname "$0")/.."

TIMEOUT_MS="${1:?thiếu timeoutMillis}"
RATE="${2:?thiếu rps}"
ROUNDS="${3:?thiếu số vòng}"
RETRIES="${4:-3}"
IMAGE=benchmark-server:dev
NET=bench-net
SERVER=bench-idem
PORT=18080
CP="out/build/classes:out/build/lib/*"
WARMUP_S=10
MEASURE_S=30
MC=8

docker ps --format '{{.Names}}' | grep -qx hbase || { echo "HBase chưa chạy: docker start hbase" >&2; exit 1; }

hbase_shell() {
    docker exec -i -e HBASE_CONF_DIR=/conf -e HBASE_LOG_DIR=/tmp/shell-logs hbase /opt/hbase/bin/hbase shell -n 2>&1
}
if printf "exists 'work'\n" | hbase_shell | grep -q "does not exist"; then
    printf "create 'work','m',SPLITS=>['1','2','3']\n" | hbase_shell | grep -q "Created table" ||
        { echo "Không tạo được bảng work" >&2; exit 1; }
fi

count_rows() {
    printf "count 'work'\n" | hbase_shell | grep -oE '[0-9]+ row\(s\)' | tail -1 | awk '{print $1}'
}

mkdir -p results/idempotency
LOG="results/idempotency/run-$(date +%Y%m%d-%H%M%S).log"
trap 'docker rm -f "$SERVER" >/dev/null 2>&1 || true' EXIT

for round in $(seq 1 "$ROUNDS"); do
    for mode in off on; do
        docker rm -f "$SERVER" >/dev/null 2>&1 || true
        # Xoá bảng TRƯỚC khi khởi động server: kết nối đang chạy mà bị xoá bảng sẽ trả 500 một lúc vì cache region cũ.
        printf "truncate_preserve 'work'\n" | hbase_shell | grep -qiE "error|exception" && { echo "truncate lỗi" >&2; exit 1; }
        docker run -d --name "$SERVER" --network "$NET" --cpus=1 --memory=3g --memory-swap=3g \
            -p "127.0.0.1:$PORT:8080" --entrypoint java "$IMAGE" \
            -Dwork.kind=hbase -Dwork.maxConcurrent="$MC" -cp "/app/classes:/app/lib/*" \
            com.benchmark.server.http.ServerMain 8080 >/dev/null
        for _ in $(seq 1 60); do curl -fs "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 1; done

        java -Dclient.timeoutMillis=2000 -cp "$CP" com.benchmark.report.BenchmarkMain "$RATE" "$WARMUP_S" 2000 "http://127.0.0.1:$PORT" >/dev/null 2>&1
        sleep 3
        before=$(count_rows)

        idem=false; [ "$mode" = on ] && idem=true
        out=$(java -Dclient.timeoutMillis="$TIMEOUT_MS" -Dclient.maxRetries="$RETRIES" -Dclient.idempotent="$idem" -Dclient.idBase=100000000 \
            -cp "$CP" com.benchmark.report.BenchmarkMain "$RATE" "$MEASURE_S" 2000 "http://127.0.0.1:$PORT" 2>&1)
        sleep 5
        rows=$(( $(count_rows) - before ))

        counts=$(echo "$out" | grep '^maxRetries=')
        sent=$(echo "$counts" | sed -n 's/.* sent=\([0-9]*\).*/\1/p')
        attempts=$(echo "$counts" | sed -n 's/.* attempts=\([0-9]*\).*/\1/p')
        succ=$(echo "$out" | sed -n 's/.*successRps=\([0-9.]*\).*/\1/p')
        err=$(echo "$out" | sed -n 's/.*(errorRate=\([0-9.]*%\)).*/\1/p')
        errs=$(echo "$out" | grep '^errors:' | sed 's/errors: //' || true)
        line="round=$round idempotent=$idem timeoutMs=$TIMEOUT_MS offered=$RATE sent=$sent attempts=$attempts rows=$rows"
        line+=" rowsMinusSent=$((rows - sent)) successRps=$succ err=$err [$errs]"
        echo "$line" | tee -a "$LOG"
    done
done
echo "Đã ghi log vào $LOG"
