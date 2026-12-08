# M6-03: Giới hạn tải và chạy gRPC server

## 1. Vì sao cần

HTTP server chỉ cho 2 request `/work` chạy cùng lúc, đơn thừa nhận 503 ngay. gRPC phải giống thế thì so sánh mới
công bằng.

| | HTTP | gRPC |
|---|---|---|
| Đơn thừa | 503 | `Status.RESOURCE_EXHAUSTED` |
| Giới hạn đặt ở | `ConcurrencyLimitHandler` bọc ngoài | trong `work` (bài này) |
| Pool thread | cố định `maxConcurrent + 1` | cố định `maxConcurrent + 1` (`GrpcServerMain`) |

Cách "đúng kiểu gRPC" để tách việc chung ra ngoài service là `ServerInterceptor` (tương tự handler bọc ngoài). Nó
làm việc theo sự kiện nên khó trả suất đúng lúc hơn; bài này chưa dùng.

## 2. Việc của bạn

Trong `BenchmarkGrpcService.work`, chỗ `TODO M6.3`:

1. Thử lấy một suất bằng `permits.tryAcquire()`.
2. Không lấy được thì trả `RESOURCE_EXHAUSTED` và dừng.
3. Lấy được thì chạy `workload`, và **luôn** trả suất, kể cả khi workload ném lỗi.

Bạn đã làm đúng mẫu này ở M2.4. Nên trả suất ngay sau khi pha xong, trước khi giao ly.

```bash
./scripts/test.sh
```

## 3. Chạy server

```bash
./scripts/run-grpc-server.sh
```

Cổng mặc định 50051. `curl` không nói chuyện được với server này như với HTTP; client gRPC là bài M6-04.

## 4. Chưa có

`/metrics` và `/prometheus` cho gRPC server, nên chưa đo được CPU và số đơn bị từ chối từ phía server.
