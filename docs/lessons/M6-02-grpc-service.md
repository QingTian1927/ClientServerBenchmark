# M6-02: Viết service gRPC

## 1. Khác handler HTTP ở đâu

| | HTTP (`WorkHandler`) | gRPC |
|---|---|---|
| Đầu vào | đọc chuỗi query, tự đổi sang số | nhận object `WorkRequest` đã đúng kiểu |
| Trả lời | `sendResponseHeaders`, ghi byte JSON | gọi method trên `StreamObserver` |
| Báo lỗi | mã 400, 503 | `Status.INVALID_ARGUMENT`, `Status.RESOURCE_EXHAUSTED` |

`work` trả về `void`. Câu trả lời đi qua `responseObserver`:

| Gọi | Nghĩa |
|---|---|
| `onNext(response)` | đưa ly cà phê ra |
| `onCompleted()` | báo "xong đơn" |
| `onError(...)` | báo đơn hỏng; sau đó không gọi gì thêm |

Tách ra như vậy vì gRPC còn có kiểu **streaming** (một đơn trả nhiều lần `onNext`). Bài này chỉ dùng kiểu một hỏi
một đáp (unary).

## 2. Ví dụ (quán cà phê, không phải đáp án)

```java
@Override
public void order(OrderRequest request, StreamObserver<OrderReply> responseObserver) {
    int cups = request.hasCups() ? request.getCups() : 1;
    if (cups > 10) {
        responseObserver.onError(Status.INVALID_ARGUMENT
                .withDescription("tối đa 10 ly")
                .asRuntimeException());
        return;
    }
    OrderReply reply = OrderReply.newBuilder().setWaitSeconds(cups * 30).build();
    responseObserver.onNext(reply);
    responseObserver.onCompleted();
}
```

## 3. Việc của bạn

Viết thân method `work` trong `src/main/java/com/benchmark/server/grpc/BenchmarkGrpcService.java`:

1. Không điền `duration_ms` thì dùng `DEFAULT_DURATION_MS`.
2. Ngoài khoảng 0 đến `MAX_DURATION_MS` thì trả `INVALID_ARGUMENT`, không chạy workload (giống HTTP trả 400).
3. Hợp lệ thì chạy `workload.run(...)`, rồi trả `WorkResponse` chứa đúng số đã chạy.

```bash
./scripts/test.sh
```

8 test trong `BenchmarkGrpcServiceTest` phải chuyển sang xanh.

## 4. Chưa làm ở bài này

Giới hạn số request chạy cùng lúc và `main` của gRPC server. Chưa có giới hạn thì chưa so được với HTTP.
