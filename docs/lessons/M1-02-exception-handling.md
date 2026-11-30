# M1 · Bài 2: Exception handling trong HTTP server

## 1. Mục tiêu

Handler có lỗi thì: client nhận `500`, server có log đầy đủ, thông tin nội bộ không bị lộ.

## 2. Ôn lý thuyết

### 2.1 Cây kế thừa

```
Throwable
├── Error                      JVM gặp sự cố (OutOfMemoryError, StackOverflowError)
└── Exception                  checked: compiler bắt buộc catch hoặc throws
    ├── IOException
    └── RuntimeException       unchecked: không bắt buộc
        ├── NullPointerException
        └── IllegalStateException
```

| `catch` | Bắt được |
|---|---|
| `IOException` | lỗi I/O |
| `RuntimeException` | phần lớn lỗi lập trình |
| `Exception` | cả hai nhóm trên |
| `Throwable` | cả `Error`, thường **không nên**: JVM có thể đã không còn ổn định |

### 2.2 Propagation và finally

Exception đi ngược call stack cho tới khi gặp `catch` phù hợp. Trên đường đi, mọi `finally` đều chạy.

```java
static void inner() {
    try {
        throw new IllegalStateException("x");
    } finally {
        System.out.println("1: finally của inner");
    }
}

static void outer() {
    try {
        inner();
    } catch (Exception e) {
        System.out.println("2: catch của outer");
    }
}
```

In ra `1` rồi mới `2`. **`finally` bên trong chạy trước `catch` bên ngoài.**

### 2.3 Hai cách xử lý sai

```java
catch (Exception e) { }                            // nuốt lỗi: không ai biết đã hỏng
catch (Exception e) { log.severe(e.getMessage()); } // mất stack trace và cause
```

Cách đúng, đưa cả object exception vào log:

```java
LOGGER.log(Level.SEVERE, "Failed to handle " + method + " " + path, e);
```

`LOGGER` là `java.util.logging.Logger`, có sẵn trong JDK:

```java
private static final Logger LOGGER = Logger.getLogger(ErrorHandlingHandler.class.getName());
```

### 2.4 Không trả chi tiết lỗi cho client

Message của exception có thể chứa tên bảng, đường dẫn, thông tin đăng nhập. Client nhận message chung, chi tiết nằm trong log.

## 3. Vấn đề trong server hiện tại

`HttpServer` không tự trả `500`. Handler ném exception thì kết nối bị đóng và console không in gì.
Viết `try/catch` trong từng handler sẽ lặp code. Giải pháp: **một handler bọc handler khác** (Decorator).

```
HttpServer → ErrorHandlingHandler.handle()
                 └── delegate.handle()          (HealthHandler, sau này WorkHandler)
```

Cả hai cùng implement `HttpHandler` nên server không cần biết có lớp bọc.

## 4. Phải kiểm tra: response đã gửi chưa?

`exchange.getResponseCode()` trả `-1` khi chưa gọi `sendResponseHeaders`.
Đã gửi rồi thì không gửi lại được (bạn đã gặp `headers already sent`).

## 5. Bẫy đã kiểm chứng trên JDK của bạn

| Handler bên trong | Wrapper thấy | Client nhận |
|---|---|---|
| chỉ ném exception | `responseCode = -1`, gửi 500 được | `500` |
| ném exception và có `finally { exchange.close(); }` | `responseCode = -1`, gửi 500 lỗi `stream is closed` | `Unexpected end of file` |

Hãy tự giải thích kết quả này bằng mục 2.2, rồi nghĩ xem `HealthHandler` hiện tại cần đổi gì.
Câu hỏi thiết kế: trong cặp wrapper và delegate, **ai nên chịu trách nhiệm đóng exchange**?

## 6. Bài thực hành M1.2

1. Viết `ErrorHandlingHandler.handle()` và hoàn thiện constructor.
2. Bọc `HealthHandler` bằng wrapper trong `HttpBenchmarkServer.start()`.
3. Sửa `HealthHandler` cho phù hợp với mục 5.

### Acceptance criteria

1. Delegate chạy bình thường → response giữ nguyên, không ghi log.
2. Delegate ném `IOException` hoặc `RuntimeException` khi chưa gửi response → `500`,
   `Content-Type: application/json; charset=utf-8`, body `{"error":"Internal Server Error"}`.
3. Body không chứa message của exception.
4. Log bằng logger tên `ErrorHandlingHandler.class.getName()`, kèm object exception, method và path.
5. Lỗi xảy ra sau khi đã gửi response → chỉ log, không gửi lần hai.
6. Exchange luôn được đóng.
7. `new ErrorHandlingHandler(null)` ném `NullPointerException`.
8. Không `catch (Throwable)`.
9. Toàn bộ test M1.1 vẫn pass.

```bash
./scripts/test.sh
```

## 7. Quiz

1. Vì sao `finally` có `close()` trong delegate làm wrapper không gửi được `500`?
2. Vì sao bắt `Exception` mà không bắt `Throwable`?
3. Việc gửi `500` cũng có thể ném `IOException` (client đã ngắt kết nối). Khi đó nên làm gì để không mất exception gốc?
