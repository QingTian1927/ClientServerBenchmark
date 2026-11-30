# M1 · Bài 3: Endpoint `/work`, query string và validate input

## 1. Mục tiêu

Đọc tham số từ request, kiểm tra chặt chẽ, trả `400` khi client sai. CPU workload sẽ thêm ở M2.

## 2. Query string

```
/work?durationMs=10&verbose=1
└─┬─┘ └──────────┬──────────┘
 path          query
```

- Sau `?` là query. Các tham số cách nhau bởi `&`, tên và giá trị cách nhau bởi `=`.
- `exchange.getRequestURI().getQuery()` trả `null` nếu không có `?`, trả `""` nếu URL là `/work?`.
- JDK không có sẵn hàm tách thành `Map`; ta tự tách.
- `getQuery()` đã decode ký tự `%xx`. Nếu giá trị có thể chứa `&` hoặc `=` thì phải dùng `getRawQuery()` rồi
  decode từng phần. Ở đây giá trị chỉ là số nên `getQuery()` đủ dùng.

### `String.split` và cái bẫy

```java
"a=1&b=2".split("&")     // ["a=1", "b=2"]
"".split("&")            // [""]            một phần tử rỗng, không phải mảng rỗng
"a=".split("=")          // ["a"]           phần rỗng ở cuối bị bỏ
"a=".split("=", 2)       // ["a", ""]       limit 2 giữ lại phần rỗng
"a=1=2".split("=", 2)    // ["a", "1=2"]    chỉ cắt ở dấu = đầu tiên
```

## 3. Parse số

```java
Integer.parseInt("10")           // 10
Integer.parseInt("abc")          // NumberFormatException
Integer.parseInt("1.5")          // NumberFormatException
Integer.parseInt("")             // NumberFormatException
Integer.parseInt("99999999999")  // NumberFormatException: vượt phạm vi int
```

```
RuntimeException
└── IllegalArgumentException
    └── NumberFormatException
```

`catch (IllegalArgumentException e)` bắt được cả `NumberFormatException`.

## 4. Validate input

Không tin bất cứ dữ liệu nào từ client.

| Lỗi | Hậu quả nếu bỏ qua |
|---|---|
| Không giới hạn trên | `durationMs=999999999` chiếm CPU rất lâu: một request đủ làm tê liệt server 1 vCPU |
| Chấp nhận số âm | hành vi không xác định ở M2 |
| Tham số lặp | không rõ client muốn giá trị nào |

## 5. 4xx hay 5xx

| | 4xx | 5xx |
|---|---|---|
| Lỗi do | client | server |
| Retry y nguyên | vô ích | có thể có ích |
| Ai phải sửa | bên gọi | team server |

`durationMs=abc` mà trả `500` thì dashboard báo server lỗi, dù server hoàn toàn đúng.

Chỉ `catch` quanh đúng đoạn parse. Bọc cả handler trong `catch (IllegalArgumentException e)` sẽ biến
bug của server thành `400`.

```java
int port;
try {
    port = parsePort(input);                  // chỉ phần có thể lỗi do input
} catch (IllegalArgumentException e) {
    // trả 400 rồi return
}
startServer(port);                            // lỗi ở đây để ErrorHandlingHandler trả 500
```

## 6. Tách logic để test

`parseDurationMs(String)` là hàm thuần: cùng input cho cùng output, không cần mạng. Test nó chạy nhanh và
bao được nhiều ca. Handler chỉ lo phần HTTP.

## 7. Bài thực hành

### Bước 1: `parseDurationMs` (test: `WorkQueryParserTest`)

| Input | Kết quả |
|---|---|
| `null`, `""`, không có `durationMs` | `5` |
| số nguyên từ 0 đến 100 | chính số đó |
| ngoài khoảng, không phải số nguyên, rỗng, thiếu `=` | `IllegalArgumentException` |
| `durationMs` xuất hiện hai lần | `IllegalArgumentException` |

Tên tham số phân biệt hoa thường và phải khớp chính xác. Tham số khác được bỏ qua.

### Bước 2: `handle` (test: `WorkEndpointTest`)

1. Path khác `/work` → `404`. Method khác `GET` → `405` kèm `Allow: GET`.
2. Hợp lệ → `200`, `Content-Type: application/json; charset=utf-8`, body `{"durationMs":<giá trị>}`.
3. Không hợp lệ → `400`, cùng `Content-Type`, body
   `{"error":"durationMs must be an integer between 0 and 100"}`.
4. Không tự đóng exchange, không tự bắt lỗi ngoài đoạn parse.
5. Đăng ký `/work` trong `HttpBenchmarkServer`, bọc bằng `ErrorHandlingHandler`.

```bash
./scripts/test.sh
```

## 8. Quiz

1. Vì sao cần giới hạn trên cho `durationMs`?
2. Vì sao `catch` chỉ nên bao quanh `parseDurationMs` mà không bao cả handler?
3. `HealthHandler` và `WorkHandler` có đoạn nào lặp lại? Bạn sẽ tách ra thế nào? (làm sau khi test xanh)
