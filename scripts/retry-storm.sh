#!/usr/bin/env bash
# Đo ảnh hưởng của retry lên một server 1 CPU đang quá tải. Mỗi lượt dùng container mới.
#
# Cần: ./scripts/build.sh và docker build -t benchmark-server:dev .
# Dùng:   ./scripts/retry-storm.sh "<kiểu...>" <rps> <số vòng>     (kiểu = maxRetries[:backoffMillis[:budgetPercent[:breakerFailures[:cooldownMillis]]]])
# Ví dụ:  ./scripts/retry-storm.sh "0 3 3:100" 1000 3
set -euo pipefail
cd "$(dirname "$0")/.."

MODES="${1:?thiếu danh sách kiểu retry}"
RATE="${2:?thiếu rps}"
ROUNDS="${3:?thiếu số vòng}"
WARMUP_S=10
MEASURE_S=30
SERVER=bench-retry
PORT=18080
CP="out/build/classes:out/build/lib/*"

mkdir -p results/retry
LOG="results/retry/storm-$(date +%Y%m%d-%H%M%S).log"

cleanup() { docker rm -f "$SERVER" >/dev/null 2>&1 || true; }
trap cleanup EXIT

metric() { curl -s "http://127.0.0.1:$PORT/prometheus" | awk -v n="$1" '$1==n{print $2}'; }

for round in $(seq 1 "$ROUNDS"); do
    for mode in $MODES; do
        retries="${mode%%:*}"
        IFS=: read -r _ backoff budget breaker cooldown <<<"$mode"
        backoff="${backoff:-0}"
        budget="${budget:--1}"
        breaker="${breaker:-0}"
        cooldown="${cooldown:-1000}"
        cleanup
        docker run -d --name "$SERVER" --cpus=1 --memory=3g --memory-swap=3g \
            -p "127.0.0.1:$PORT:8080" benchmark-server:dev >/dev/null
        for _ in $(seq 1 60); do curl -fs "http://127.0.0.1:$PORT/health" >/dev/null 2>&1 && break; sleep 1; done
        java -cp "$CP" com.benchmark.report.BenchmarkMain "$RATE" "$WARMUP_S" 2000 "http://127.0.0.1:$PORT" >/dev/null 2>&1

        done0=$(metric work_completed_total); rej0=$(metric work_rejected_total)
        out=$(java -Dclient.maxRetries="$retries" -Dclient.backoffMillis="$backoff" -Dclient.retryBudgetPercent="$budget" -Dclient.breakerFailures="$breaker" -Dclient.breakerCooldownMillis="$cooldown" -cp "$CP" com.benchmark.report.BenchmarkMain \
            "$RATE" "$MEASURE_S" 2000 "http://127.0.0.1:$PORT" 2>&1)
        done1=$(metric work_completed_total); rej1=$(metric work_rejected_total)

        succ=$(echo "$out" | sed -n 's/.*successRps=\([0-9.]*\).*/\1/p')
        err=$(echo "$out" | sed -n 's/.*(errorRate=\([0-9.]*%\)).*/\1/p')
        errs=$(echo "$out" | grep '^errors:' | sed 's/errors: //' || true)
        lat=$(echo "$out" | grep "latency success" | sed 's/.*: //')
        counts=$(echo "$out" | grep -E '^(maxRetries|breakerFailures)=' | tr '\n' ' ')
        received=$((done1 - done0 + rej1 - rej0))

        line="round=$round $counts successRps=$succ err=$err [$errs]"
        line+=" serverReceivedPerS=$((received / MEASURE_S)) serverRejected=$((rej1 - rej0)) | $lat"
        echo "$line" | tee -a "$LOG"
    done
done
echo "Đã ghi log vào $LOG"
