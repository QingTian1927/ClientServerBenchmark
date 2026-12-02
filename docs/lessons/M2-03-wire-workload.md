# M2 · Bài 3: Gắn workload vào `/work`

## 1. Mục tiêu

Cho `/work` chạy `CpuWorkload` trước khi trả lời, nhưng **không** để `WorkHandler` biết đến `CpuWorkload`.
Handler chỉ biết một interface nhỏ tên `Workload`.

## 2. Vì sao cần interface

Nếu viết thẳng `new CpuWorkload().run(durationMs)` trong handler:

| Vấn đề | Hậu quả |
|---|---|
| Test handler phải đốt CPU thật | Test chậm, khó kiểm tra "workload có được gọi đúng một lần với đúng số không" |
| Muốn thử giả định khác (Q2 là `sleep`) | Phải sửa handler |
| Muốn test lỗi của workload | Không có cách bắt `CpuWorkload` ném lỗi |

Tách ra interface:

```
WorkHandler  ──biết──▶  Workload (interface)  ◀──cài đặt──  CpuWorkload
                                              ◀──cài đặt──  (workload giả trong test)
                                              ◀──cài đặt──  (sau này: SleepWorkload nếu cần)
```

Đây là **Dependency Injection**: đối tượng không tự `new` thứ nó phụ thuộc mà được trao từ bên ngoài. Ở bài Dagger 2
sau này, công cụ đó sẽ tự làm phần `new` và trao giúp bạn.

## 3. Functional interface và lambda

`Workload` chỉ có một method nên viết bằng lambda được. Test dùng cách này để tạo workload giả:

```java
List<Integer> calls = new ArrayList<>();
Workload recorder = durationMs -> calls.add(durationMs);   // ghi lại lần gọi
Workload failing = durationMs -> { throw new IllegalStateException("boom"); };
```

## 4. Constructor injection

```java
final class Greeter {
    private final Clock clock;           // thứ Greeter phụ thuộc

    Greeter(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");   // hỏng sớm, rõ lý do
    }
}
```

`final` cộng với kiểm tra `null` ngay trong constructor: object tạo xong là luôn hợp lệ, không phải
`NullPointerException` ngẫu nhiên ở request thứ một nghìn.

## 5. Thứ tự trong `handle`

```
path sai?        → 404
method sai?      → 405
parse (try/catch) lỗi → 400          ← chỉ bọc đúng đoạn này
workload.run(...)                    ← MỚI
200 + JSON
```

Hai quy tắc đã học, giờ áp dụng:

1. **Workload chạy sau khi input hợp lệ.** Input xấu không được tốn CPU của server.
2. **Workload nằm ngoài khối `try/catch (IllegalArgumentException)`** (bài M1.3, câu 2). Lỗi của workload là lỗi của
   server, phải ra `500` qua `ErrorHandlingHandler`. Nếu bọc nhầm, client sẽ nhận `400` và không ai thấy log.

## 6. Mentor đã chuẩn bị gì trong code

Để test biên dịch được, mình đã sửa trước vài chỗ trong file của bạn (chỉ thêm, không xóa logic cũ):

| File | Thay đổi |
|---|---|
| `Workload.java` (mới) | Interface hoàn chỉnh, bạn không cần viết |
| `WorkHandler.java` | Thêm field `workload`, constructor `WorkHandler(Workload)`, hai dòng `TODO M2.3` |
| `HttpBenchmarkServer.java` | Dòng đăng ký `/work` tạm dùng workload rỗng `durationMs -> { }` |

Xem lại bằng `git diff`.

## 7. Bài thực hành

```bash
./scripts/test.sh
```

Trước khi bạn sửa gì: **61/68** pass.

### Bước 1: constructor của `WorkHandler`

Từ chối `null` ngay bằng `NullPointerException`, rồi mới lưu. Kỳ vọng: **62/68**.

### Bước 2: gọi workload trong `handle`

Theo mục 5: chạy `workload.run(durationMs)` sau khối `try/catch`, trước khi gửi `200`.
Kỳ vọng: **66/68**.

### Bước 3: dùng `CpuWorkload` thật

1. Cho `CpuWorkload` cài đặt `Workload` (nhớ `@Override` ở method `run`).
2. Trong `HttpBenchmarkServer`, thay workload rỗng bằng `new CpuWorkload()`.

Kỳ vọng: **68/68**. Sau đó thử server thật:

```bash
./scripts/run-server.sh 8080
```

```bash
curl -s -o /dev/null -w "%{time_total}s\n" "http://localhost:8080/work?durationMs=50"
```

## 8. Quiz

1. Vì sao `WorkHandler` nhận `Workload` thay vì tự `new CpuWorkload()`? Nêu ít nhất hai lợi ích.
2. Workload ném `IllegalArgumentException`. Client nhận status gì nếu bạn đặt `workload.run` **trong** khối `try`?
   Nếu đặt **ngoài** thì sao? Vì sao khác nhau?
3. Vì sao chạy workload **sau** khi parse chứ không trước?
4. Nếu mentor trả lời Q2 là `sleep`, bạn phải sửa những file nào?
