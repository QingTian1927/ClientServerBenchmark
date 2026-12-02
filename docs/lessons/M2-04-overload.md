# M2 · Bài 4: Quá tải và từ chối sớm

## 1. Mục tiêu

Khi request đến nhanh hơn tốc độ xử lý, server phải **từ chối phần vượt** bằng `503` thay vì xếp hàng vô hạn.
Bài này thêm `ConcurrencyLimitHandler` và gắn vào `/work`.

## 2. Vấn đề của hàng đợi không giới hạn

`Executors.newFixedThreadPool(n)` dùng `LinkedBlockingQueue` **không giới hạn**. Mọi request thừa đều được nhận và
xếp hàng. Phép tính theo các giả định của đề (chưa đo, đây là suy luận):

```
Trần lý thuyết (1 vCPU, 5 ms CPU/request) = 200 RPS
Nếu client gửi 1.000 RPS:  hàng đợi tăng thêm ~800 request mỗi giây
Request thứ N trong hàng chờ ≈ N × 5 ms trước khi được xử lý
```

Với hàng đợi 100 request, request cuối chờ ~500 ms trước cả khi bắt đầu chạy. Mục tiêu của đề là dưới 100 ms,
nên chỉ khoảng 100 ms / 5 ms = 20 request nằm trong hệ thống là đã chạm ngưỡng. Hàng đợi dài không làm server
nhanh hơn, chỉ làm **mọi** request chậm hơn, kể cả khi client đã bỏ cuộc từ lâu.

Nguyên tắc: **từ chối sớm và rẻ tốt hơn nhận hết rồi trả lời muộn.** Client nhận `503` thì biết ngay để thử lại
hoặc giảm tải; client bị treo thì không biết gì.

## 3. Thí nghiệm của mentor: chỉ giới hạn hàng đợi của pool thì chưa đủ

Mentor thử pool 2 thread + `ArrayBlockingQueue(2)` + chính sách từ chối ném `RejectedExecutionException`. Handler
ngủ 300 ms. Gửi cùng lúc 12 request, timeout phía client 3 giây (một lần chạy trên máy mentor, JDK 8):

| Kết quả | Số request |
|---|---|
| `200` | 4 (2 đang chạy + 2 trong hàng đợi) |
| Client chờ hết 3 giây rồi `SocketTimeoutException` | 8 |
| Số lần pool từ chối | 8 |

Không request nào nhận `503`. Lý do: thứ bị pool từ chối là việc "đọc và xử lý request" của chính
`HttpServer`, nó bị từ chối **trước khi** handler của bạn được gọi, và JDK không gửi gì về client. Client chỉ thấy
im lặng. Với benchmark, im lặng còn tệ hơn lỗi: bạn không phân biệt được "server quá tải" với "server chết".

Vậy chỗ để từ chối phải là **bên trong handler**, nơi ta còn gửi được response.

## 4. `Semaphore` và `tryAcquire`

`Semaphore(n)` giữ `n` giấy phép (permit). Mỗi request lấy một permit khi vào và trả lại khi xong.

```java
Semaphore permits = new Semaphore(2);

permits.tryAcquire();   // true nếu còn permit (và lấy luôn); false nếu hết. KHÔNG chờ.
permits.acquire();      // hết permit thì CHỜ. Đây là hành vi ta không muốn.
permits.release();      // trả một permit
```

`tryAcquire()` không chờ chính là "từ chối sớm". Phải trả permit trong `finally`: nếu delegate ném exception mà
không `release`, permit mất vĩnh viễn, và sau `n` lỗi server trả `503` mãi dù không còn request nào đang chạy.

## 5. Thiết kế

```
ErrorHandlingHandler
  └─ ConcurrencyLimitHandler(maxConcurrent = 4)     ← MỚI
       └─ WorkHandler
```

Đây là Decorator như `ErrorHandlingHandler`. `/health` **không** nằm trong giới hạn.

| Tình huống | Kết quả |
|---|---|
| Còn permit | Chạy delegate, trả permit trong `finally` |
| Hết permit | `503`, header `Retry-After: 1`, `Content-Type: application/json; charset=utf-8`, body `{"error":"Server busy"}`; **không** gọi delegate |
| `maxConcurrent < 1` | `IllegalArgumentException` |
| `delegate == null` | `NullPointerException` |

Để request thừa **có thread để nhận `503`** (và để `/health` còn thread trả lời), số thread của pool phải **lớn
hơn** số request `/work` được chạy cùng lúc. Nếu bằng nhau, 4 thread bị `/work` chiếm hết thì request thứ năm không
có thread nào đọc nó, lại quay về cảnh xếp hàng trong hàng đợi của pool.

Lưu ý: giá trị 4 và 8 ở đây là chỗ giữ chỗ, **chưa được tinh chỉnh**. Chọn con số tốt phải dựa trên số đo ở M5.
Máy của bạn có 10 core nên giới hạn 4 ở đây chưa phản ánh môi trường 1 vCPU của đề.

## 6. Mentor đã chuẩn bị gì trong code

| File | Thay đổi |
|---|---|
| `ConcurrencyLimitHandler.java` (mới) | Khung: các method ném `UnsupportedOperationException("TODO M2.4 bước 1")` |
| `HttpBenchmarkServer.java` | Thêm hằng `WORK_MAX_CONCURRENT = 4`; thêm constructor `HttpBenchmarkServer(int port, Workload workload)` để test truyền workload giả (constructor cũ gọi sang nó với `CpuWorkload`); `/work` dùng workload đó |

Xem lại bằng `git diff`.

## 7. Bài thực hành

```bash
./scripts/test.sh
```

Trước khi bạn sửa gì: **68/76** pass (8 test mới đều fail).

### Bước 1: viết `ConcurrencyLimitHandler`

Theo bảng ở mục 5. Kỳ vọng: **73/76** (còn ba test trong `OverloadTest` chờ bước 2).

### Bước 2: gắn vào server

Trong `HttpBenchmarkServer`:

1. Bọc handler của `/work` bằng `ConcurrencyLimitHandler` với `WORK_MAX_CONCURRENT`.
2. Sửa số thread của pool cho đúng nguyên tắc ở mục 5.

Kỳ vọng: **76/76**. Gợi ý nếu bạn chỉ làm mục 1 mà quên mục 2: chạy test và đọc xem test nào fail, rồi tự giải thích.

### Bước 3: thử server thật

`ab` (ApacheBench) có sẵn trên máy. `-n` là tổng số request, `-c` là số request gửi cùng lúc.

```bash
./scripts/run-server.sh 8080
```

```bash
ab -n 300 -c 3 "http://127.0.0.1:8080/work?durationMs=50"
```

```bash
ab -n 300 -c 20 "http://127.0.0.1:8080/work?durationMs=50"
```

**Đoán trước** dòng `Non-2xx responses` của từng lệnh, rồi so với kết quả. Mentor chạy thử một lần với `-c 20`: 295/300
request nhận `503`, nên đừng ngạc nhiên nếu gần như tất cả đều bị từ chối: `503` trả trong khoảng một mili giây nên
client gửi request mới ngay, trong khi 4 permit vẫn đang bị giữ 50 ms.

Đây không phải kết luận về performance của server, chỉ cho thấy cơ chế từ chối hoạt động. Số liệu benchmark thật
đến từ client của M3 và M4.

## 8. Quiz

1. Vì sao hàng đợi không giới hạn nguy hiểm khi client gửi 1.000 RPS mà server chỉ xử lý được ~200 RPS? Một hàng đợi
   100 request thì request cuối chờ khoảng bao lâu (theo phép tính ở mục 2)?
2. Vì sao chỉ giới hạn hàng đợi của pool (và để pool từ chối) thì client không nhận được `503`?
3. Vì sao số thread của pool phải lớn hơn `WORK_MAX_CONCURRENT`? Chuyện gì xảy ra nếu hai số bằng nhau?
4. Vì sao `release()` phải nằm trong `finally`? Mô tả một tình huống nếu nó nằm ngoài.
