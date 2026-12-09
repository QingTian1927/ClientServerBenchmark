# V-01: Vert.x, event loop và worker pool

## 1. Ý tưởng

Server cũ: một thread cho mỗi kết nối. Vert.x: **vài thread (event loop) trông coi nhiều kết nối**, thread chỉ chạy
khi có việc và phải quay lại ngay.

| | `HttpServer` của JDK | Vert.x |
|---|---|---|
| Thread | pool cố định, mỗi request chiếm một thread suốt lúc xử lý | event loop (ít thread) + worker pool |
| Thread chờ | một thread cho mỗi kết nối đang giữ | không tốn thread cho kết nối im lặng |

**Luật vàng: không chặn event loop.** Nó bị kẹt thì mọi kết nối nó trông coi đều đứng chờ.

## 2. Gắn vào bài

Mỗi request `/work` tốn 5 ms CPU: việc nặng, phải ra khỏi event loop.

| Ai | Làm gì |
|---|---|
| Event loop | đọc request, kiểm tra tham số, lấy thẻ (`tryAcquire`, không chờ), từ chối 503 tại chỗ |
| Worker pool (N thread) | chạy `workload.run(...)` |

Khác server cũ: request sắp bị từ chối **không phải xếp hàng** trước khi được nghe "hết chỗ".

## 3. API (Vert.x 5)

Mọi thao tác không đồng bộ trả về `Future`:

```java
Future<String> f = workers.executeBlocking(() -> { /* việc nặng */ return "xong"; }, false);
f.onComplete(ar -> {
    if (ar.succeeded()) { /* ar.result() */ } else { /* ar.cause() */ }
});
```

Trả lời request: `req.response().setStatusCode(503).putHeader("Retry-After", "1").end("...")`.
Đọc tham số: `req.getParam("durationMs")` (null nếu không có).

## 4. Bẫy: `ordered`

`executeBlocking(việc)` mặc định có `ordered = true`: các việc cùng ngữ cảnh chạy **lần lượt từng cái một**, dù
worker pool có 2 thread. Server hóa ra chỉ xử lý 1 việc mỗi lần. Phải truyền `false`:
`workers.executeBlocking(việc, false)`. Test `requestBeyondTheLimit...` bắt đúng lỗi này.

## 5. Việc của bạn (`VertxBenchmarkServer`)

| Bước | Method | Test |
|---|---|---|
| A | `parseDurationMs` | `ParseDurationTest` |
| B | `handleWork` | `VertxBenchmarkServerTest` |

Bước A giống phần parse `durationMs` bạn viết ở M1.3, nhưng đầu vào là một chuỗi đã tách sẵn.

```bash
./scripts/test.sh
```
