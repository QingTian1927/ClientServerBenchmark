# M3 · Bài 1: HTTP client và phân loại kết quả

## 1. Mục tiêu và lộ trình M3

Milestone 3 xây **client** để tạo tải lên server. Đề yêu cầu client gửi khoảng 1.000 RPS và tự báo cáo. M3 chia thành
bốn bài nhỏ:

| Bài | Nội dung |
|---|---|
| **M3.1 (bài này)** | Gửi **một** request, đo độ trễ, phân loại kết quả (thành công, lỗi HTTP, timeout, lỗi kết nối) |
| M3.2 | Nhiều thread gửi đồng thời, gom kết quả an toàn đa luồng |
| M3.3 | Gửi theo **tốc độ mục tiêu** (RPS) bằng async, độ trễ tính từ lúc *dự định gửi* (xem câu hỏi Q4) |
| M3.4 | Tổng hợp: offered/achieved RPS, thành công, thất bại, tỷ lệ lỗi (phần percentile và báo cáo nằm ở M4) |

Mỗi bài dùng lại thứ bài trước đã có, và dùng lại những gì bạn đã học ở M2: `503`, `TIMEOUT`, thread pool, trạng thái thread.

## 2. Môi trường: client cần JDK 11 trở lên

`java.net.http.HttpClient` có từ Java 11. Máy bạn đã cài OpenJDK 17 (xem bài trước), và có lệnh đổi JDK trong tab Terminal:

```bash
jdk17
```

`scripts/build.sh` giờ kiểm tra phiên bản `javac` và dừng với thông báo rõ nếu bạn đang ở JDK 8. **Mỗi tab Terminal mới
bắt đầu ở JDK 8** (vì `~/.zprofile`), nên trước khi chạy `./scripts/test.sh` hãy gõ `jdk17`.

IntelliJ cũng cần đổi: *File → Project Structure → Project → SDK* chọn JDK 17 (thêm bằng *Add SDK → Add JDK*, trỏ tới
`/opt/homebrew/opt/openjdk@17`), và *Language level* chọn 17.

## 3. `HttpClient` trong 5 ý

```java
HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(2))      // thời gian tối đa để THIẾT LẬP kết nối
        .build();

HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:8080/work?durationMs=5"))
        .timeout(Duration.ofMillis(500))            // thời gian tối đa chờ response, theo TỪNG request
        .GET()
        .build();

HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
int status = response.statusCode();
```

1. **Tạo một `HttpClient` rồi dùng lại.** Nó an toàn khi nhiều thread cùng dùng và giữ sẵn các kết nối để tái sử dụng
   (keep-alive). Tạo mới cho mỗi request vừa tốn vừa làm số đo sai (mỗi lần thêm chi phí bắt tay kết nối).
2. **Hai loại timeout khác nhau.** `connectTimeout` (của client) giới hạn việc kết nối; `timeout` (của request) giới
   hạn việc chờ response.
3. **`BodyHandlers.discarding()`** đọc hết body rồi bỏ đi. Latency phải tính đến lúc **nhận xong** response, nên không
   được bỏ qua việc đọc body, nhưng benchmark không cần nội dung.
4. **`send` chặn thread cho đến khi có kết quả.** Có thêm `sendAsync` trả `CompletableFuture`, bài M3.3 sẽ dùng.
5. **Lỗi mạng là exception.** `send` ném `IOException` (hoặc lớp con) khi không có response.
   `HttpTimeoutException` là lớp con của `IOException` dùng cho timeout, còn `java.net.ConnectException` (cũng là
   `IOException`) cho trường hợp không kết nối được.

## 4. Vì sao phân loại bốn loại kết quả

Từ M2.4 bạn đã biết: server quá tải trả `503` **nhanh**, còn client bị treo thì **không biết gì**. Đó là hai loại
khác nhau, và báo cáo (M4) cần tách chúng:

| `Outcome` | Client quan sát được | Ý nghĩa |
|---|---|---|
| `SUCCESS` | Response 2xx | Server làm xong |
| `HTTP_ERROR` | Response nhưng không phải 2xx (`400`, `500`, `503`) | Server **trả lời** và từ chối hoặc báo lỗi. `503` ở đây là cơ chế bảo vệ M2.4 hoạt động |
| `TIMEOUT` | Hết giờ chờ, không có response | Server không trả lời kịp (quá tải mà không từ chối, hoặc mạng nghẽn) |
| `CONNECTION_ERROR` | Không có kết nối hoặc kết nối bị đứt | Server tắt, sai cổng, bị chặn |

Quy tắc phân loại:
- Có response: 2xx là `SUCCESS`, còn lại là `HTTP_ERROR` (và giữ lại `statusCode`).
- Không có response: `HttpTimeoutException` là `TIMEOUT`, các `IOException` khác là `CONNECTION_ERROR`. `statusCode` là `0`.

Chú ý thứ tự `catch`: `HttpTimeoutException` là con của `IOException`, nên phải bắt **con trước, cha sau**
(bạn đã học nguyên tắc này ở M1.2 với `finally`/`catch`).

## 5. Đo độ trễ

```java
long start = System.nanoTime();
// ... gửi và nhận xong response ...
long latencyNanos = System.nanoTime() - start;
```

- Dùng `System.nanoTime()`, **không** dùng `currentTimeMillis()`: đồng hồ `nanoTime` chỉ chạy tiến, không nhảy khi hệ
  thống chỉnh giờ.
- Đây là **wall-clock** (thời gian trôi qua), khác với CPU time ở M2.2. Độ trễ phía client gồm cả thời gian xếp hàng
  và thời gian server xử lý, nên mới là con số mà người dùng cảm nhận.
- Lỗi và timeout **cũng có độ trễ** (thời gian đã chờ trước khi bỏ cuộc), và phải được ghi lại.
- `InterruptedException` **không** được nuốt: để nó bay lên cho nơi gọi quyết định (nguyên tắc từ M2.1).

## 6. Mentor đã chuẩn bị gì trong code

| File | Thay đổi |
|---|---|
| `Outcome.java`, `RequestResult.java` (mới, package `com.benchmark.client`) | Hoàn chỉnh, bạn không cần viết |
| `WorkClient.java` (mới) | Khung: constructor và `get` ném `UnsupportedOperationException` |
| `scripts/build.sh` | Thêm bước kiểm tra JDK 11 trở lên |

Test mới: `WorkClientTest` (9 test) chạy **server thật** của bạn với workload giả, nên nó kiểm tra cả client lẫn những
gì bạn đã làm ở M2.

## 7. Bài thực hành

```bash
jdk17
./scripts/test.sh
```

Trước khi bạn sửa gì: **94/103** pass (9 test mới fail).

### Bước 1: constructor

Từ chối `null` bằng `NullPointerException`, timeout không dương bằng `IllegalArgumentException`. Tạo **một**
`HttpClient` ở đây và lưu lại để `get` dùng. Kỳ vọng: **95/103**.

### Bước 2: request thành công

Trong `get`: dựng `URI` `baseUri + "/work?durationMs=" + durationMs`, gửi bằng `send`, đo bằng `nanoTime`, trả
`SUCCESS` cho 2xx. `send` ném `IOException` nên bạn phải xử lý nó ngay ở bước này: tạm cho nó trả `CONNECTION_ERROR`,
bước 3 sẽ tách ra. Kỳ vọng: **ít nhất 98/103** (ba test request thành công chắc chắn pass; vài test lỗi có thể pass
sớm tùy cách bạn viết).

### Bước 3: phân loại lỗi

`HTTP_ERROR` cho không phải 2xx, `TIMEOUT` và `CONNECTION_ERROR` theo bảng ở mục 4. Kỳ vọng: **103/103**, chạy ba lần
liên tiếp đều xanh.

Một câu hỏi để bạn nghĩ khi viết: nếu thread bị ngắt (`InterruptedException`), bạn có `catch` nó không? (xem mục 5).

## 8. Quiz

1. Vì sao tạo **một** `HttpClient` rồi dùng lại, thay vì tạo mới cho mỗi request? Nếu tạo mới thì số đo độ trễ bị sai
   theo chiều nào?
2. `connectTimeout` và `timeout` của request khác nhau ở điểm nào? Một server tắt hẳn và một server bật nhưng xử lý
   rất chậm cho kết quả `Outcome` nào, và vì sao hai loại này cần tách riêng trong báo cáo?
3. Vì sao `503` được xếp vào `HTTP_ERROR` mà không phải `TIMEOUT`? Điều đó nói lên gì về cơ chế ở bài M2.4?
4. Vì sao phải bắt `HttpTimeoutException` **trước** `IOException`?
5. Vì sao lỗi và timeout vẫn phải ghi độ trễ, thay vì bỏ qua?
