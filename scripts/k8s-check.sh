#!/usr/bin/env bash
# Áp k8s/server.yaml vào cluster k3d, rồi kiểm tra: lên được, đúng giới hạn cgroup, trả lời đúng.
# Dùng: ./scripts/k8s-check.sh   (cần: k3d cluster "benchmark", image benchmark-server:dev đã nạp)
set -uo pipefail
cd "$(dirname "$0")/.."
CTX="${KUBE_CONTEXT:-k3d-benchmark}"
K="kubectl --context $CTX"
FILE="${1:-k8s/server.yaml}"
fail() { echo "FAIL: $*" >&2; exit 1; }

$K apply -f "$FILE" || fail "kubectl apply bị từ chối (xem lỗi phía trên)"
$K rollout status deploy/benchmark-server --timeout=90s || {
    $K get pods -l app=benchmark-server
    fail "server không sẵn sàng trong 90 giây (thử: $K describe pod -l app=benchmark-server)"
}

POD=$($K get pod -l app=benchmark-server -o name | head -1)
CPU=$($K exec "$POD" -- cat /sys/fs/cgroup/cpu.max)
MEM=$($K exec "$POD" -- cat /sys/fs/cgroup/memory.max)
[ "$CPU" = "100000 100000" ] || fail "cpu.max = '$CPU', cần '100000 100000' (1 CPU)"
[ "$MEM" = "3221225472" ] || fail "memory.max = '$MEM', cần 3221225472 (3 GiB)"
echo "OK  giới hạn: cpu.max=$CPU memory.max=$MEM"

$K port-forward svc/benchmark-server 18090:80 >/dev/null 2>&1 &
PF=$!
trap 'kill $PF 2>/dev/null' EXIT
for _ in $(seq 1 20); do curl -s -m 1 http://127.0.0.1:18090/health >/dev/null && break; sleep 0.5; done
H=$(curl -s -m 3 http://127.0.0.1:18090/health)
W=$(curl -s -m 3 'http://127.0.0.1:18090/work')
[ "$H" = '{"status":"UP"}' ] || fail "/health trả '$H'"
[ "$W" = '{"durationMs":5}' ] || fail "/work trả '$W'"
echo "OK  /health và /work qua Service"
echo "PASS"
