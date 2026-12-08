# M6-04: Client gRPC để bắn tải

## 1. Dùng lại những gì đã có

Bộ phát tải và báo cáo không cần biết giao thức. Chúng chỉ cần một thứ "gửi rồi trả future":

```java
public interface AsyncWorkClient {
    CompletableFuture<RequestResult> getAsync(int durationMs, long intendedStartNanos);
}
```

`WorkClient` (HTTP) đã có đúng method này; giờ thêm `GrpcWorkClient`.

## 2. Phía client của `StreamObserver`

Ở server bạn **gọi** `onNext`, `onError`, `onCompleted`. Ở client bạn **viết** ba method đó, gRPC sẽ gọi khi câu trả
lời tới.

Ví dụ (quán cà phê, không phải đáp án):

```java
CompletableFuture<String> done = new CompletableFuture<>();
OrderRequest request = OrderRequest.newBuilder().setCups(2).build();

stub.withDeadlineAfter(2, TimeUnit.SECONDS).order(request, new StreamObserver<OrderReply>() {
    @Override public void onNext(OrderReply reply) { /* ly cà phê tới */ }
    @Override public void onError(Throwable t) {
        done.complete("hỏng: " + Status.fromThrowable(t).getCode());
    }
    @Override public void onCompleted() { done.complete("xong"); }
});
return done;   // trả về ngay, không đứng chờ
```

## 3. Bước A: `classify`

| Mã gRPC | Chuyện gì xảy ra | `Outcome` |
|---|---|---|
| `OK` | có ly cà phê | `SUCCESS` |
| `DEADLINE_EXCEEDED` | chờ quá hạn | `TIMEOUT` |
| `UNAVAILABLE` | không tới được quán | `CONNECTION_ERROR` |
| mọi mã còn lại | quán trả lời, nhưng là lời từ chối hoặc lỗi | `HTTP_ERROR` |

Tên `HTTP_ERROR` giữ nguyên để hai báo cáo cùng cột; với gRPC nó nghĩa là "server trả lời bằng lỗi".

## 4. Bước B: `getAsync`

1. Tạo `WorkRequest` có `duration_ms`.
2. Gọi `stub.withDeadlineAfter(...).work(request, observer)`. Đặt deadline **ở mỗi lời gọi**: deadline là một mốc
   thời gian cố định, đặt một lần lúc tạo client thì sau mốc đó mọi lời gọi đều hết hạn.
3. Hoàn tất future bằng `RequestResult(outcome, mã số của status, độ trễ)`. Mã số lấy bằng `code.value()`.
4. Độ trễ tính từ `intendedStartNanos`. Future không bao giờ kết thúc bằng exception.

```bash
./scripts/test.sh
```

## 5. Lưu ý khi so với HTTP (M6-05)

Một `ManagedChannel` là **một** kết nối HTTP/2 chở mọi lời gọi; HTTP/1.1 client mở nhiều kết nối. Đó là khác biệt
thật giữa hai giao thức, nhưng phải ghi rõ trong báo cáo.
