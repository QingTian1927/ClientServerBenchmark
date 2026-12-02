# java-client-server-benchmark

Benchmark HTTP và gRPC client–server trong giới hạn server 1 vCPU / 3 GB RAM.

Trạng thái: Milestone 1 (`/health`, `/work`) hoàn thành ngày 30/11/2026. Milestone 2 (CPU workload, thread pool, giới hạn tải) hoàn thành ngày 02/12/2026. Tiếp theo: Milestone 3.

## Yêu cầu

JDK 8 (đã kiểm tra trên Zulu 1.8.0_514).

## Lệnh

```bash
./scripts/test.sh
```

```bash
./scripts/run-server.sh 8080
```

## Cấu trúc

```
src/main/java/com/benchmark/server/http/   HTTP server
src/test/java/com/benchmark/server/http/   JUnit 5 tests
scripts/                                   build, test, run
lib/                                       JUnit standalone jar
docs/                                      bài học
```

Dự kiến thêm khi tới milestone: `com.benchmark.client` (M3), `com.benchmark.report` (M4),
`com.benchmark.server.grpc` và `src/main/proto` (M6).
Chưa tạo trước package rỗng.

## Tài liệu

- [Bài M1-01: HTTP Server](docs/lessons/M1-01-http-server.md)
- [Bài M1-02: Exception handling](docs/lessons/M1-02-exception-handling.md)
- [Bài M1-03: Endpoint `/work`](docs/lessons/M1-03-work-endpoint.md)
- [Bài M2-01: Thread và thread pool](docs/lessons/M2-01-thread-pool.md)
- [Bài M2-02: CPU workload](docs/lessons/M2-02-cpu-workload.md)
- [Bài M2-03: Gắn workload vào `/work`](docs/lessons/M2-03-wire-workload.md)
- [Bài M2-04: Quá tải và từ chối sớm](docs/lessons/M2-04-overload.md)
- [Bài M2-05: Đồng bộ hóa](docs/lessons/M2-05-synchronization.md)
- [Bài M2-06: Trạng thái của thread](docs/lessons/M2-06-thread-states.md)
