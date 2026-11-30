# M1 · Bài 1: HTTP Server bằng Java Core

## 1. Mục tiêu

Sau bài này bạn giải thích được:
- Một HTTP request và response gồm những gì.
- Java nhận request, chọn handler và trả response thế nào.
- Handler được chạy trên thread nào, và vì sao điều đó quan trọng.

## 2. HTTP từ nền tảng

### 2.1 Thuật ngữ

| Thuật ngữ | Định nghĩa |
|---|---|
| **Client** | Bên mở kết nối và gửi yêu cầu |
| **Server** | Bên lắng nghe, nhận yêu cầu và trả lời |
| **IP + port** | Địa chỉ máy + số hiệu "cửa" của chương trình trên máy đó |
| **TCP** | Giao thức truyền một **luồng byte** hai chiều, đúng thứ tự, có gửi lại khi mất gói |
| **Socket** | Đầu mút của một kết nối TCP mà chương trình đọc/ghi |
| **HTTP** | Quy ước **định dạng** các byte đó thành request và response |

TCP không biết "một request" bắt đầu và kết thúc ở đâu. HTTP quy định điều đó.

### 2.2 Request và response (HTTP/1.1)

Trên đường truyền chỉ là text như sau (mỗi dòng kết thúc bằng `\r\n`):

```
GET /hello?name=an HTTP/1.1        ← request line: method, path + query, version
Host: localhost:8080               ← headers
Accept: text/plain
                                   ← dòng trống: hết headers
                                   ← body (GET thường không có)
```

```
HTTP/1.1 200 OK                    ← status line
Content-Type: text/plain; charset=utf-8
Content-Length: 5                  ← body dài 5 byte

hello
```

**Vì sao cần `Content-Length`?** Kết nối TCP được dùng lại cho nhiều request (**keep-alive**, mặc định ở HTTP/1.1).
Người nhận phải biết body dừng ở đâu. Có hai cách:

- `Content-Length: N`: biết trước độ dài.
- `Transfer-Encoding: chunked`: gửi từng khúc, khúc dài 0 đánh dấu kết thúc. Dùng khi chưa biết trước độ dài.

### 2.3 Method và status code

| Method | Ý nghĩa | Safe (không đổi dữ liệu) | Idempotent (gọi N lần như 1 lần) |
|---|---|:-:|:-:|
| GET | Đọc | ✅ | ✅ |
| HEAD | Như GET nhưng không có body | ✅ | ✅ |
| PUT | Ghi đè | ❌ | ✅ |
| DELETE | Xoá | ❌ | ✅ |
| POST | Tạo / thực hiện hành động | ❌ | ❌ |

Idempotent sẽ quyết định một request **có được retry hay không** (M3).

| Nhóm | Nghĩa | Ví dụ |
|---|---|---|
| 2xx | Thành công | 200 OK, 204 No Content |
| 4xx | Client gửi sai | 400, 404 Not Found, 405 Method Not Allowed, 429 |
| 5xx | Server xử lý lỗi | 500, 503 Service Unavailable |

Benchmark phân loại lỗi dựa trên status code, nên trả sai code làm report sai.

## 3. Java nhận và xử lý request thế nào

`com.sun.net.httpserver` là HTTP server có sẵn trong JDK, không cần dependency.

```
Client
  │ 1. mở kết nối TCP
  ▼
[OS: hàng đợi kết nối chờ accept]          ← kích thước gợi ý bởi "backlog"
  │
  ▼
[Thread HTTP-Dispatcher]                   2. accept, đọc request line + headers
  │                                        3. chọn context theo path
  ▼
[Executor]                                 4. quyết định THREAD NÀO chạy handler
  │
  ▼
HttpHandler.handle(HttpExchange)           5. code của bạn
  │
  ▼
sendResponseHeaders → ghi body → close     6. response quay về client
```

| Thành phần | Vai trò |
|---|---|
| `HttpServer` | Lắng nghe port, điều phối request |
| `HttpContext` | Ánh xạ một path prefix → một handler |
| `HttpHandler` | Interface có đúng 1 method `handle(HttpExchange)`, tức là **functional interface**, viết được bằng lambda |
| `HttpExchange` | Một cặp request/response đang xử lý |
| `Executor` | Chạy handler trên thread nào |

### 3.1 Vòng đời server

```java
HttpServer server = HttpServer.create(new InetSocketAddress(port), 0); // bind port; backlog 0 = mặc định hệ thống
server.createContext("/hello", new HelloHandler());                    // đăng ký route
server.start();                                                        // bắt đầu nhận request
// ...
server.stop(0);                                                        // đóng socket; 0 = không chờ
```

- `port = 0`: OS chọn một port trống. Lấy lại bằng `server.getAddress().getPort()`. Rất hữu ích cho test.
- `stop()` **không** shutdown `Executor` mà bạn tự truyền vào (quan trọng ở M2).

### 3.2 Thứ tự bắt buộc trong handler

1. Đọc request: `getRequestMethod()`, `getRequestURI()`, `getRequestHeaders()`, `getRequestBody()`.
2. Set response header: `getResponseHeaders().set(...)`.
3. `sendResponseHeaders(status, length)`: gửi status line và headers. **Sau bước này không đổi được header hay status nữa.**
4. Ghi body vào `getResponseBody()`.
5. Đóng (`close()`).

Ý nghĩa tham số `length`, rất hay bị nhầm:

| `length` | Kết quả |
|:-:|---|
| `> 0` | `Content-Length: length`, phải ghi đúng bấy nhiêu byte |
| `0` | **Chunked**, độ dài tuỳ ý (không phải "body rỗng") |
| `-1` | Không có body |

### 3.3 Ví dụ đúng

```java
class HelloHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange exchange) throws IOException {
        byte[] body = "Xin chào".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) { // try-with-resources, bài Exception Handling
            out.write(body);
        }
    }
}
```

### 3.4 Ví dụ sai

```java
public void handle(HttpExchange exchange) throws IOException {
    String body = "Xin chào";
    exchange.sendResponseHeaders(200, body.length());                // (1)
    exchange.getResponseHeaders().set("Content-Type", "text/plain"); // (2)
    exchange.getResponseBody().write(body.getBytes());               // (3) (4)
}
```

1. `String.length()` đếm `char`, không phải byte. "Xin chào" có 8 ký tự nhưng 9 byte UTF-8.
2. Set header sau khi headers đã gửi.
3. `getBytes()` không chỉ định charset, nên phụ thuộc cấu hình máy.
4. Không đóng stream/exchange.

## 4. Bốn cái bẫy (đã kiểm chứng trên JDK 1.8.0_514 của máy bạn)

| Thí nghiệm | Kết quả quan sát | Ý nghĩa |
|---|---|---|
| `createContext("/p")`, gọi `/pxyz` và `/p/a/b` | Cả hai vào handler, `200` | Context khớp theo **prefix chuỗi**. Muốn exact match phải tự kiểm tra path |
| Path không context nào khớp | `404` | Server tự trả |
| Handler ném `RuntimeException` | Client lỗi `Unexpected end of file from server` | **Không** tự trả `500`; kết nối bị đóng |
| Handler return mà không gửi response | Client `Read timed out` | Client treo tới timeout |
| Không set executor, gửi 3 request đồng thời, mỗi cái sleep 300 ms | Tổng **917 ms**, cùng một thread | Executor mặc định chạy handler **tuần tự** trên thread dispatcher |

Dòng cuối là điểm xuất phát của M2: một request chậm chặn tất cả request phía sau.

## 5. Liên hệ Capstone

- `/health`: cho Benchmark Client (và sau này Kubernetes) biết server sẵn sàng trước khi warm-up.
- `/work`: endpoint chịu tải, chứa CPU workload 5 ms.
- Nền HTTP này dùng để so sánh với gRPC (HTTP/2) ở M6.

## 6. Bài thực hành M1.1: `GET /health`

File bạn cần sửa (trong `src/main/java/com/benchmark/server/http/`):
- `HttpBenchmarkServer.java`: constructor đã có; viết `start()`, `stop()`, `getPort()`.
- `HealthHandler.java`: viết `handle()`.

Acceptance criteria: xem `docs/CAPSTONE_PROGRESS.md`.

```bash
./scripts/test.sh
```

```bash
./scripts/run-server.sh 8080
```

Khi server đang chạy, ở terminal khác:

```bash
curl -i http://localhost:8080/health
```

```bash
curl -i -X POST http://localhost:8080/health
```

Gợi ý suy luận (chưa phải đáp án):
- `createContext` khớp theo prefix. Handler lấy path thật từ đâu để loại `/healthz`?
- Nhánh `405` và `404` không có body thì `length` là bao nhiêu?
- Làm sao đảm bảo exchange được đóng kể cả khi có exception giữa chừng?
- `stop()` được gọi hai lần thì field nào giúp bạn biết trạng thái?

## 7. Quiz (trả lời bằng lời của bạn)

1. Vì sao HTTP/1.1 keep-alive khiến `Content-Length` (hoặc chunked) trở nên bắt buộc?
2. `sendResponseHeaders(200, 0)` và `sendResponseHeaders(200, -1)` khác nhau thế nào?
3. Server không set executor. `/work` mất 100 ms. 10 request đến cùng lúc, request cuối chờ bao lâu? `/health` gửi ngay sau đó thì sao?
4. Handler ném `NullPointerException` trước khi gửi response. Client thấy gì? Benchmark nên đếm là loại lỗi nào?
5. `HttpHandler` viết được bằng lambda vì sao? Khi nào bạn vẫn nên viết thành class riêng?

## 8. Code review (checklist mentor sẽ dùng)

Đúng đắn · edge case · null safety · đóng resource · charset · trạng thái `start`/`stop` · tên và cấu trúc dễ đọc.
