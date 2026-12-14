#!/usr/bin/env bash
# Đo /work (CPU 5 ms) khi chạy nhiều bản server 1 CPU trong k3s. Client chạy trong một Pod riêng và gọi thẳng
# Service benchmark-server, nên kube-proxy chia kết nối giữa các bản.
#
# Cần: ./scripts/build.sh, docker build, k3d image import, kubectl apply -f k8s/server.yaml
# Dùng:   ./scripts/k8s-scale.sh "<số bản...>" <rps> <số vòng> ["<đường đi...>"]
# Ví dụ:  ./scripts/k8s-scale.sh "6 8" 1000 3 "svc traefik"
# Đường đi: svc = gọi thẳng Service (kube-proxy chia theo kết nối, L4); traefik = qua Ingress (chia theo
# request, L7; cần kubectl apply -f k8s/ingress.yaml). Mặc định chỉ đo svc.
set -euo pipefail
cd "$(dirname "$0")/.."

REPLICAS="${1:?thiếu danh sách số bản}"
RATE="${2:?thiếu rps}"
ROUNDS="${3:?thiếu số vòng}"
ROUTES="${4:-svc}"
WARMUP_S=15
MEASURE_S=30
APP=benchmark-server
LOADGEN=loadgen
NODE=k3d-benchmark-server-0

mkdir -p results/k8s
LOG="results/k8s/scale-$(date +%Y%m%d-%H%M%S).log"

cleanup() { kubectl delete pod "$LOADGEN" --ignore-not-found --wait=false >/dev/null 2>&1 || true; }
trap cleanup EXIT

kubectl delete pod "$LOADGEN" --ignore-not-found >/dev/null
kubectl run "$LOADGEN" --image=benchmark-server:dev --image-pull-policy=Never --restart=Never \
    --command -- sleep 3600 >/dev/null
kubectl wait --for=condition=Ready "pod/$LOADGEN" --timeout=60s >/dev/null

load() { # <giây>
    kubectl exec "$LOADGEN" -- java -cp '/app/classes:/app/lib/*' com.benchmark.report.BenchmarkMain \
        "$RATE" "$1" 2000 "$TARGET" 2>&1
}

pods() {
    kubectl get pods -l "app=$APP" --field-selector=status.phase=Running -o name | sed 's|pod/||' | sort
}

# Mỗi dòng: <pod> <work_completed_total> <work_rejected_total> <process_cpu_millis_total>
counters() {
    for pod in $(pods); do
        kubectl get --raw "/api/v1/namespaces/default/pods/$pod:8080/proxy/prometheus" | awk -v p="$pod" '
            $1=="work_completed_total"{c=$2} $1=="work_rejected_total"{r=$2} $1=="process_cpu_millis_total"{m=$2}
            END{print p, c+0, r+0, m+0}'
    done
}

# CPU của Traefik tính theo % một lõi (100 = một lõi), lấy từ container runtime trong node.
traefik_cpu() {
    docker exec "$NODE" crictl stats 2>/dev/null | awk '$2=="traefik"{print $3}'
}

for round in $(seq 1 "$ROUNDS"); do
    for n in $REPLICAS; do
        kubectl scale deployment "$APP" --replicas="$n" >/dev/null
        kubectl rollout status deployment "$APP" --timeout=180s >/dev/null
        # Đợi các Pod thừa (đang tắt) biến mất để không còn nhận kết nối.
        for _ in $(seq 1 60); do
            [ "$(kubectl get pods -l "app=$APP" -o name | wc -l | tr -d ' ')" = "$n" ] && break
            sleep 1
        done

        for route in $ROUTES; do
        case "$route" in
            svc) TARGET="http://$APP" ;;
            traefik) TARGET="http://traefik.kube-system" ;;
            *) echo "đường đi không hợp lệ: $route" >&2; exit 2 ;;
        esac
        load "$WARMUP_S" >/dev/null
        before=$(mktemp)
        after=$(mktemp)
        stats=$(mktemp)
        tstats=$(mktemp)
        counters >"$before"
        ( while :; do
            docker stats --no-stream --format '{{.CPUPerc}}' "$NODE" >>"$stats" 2>/dev/null
            traefik_cpu >>"$tstats"
        done ) &
        sampler=$!
        out=$(load "$MEASURE_S")
        kill "$sampler" 2>/dev/null || true
        wait "$sampler" 2>/dev/null || true
        counters >"$after"

        succ=$(echo "$out" | sed -n 's/.*successRps=\([0-9.]*\).*/\1/p')
        err=$(echo "$out" | sed -n 's/.*(errorRate=\([0-9.]*%\)).*/\1/p')
        errs=$(echo "$out" | grep '^errors:' | sed 's/errors: //' || true)
        lat=$(echo "$out" | grep "latency success" | sed 's/.*: //')
        ncpu=$(awk '{gsub("%","");s+=$1;c++}END{if(c)printf "%.0f",s/c}' "$stats")
        tcpu=$(awk '{s+=$1;c++}END{if(c)printf "%.0f",s/c}' "$tstats")
        perpod=$(awk -v secs="$MEASURE_S" 'NR==FNR{c[$1]=$2;r[$1]=$3;m[$1]=$4;next}
            {done_=$2-c[$1]; rej=$3-r[$1]; cpu=($4-m[$1])/secs; printf "%s%d/%d/%.0f", sep, done_, rej, cpu; sep=" "}' \
            "$before" "$after")
        rm -f "$before" "$after" "$stats" "$tstats"

        line="round=$round replicas=$n route=$route offered=$RATE successRps=$succ err=$err [$errs] nodeCPU=${ncpu}% traefikCPU=${tcpu}%"
        line+=" perPod(done/rejected/cpuMsPerSec)=[$perpod] | $lat"
        echo "$line" | tee -a "$LOG"
        done
    done
done
echo "Đã ghi log vào $LOG"
