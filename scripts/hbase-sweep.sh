#!/usr/bin/env bash
# Đo HTTP server khi /work ghi một row vào HBase (-Dwork.kind=hbase), thay cho việc đốt CPU.
# Mỗi lượt: khởi động lại server trong container 1 CPU / 3 GB, khởi động nóng 10 giây, đo 30 giây rồi in một dòng gồm
# thành công/giây, lỗi, số request server từ chối, CPU của server và của HBase, GC, tải máy, độ trễ.
# Các giá trị maxConcurrent xen kẽ trong cùng một vòng để nhiễu của máy ảnh hưởng đều lên mọi cấu hình.
#
# Cần HBase đang chạy (./scripts/run-hbase.sh) và đã build (./scripts/build.sh), JDK 17 trên PATH.
# Dùng:   ./scripts/hbase-sweep.sh "<maxConcurrent...>" "<rps...>" <số vòng> ["<cpuset...>"]
# Ví dụ:  ./scripts/hbase-sweep.sh "2 8 32" "4000" 5
# Tham số thứ tư là danh sách cách giới hạn CPU để so sánh xen kẽ: "-" = chỉ --cpus=1 (mặc định), "0" = thêm
# --cpuset-cpus=0 (ghim vào một lõi, không bị cgroup chặn). Ví dụ "- 0" so hai cách trong cùng vòng.
# Log ghi thêm vào results/hbase/sweep-<giờ>.log (thư mục results/ không đưa lên git).
set -euo pipefail
cd "$(dirname "$0")/.."

MCS="${1:?dùng: $0 \"<maxConcurrent...>\" \"<rps...>\" <số vòng>}"
RATES="${2:?thiếu danh sách rps}"
ROUNDS="${3:?thiếu số vòng}"
CPUSETS="${4:--}"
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
# Số liệu nội bộ của HBase qua trang /jmx (cổng 16010, đã mở ra máy): GC của JVM HBase, số lần cuộn WAL, số lần flush MemStore.
jmx_value() {
    curl -s --max-time 5 "http://127.0.0.1:16010/jmx?qry=$1" | sed -n "s/.*\"$2\" *: *\([0-9.]*\).*/\1/p" | head -1
}
hbase_internal() {
    echo "$(jmx_value 'Hadoop:service=HBase,name=JvmMetrics' GcCount) $(jmx_value 'Hadoop:service=HBase,name=JvmMetrics' GcTimeMillis)" \
        "$(jmx_value 'Hadoop:service=HBase,name=RegionServer,sub=WAL' rollRequest)" \
        "$(jmx_value 'Hadoop:service=HBase,name=RegionServer,sub=Server' FlushTime_num_ops)"
}
# Số lần container server bị cgroup chặn CPU (CFS quota 1 CPU): chu kỳ, số chu kỳ bị chặn, tổng micro giây bị chặn.
throttle_stats() {
    docker exec "$SERVER" cat /sys/fs/cgroup/cpu.stat 2>/dev/null |
        awk '$1=="nr_periods"{p=$2} $1=="nr_throttled"{t=$2} $1=="throttled_usec"{u=$2} END{print p+0, t+0, u+0}'
}
# Số liệu thời gian của workload (histogram) đọc từ /prometheus: đếm, tổng giây và số lần nhanh hơn từng ngưỡng.
histogram() {
    curl -s "http://127.0.0.1:$PORT/prometheus" | awk '
        $1=="workload_duration_seconds_count"{c=$2}
        $1=="workload_duration_seconds_sum"{s=$2}
        $1=="workload_duration_seconds_bucket{le=\"0.002\"}"{b2=$2}
        $1=="workload_duration_seconds_bucket{le=\"0.01\"}"{b10=$2}
        $1=="workload_duration_seconds_bucket{le=\"0.05\"}"{b50=$2}
        END{print c, s, b2, b10, b50}'
}

for round in $(seq 1 "$ROUNDS"); do
    for rate in $RATES; do
        for mc in $MCS; do
          for cs in $CPUSETS; do
            cpuset_flag=()
            [ "$cs" = "-" ] || cpuset_flag=(--cpuset-cpus="$cs")
            docker rm -f "$SERVER" >/dev/null 2>&1 || true
            docker run -d --name "$SERVER" --network "$NET" --cpus=1 --memory=3g --memory-swap=3g \
                ${cpuset_flag[@]+"${cpuset_flag[@]}"} \
                -p "127.0.0.1:$PORT:8080" --entrypoint java "$IMAGE" \
                -Dwork.kind=hbase -Dwork.maxConcurrent="$mc" -cp "/app/classes:/app/lib/*" \
                com.benchmark.server.http.ServerMain 8080 >/dev/null
            for _ in $(seq 1 60); do curl -fs "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 1; done

            java -cp "$CP" com.benchmark.report.BenchmarkMain "$rate" "$WARMUP_S" 2000 "http://127.0.0.1:$PORT" >/dev/null 2>&1
            rej0=$(metric work_rejected_total); gcc0=$(metric jvm_gc_count_total)
            gcm0=$(metric jvm_gc_millis_total); cpu0=$(metric process_cpu_millis_total)
            load=$(uptime | sed 's/.*load averages*: //')
            read -r wc0 ws0 wb2_0 wb10_0 wb50_0 <<<"$(histogram)"
            read -r hg0 hgm0 hroll0 hfl0 <<<"$(hbase_internal)"
            read -r cp0 ct0 cu0 <<<"$(throttle_stats)"

            stats=$(mktemp)
            ( while :; do docker stats --no-stream --format '{{.Name}} {{.CPUPerc}}' "$SERVER" hbase >> "$stats" 2>/dev/null; done ) &
            sampler=$!
            out=$(java -cp "$CP" com.benchmark.report.BenchmarkMain "$rate" "$MEASURE_S" 2000 "http://127.0.0.1:$PORT" 2>&1)
            kill "$sampler" 2>/dev/null || true; wait "$sampler" 2>/dev/null || true

            rej1=$(metric work_rejected_total); gcc1=$(metric jvm_gc_count_total)
            gcm1=$(metric jvm_gc_millis_total); cpu1=$(metric process_cpu_millis_total)
            read -r wc1 ws1 wb2_1 wb10_1 wb50_1 <<<"$(histogram)"
            read -r hg1 hgm1 hroll1 hfl1 <<<"$(hbase_internal)"
            read -r cp1 ct1 cu1 <<<"$(throttle_stats)"
            succ=$(echo "$out" | sed -n 's/.*successRps=\([0-9.]*\).*/\1/p')
            err=$(echo "$out" | sed -n 's/.*(errorRate=\([0-9.]*%\)).*/\1/p')
            errs=$(echo "$out" | grep '^errors:' | sed 's/errors: //')
            lat=$(echo "$out" | grep "latency success" | sed 's/.*: //')
            scpu=$(awk -v n="$SERVER" '$1==n{gsub("%","",$2);s+=$2;c++}END{if(c)printf "%.0f",s/c}' "$stats")
            hcpu=$(awk '$1=="hbase"{gsub("%","",$2);s+=$2;c++}END{if(c)printf "%.0f",s/c}' "$stats")
            rm -f "$stats"
            # Chỉ tính trong đoạn đo (sau khởi động nóng): số lần, trung bình, và số lần chậm hơn 2 / 10 / 50 ms.
            wl=$(awk -v c0="$wc0" -v c1="$wc1" -v s0="$ws0" -v s1="$ws1" -v a0="$wb2_0" -v a1="$wb2_1" \
                -v b0="$wb10_0" -v b1="$wb10_1" -v d0="$wb50_0" -v d1="$wb50_1" 'BEGIN{
                n=c1-c0; printf "workloadCalls=%d meanMs=%.3f over2ms=%d over10ms=%d over50ms=%d",
                n, (n>0 ? (s1-s0)*1000/n : 0), n-(a1-a0), n-(b1-b0), n-(d1-d0)}')

            line="round=$round mc=$mc cpuset=$cs offered=$rate successRps=$succ err=$err [$errs] rejectedByServer=$((rej1 - rej0))"
            line+=" serverCpuMsPerSec=$(((cpu1 - cpu0) / MEASURE_S)) serverCPU=${scpu}% hbaseCPU=${hcpu}%"
            line+=" $wl"
            line+=" cgPeriods=$((cp1 - cp0)) cgThrottled=$((ct1 - ct0)) cgThrottledMs=$(((cu1 - cu0) / 1000))"
            line+=" hbaseGcCount=$((hg1 - hg0)) hbaseGcMs=$((hgm1 - hgm0)) walRolls=$((hroll1 - hroll0)) hbaseFlushes=$((hfl1 - hfl0))"
            line+=" gcCount=$((gcc1 - gcc0)) gcMs=$((gcm1 - gcm0)) hostLoad=[$load] | $lat"
            echo "$line" | tee -a "$LOG"
          done
        done
    done
done
echo "Đã ghi log vào $LOG"
