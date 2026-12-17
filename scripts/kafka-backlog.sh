#!/usr/bin/env bash
# Đo hàng đợi Kafka khi tải vào nhanh hơn tốc độ sink xử lý: tải <rps> trong <giây> giây vào server (bỏ message vào
# Kafka), sink bị làm chậm (mỗi message đốt <workMillis> ms CPU, container 1 CPU) nên chỉ xử lý khoảng 1000/workMillis
# message mỗi giây. Cứ 15 giây lấy mẫu: lag (số message trong Kafka mà sink chưa commit) và tuổi của message sink đang
# xử lý. Sau khi tải dừng, tiếp tục lấy mẫu tới khi lag về 0 (tối đa <maxDrain> giây).
#
# Cần HBase và Kafka đang chạy, đã build và docker build -t benchmark-server:dev .
# Dùng:   ./scripts/kafka-backlog.sh <rps> <giây tải> [workMillis=5] [maxDrain=3600] [maxConcurrent=32]
# Ví dụ:  ./scripts/kafka-backlog.sh 1000 600
# Log: results/kafka/backlog-<giờ>.log (thư mục results/ không đưa lên git).
set -euo pipefail
cd "$(dirname "$0")/.."

RATE="${1:?thiếu rps}"
LOAD_S="${2:?thiếu số giây tải}"
WORK_MS="${3:-5}"
MAX_DRAIN="${4:-3600}"
MC="${5:-32}"
IMAGE=benchmark-server:dev
NET=bench-net
SERVER=bench-kafka-http
SINK=bench-sink
PORT=18080
CP="out/build/classes:out/build/lib/*"
KAFKA_BIN=/opt/kafka/bin
SAMPLE_S=15

docker ps --format '{{.Names}}' | grep -qx hbase || { echo "HBase chưa chạy" >&2; exit 1; }
docker ps --format '{{.Names}}' | grep -qx kafka || { echo "Kafka chưa chạy" >&2; exit 1; }

hbase_shell() {
    docker exec -i -e HBASE_CONF_DIR=/conf -e HBASE_LOG_DIR=/tmp/shell-logs hbase /opt/hbase/bin/hbase shell -n 2>&1
}
lag() {
    docker exec kafka $KAFKA_BIN/kafka-consumer-groups.sh --bootstrap-server kafka:9092 --describe --group "$1" 2>/dev/null |
        awk -v t="$2" '$2==t && $6 ~ /^[0-9]+$/ {s+=$6; n++} END{if(n) print s+0; else print -1}'
}
# "written=N ageMs=M" từ dòng log cuối của sink.
sink_state() { docker logs --tail 3 "$SINK" 2>&1 | grep "sink: written" | tail -1 | sed 's/sink: //'; }

mkdir -p results/kafka
LOG="results/kafka/backlog-$(date +%Y%m%d-%H%M%S).log"
trap 'docker rm -f "$SERVER" "$SINK" >/dev/null 2>&1 || true; kill $(jobs -p) 2>/dev/null || true' EXIT

printf "truncate_preserve 'work'\n" | hbase_shell | grep -qiE "error|exception" && { echo "truncate lỗi" >&2; exit 1; }
topic="work-$(date +%s)"; group="g-$topic"
docker exec kafka $KAFKA_BIN/kafka-topics.sh --bootstrap-server kafka:9092 --create --topic "$topic" \
    --partitions 3 --replication-factor 1 >/dev/null 2>&1
docker rm -f "$SERVER" "$SINK" >/dev/null 2>&1 || true
docker run -d --name "$SINK" --network "$NET" --cpus=1 --memory=1g --entrypoint java "$IMAGE" \
    -Dkafka.topic="$topic" -Dkafka.group="$group" -Dsink.workMillis="$WORK_MS" -cp "/app/classes:/app/lib/*" \
    com.benchmark.kafka.KafkaSinkMain >/dev/null
docker run -d --name "$SERVER" --network "$NET" --cpus=1 --memory=3g --memory-swap=3g \
    -p "127.0.0.1:$PORT:8080" --entrypoint java "$IMAGE" \
    -Dwork.kind=kafka -Dkafka.topic="$topic" -Dwork.maxConcurrent="$MC" -cp "/app/classes:/app/lib/*" \
    com.benchmark.server.http.ServerMain 8080 >/dev/null
for _ in $(seq 1 60); do curl -fs "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 1; done

# Khởi động nóng nhẹ (200 RPS trong 5 giây = 1.000 message), chờ sink xử lý hết trước khi bắt đầu đo.
java -cp "$CP" com.benchmark.report.BenchmarkMain 200 5 2000 "http://127.0.0.1:$PORT" >/dev/null 2>&1
for _ in $(seq 1 120); do [ "$(lag "$group" "$topic")" = 0 ] && break; sleep 1; done

echo "# rate=$RATE loadSeconds=$LOAD_S workMillis=$WORK_MS maxConcurrent=$MC topic=$topic" | tee -a "$LOG"
echo "# elapsedSeconds lag sinkState" | tee -a "$LOG"
start=$(date +%s)
java -cp "$CP" com.benchmark.report.BenchmarkMain "$RATE" "$LOAD_S" 2000 "http://127.0.0.1:$PORT" > "$LOG.client" 2>&1 &
client=$!

loadEnd=""
lagEnd=""
while kill -0 "$client" 2>/dev/null; do
    sleep "$SAMPLE_S"
    now=$(( $(date +%s) - start ))
    echo "$now $(lag "$group" "$topic") $(sink_state)" | tee -a "$LOG"
done
loadEnd=$(( $(date +%s) - start ))
lagEnd=$(lag "$group" "$topic")
curl -s "http://127.0.0.1:$PORT/prometheus" > "$LOG.prom" || true
echo "# tải dừng sau ~${loadEnd}s; lag ngay sau khi tải dừng = $lagEnd" | tee -a "$LOG"

drainStart=$(date +%s)
while :; do
    cur=$(lag "$group" "$topic")
    now=$(( $(date +%s) - start ))
    echo "$now $cur $(sink_state)" | tee -a "$LOG"
    [ "$cur" = 0 ] && break
    [ $(( $(date +%s) - drainStart )) -ge "$MAX_DRAIN" ] && { echo "# dừng: quá $MAX_DRAIN giây mà lag chưa về 0" | tee -a "$LOG"; break; }
    sleep "$SAMPLE_S"
done
echo "# drainSeconds=$(( $(date +%s) - drainStart ))" | tee -a "$LOG"
sleep 3
docker logs "$SERVER" > "$LOG.server" 2>&1 || true
docker logs "$SINK" > "$LOG.sink" 2>&1 || true
echo "# client:" | tee -a "$LOG"
grep -E "successRps|errors:|latency success|^maxRetries=" "$LOG.client" | tee -a "$LOG"
echo "Đã ghi log vào $LOG"
