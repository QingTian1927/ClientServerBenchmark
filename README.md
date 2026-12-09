# java-client-server-benchmark

Benchmark HTTP và gRPC client–server trong giới hạn server 1 vCPU / 3 GB RAM.

Trạng thái: Milestone 1 (`/health`, `/work`) hoàn thành ngày 30/11/2026. Milestone 2 (CPU workload, thread pool, giới hạn tải) hoàn thành ngày 02/12/2026. Milestone 3 (HTTP client, bộ phát tải, tổng hợp số liệu) hoàn thành ngày 08/12/2026.

## Yêu cầu

JDK 17. Đã kiểm tra trên OpenJDK 17.0.21.1; `scripts/build.sh` dừng với thông báo rõ nếu `javac` cũ hơn 17.

Build bằng Maven qua `./mvnw`, không cần cài Maven. Lần build đầu cần mạng để tải Maven và thư viện (gRPC, Protocol Buffers, JUnit) từ Maven Central.

## Lệnh

```bash
./scripts/test.sh
```

```bash
./scripts/run-server.sh 8080
```

gRPC server (cổng mặc định 50051):

```bash
./scripts/run-grpc-server.sh
```

Số request `/work` chạy cùng lúc mặc định là 2, đổi bằng `-Dwork.maxConcurrent=N` (với container: `JAVA_OPTS`).

Chạy server trong container giới hạn 1 CPU, 3 GB (cần Docker và image `eclipse-temurin:17-jre`):

```bash
./scripts/run-server-limited.sh 8080
```

Chạy tải vào server đang bật (sau khi build): `[rps] [giây] [maxInFlight] [url]`

```bash
java -cp "out/build/classes:out/build/lib/*" com.benchmark.report.BenchmarkMain 100 10
```

gRPC server trong container cùng giới hạn (cổng 50051, `/metrics` ở 8081):

```bash
./scripts/run-grpc-server-limited.sh
```

Gửi bằng gRPC vào gRPC server (kết quả ghi riêng vào `results/benchmark-grpc.csv`):

```bash
java -cp "out/build/classes:out/build/lib/*" com.benchmark.report.BenchmarkMain 100 10 100 grpc://127.0.0.1:50051
```

## Cấu trúc

```
src/main/java/com/benchmark/server/http/   HTTP server
src/main/java/com/benchmark/workload/      Workload (CPU)
src/main/java/com/benchmark/concurrent/    Cấu hình thread pool (bài đào sâu)
src/main/java/com/benchmark/client/        HTTP client (M3)
src/main/java/com/benchmark/report/        Tổng hợp số liệu và chạy benchmark
src/main/java/com/benchmark/metrics/       Số liệu tiến trình (CPU, heap, GC)
src/test/java/com/benchmark/               JUnit 5 tests
scripts/                                   build, test, run
monitoring/                                Prometheus và Grafana chạy bằng Docker
pom.xml, mvnw                              Cấu hình build Maven
lib/                                       JUnit standalone jar (không còn dùng từ khi có Maven)
docs/                                      bài học
```

Dự kiến thêm khi tới milestone:
`com.benchmark.server.grpc` và `src/main/proto` (M6).
Chưa tạo trước package rỗng.

## Tài liệu

- [**Báo cáo tuning** (bản nháp)](docs/TUNING_REPORT.md)
- [Bài M1-01: HTTP Server](docs/lessons/M1-01-http-server.md)
- [Bài M1-02: Exception handling](docs/lessons/M1-02-exception-handling.md)
- [Bài M1-03: Endpoint `/work`](docs/lessons/M1-03-work-endpoint.md)
- [Bài M2-01: Thread và thread pool](docs/lessons/M2-01-thread-pool.md)
- [Bài M2-02: CPU workload](docs/lessons/M2-02-cpu-workload.md)
- [Bài M2-03: Gắn workload vào `/work`](docs/lessons/M2-03-wire-workload.md)
- [Bài M2-04: Quá tải và từ chối sớm](docs/lessons/M2-04-overload.md)
- [Bài M2-05: Đồng bộ hóa](docs/lessons/M2-05-synchronization.md)
- [Bài M2-06: Trạng thái của thread](docs/lessons/M2-06-thread-states.md)
- [Bài M2-07: Thread pool, đào sâu](docs/lessons/M2-07-thread-pool-deep-dive.md)
- [Bài M3-01: HTTP client và phân loại kết quả](docs/lessons/M3-01-http-client.md)
- [Bài M3-02: Gom kết quả và bộ phát tải](docs/lessons/M3-02-load-generator.md)
- [Bài M3-03: Tổng hợp kết quả và percentile](docs/lessons/M3-03-summary.md)
- [Bài M4-01: Ghi báo cáo CSV](docs/lessons/M4-01-csv-report.md)
- [Bài M4-02: Chạy nhiều mức tải, có làm nóng](docs/lessons/M4-02-sweep.md)
- [Bài M4-03: CPU, bộ nhớ, GC của server](docs/lessons/M4-03-server-usage.md)
- [Bài X-01: Prometheus và Grafana](docs/lessons/X-01-prometheus.md)
- [Bài M6-01: gRPC và file `.proto`](docs/lessons/M6-01-grpc.md)
- [Bài M6-02: Service gRPC](docs/lessons/M6-02-grpc-service.md)
- [Bài M6-03: Giới hạn tải và chạy gRPC server](docs/lessons/M6-03-grpc-limit.md)
- [Bài M6-04: Client gRPC](docs/lessons/M6-04-grpc-client.md)
- [Bài WS-01: WebSocket tự viết](docs/lessons/WS-01-websocket.md)
- [Bài V-01: Vert.x, event loop và worker pool](docs/lessons/V-01-vertx.md)
- [Bài K8s-01: chạy server trong Kubernetes (K3s local)](docs/lessons/K8s-01-kubernetes.md)
