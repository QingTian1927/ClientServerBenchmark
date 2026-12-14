#!/usr/bin/env bash
# Đo HTTP server khi /work ghi một row vào HBase (-Dwork.kind=hbase), thay cho việc đốt CPU.
# Mỗi lượt: khởi động lại server trong container 1 CPU / 3 GB, khởi động nóng 10 giây, đo 30 giây rồi in một dòng gồm
# thành công/giây, lỗi, số request server từ chối, CPU của server và của HBase, GC, tải máy, độ trễ.
# Các giá trị maxConcurrent xen kẽ trong cùng một vòng để nhiễu của máy ảnh hưởng đều lên mọi cấu hình.
#
# Cần HBase đang chạy (./scripts/run-hbase.sh) và đã build (./scripts/build.sh), JDK 17 trên PATH.
# Dùng:   ./scripts/hbase-sweep.sh "<maxConcurrent...>" "<rps...>" <số vòng>
# Ví dụ:  ./scripts/hbase-sweep.sh "2 8 32" "4000" 5
# Log ghi thêm vào results/hbase/sweep-<giờ>.log (thư mục results/ không đưa lên git).
set -euo pipefail
cd "$(dirname "$0")/.."

MCS="${1:?dùng: $0 \"<maxConcurrent...>\" \"<rps...>\" <số vòng>}"
RATES="${2:?thiếu danh sách rps}"
ROUNDS="${3:?thiếu số vòng}"
IMAGE=benchmark-server:dev
NET=bench-net
SERVER=bench-http-hbase
PORT=18080
CP="out/build/classes:out/build/lib/*"
WARMUP_S=10
MEASURE_S=30

docker ps --format '{{.Names}}' | grep -qx hbase || { echo "HBase chưa chạy: ./scripts/run-hbase.sh" >&2; exit 1; }
./scripts/build.sh >/dev/null
docker build -q -t "$IMAGE" . >/dev/null

# Tạo bảng nếu chưa có. Shell chế độ -n in cả stack trace khi tạo bảng đã tồn tại, nên hỏi "exists" trước.
hbase_shell() {
    docker exec -i -e HBASE_CONF_DIR=/conf -e HBASE_LOG_DIR=/tmp/shell-logs hbase /opt/hbase/bin/hbase shell -n 2>&1
}
if printf "exists 'work'\n" | hbase_shell | grep -q "does not exist"; then
    printf "create 'work','m',SPLITS=>['1','2','3']\n" | hbase_shell | grep -q "Created table" ||
        { echo "Không tạo được bảng work" >&2; exit 1; }
fi

mkdir -p results/hbase
LOG="results/hbase/sweep-$(date +%Y%m%d-%H%M%S).log"
trap 'docker rm -f "$SERVER" >/dev/null 2>&1 || true; kill $(jobs -p) 2>/dev/null || true' EXIT

metric() { curl -s "http://127.0.0.1:$PORT/prometheus" | awk -v k="$1" '$1==k{print $2}'; }

for round in $(seq 1 "$ROUNDS"); do
    for rate in $RATES; do
        for mc in $MCS; do
            docker rm -f "$SERVER" >/dev/null 2>&1 || true
            docker run -d --name "$SERVER" --network "$NET" --cpus=1 --memory=3g --memory-swap=3g \
                -p "127.0.0.1:$PORT:8080" --entrypoint java "$IMAGE" \
                -Dwork.kind=hbase -Dwork.maxConcurrent="$mc" -cp "/app/classes:/app/lib/*" \
                com.benchmark.server.http.ServerMain 8080 >/dev/null
            for _ in $(seq 1 60); do curl -fs "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 1; done

            java -cp "$CP" com.benchmark.report.BenchmarkMain "$rate" "$WARMUP_S" 2000 "http://127.0.0.1:$PORT" >/dev/null 2>&1
            rej0=$(metric work_rejected_total); gcc0=$(metric jvm_gc_count_total)
            gcm0=$(metric jvm_gc_millis_total); cpu0=$(metric process_cpu_millis_total)
            load=$(uptime | sed 's/.*load averages*: //')

            stats=$(mktemp)
            ( while :; do docker stats --no-stream --format '{{.Name}} {{.CPUPerc}}' "$SERVER" hbase >> "$stats" 2>/dev/null; done ) &
            sampler=$!
            out=$(java -cp "$CP" com.benchmark.report.BenchmarkMain "$rate" "$MEASURE_S" 2000 "http://127.0.0.1:$PORT" 2>&1)
            kill "$sampler" 2>/dev/null || true; wait "$sampler" 2>/dev/null || true

            rej1=$(metric work_rejected_total); gcc1=$(metric jvm_gc_count_total)
            gcm1=$(metric jvm_gc_millis_total); cpu1=$(metric process_cpu_millis_total)
            succ=$(echo "$out" | sed -n 's/.*successRps=\([0-9.]*\).*/\1/p')
            err=$(echo "$out" | sed -n 's/.*(errorRate=\([0-9.]*%\)).*/\1/p')
            errs=$(echo "$out" | grep '^errors:' | sed 's/errors: //')
            lat=$(echo "$out" | grep "latency success" | sed 's/.*: //')
            scpu=$(awk -v n="$SERVER" '$1==n{gsub("%","",$2);s+=$2;c++}END{if(c)printf "%.0f",s/c}' "$stats")
            hcpu=$(awk '$1=="hbase"{gsub("%","",$2);s+=$2;c++}END{if(c)printf "%.0f",s/c}' "$stats")
            rm -f "$stats"

            line="round=$round mc=$mc offered=$rate successRps=$succ err=$err [$errs] rejectedByServer=$((rej1 - rej0))"
            line+=" serverCpuMsPerSec=$(((cpu1 - cpu0) / MEASURE_S)) serverCPU=${scpu}% hbaseCPU=${hcpu}%"
            line+=" gcCount=$((gcc1 - gcc0)) gcMs=$((gcm1 - gcm0)) hostLoad=[$load] | $lat"
            echo "$line" | tee -a "$LOG"
        done
    done
done
echo "Đã ghi log vào $LOG"
