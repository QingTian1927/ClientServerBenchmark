# M2 · Bài 6: Trạng thái của thread

## 1. Mục tiêu

Biết một thread ở đâu trong vòng đời, đọc được trạng thái đó bằng code (`Thread.getState()`) và bằng công cụ
(`jstack`), và dùng nó để biết server đang làm gì. Đây là công cụ chẩn đoán cho các bài tuning ở M5.

## 2. Sáu trạng thái

Java có đúng sáu giá trị trong `Thread.State`:

| Trạng thái | Nghĩa |
|---|---|
| `NEW` | Đã `new Thread(...)` nhưng chưa gọi `start()` |
| `RUNNABLE` | Đã `start()`, JVM coi là **có thể chạy** |
| `BLOCKED` | Đang **chờ vào** một khối/method `synchronized` mà thread khác đang giữ |
| `WAITING` | Chờ **vô thời hạn** cho một thread khác làm gì đó: `Object.wait()`, `Thread.join()`, `LockSupport.park()` |
| `TIMED_WAITING` | Như `WAITING` nhưng có giới hạn thời gian: `Thread.sleep(ms)`, `wait(ms)`, `join(ms)`, `park` có timeout |
| `TERMINATED` | `run()` đã kết thúc |

```
            start()                    được CPU lên lịch
   NEW ───────────────▶ RUNNABLE ◀──────────────────────────────┐
                         │  │  │                                │
        chờ monitor      │  │  │  wait()/join()/park()          │
     ┌───────────────────┘  │  └──────────────▶ WAITING ────────┤
     ▼                      │                                   │
  BLOCKED ──── được vào ────┤  sleep(ms)/wait(ms)/...           │
                            └──────────────▶ TIMED_WAITING ─────┘
                         run() xong
   RUNNABLE ────────────────────────────────▶ TERMINATED
```

Hai điều dễ nhầm:

- **`BLOCKED` và `WAITING` khác nhau.** `BLOCKED` chỉ dành cho việc tranh khóa `synchronized` (monitor). Chờ vì
  lý do khác (chờ thread khác báo, chờ hết giờ) là `WAITING` hoặc `TIMED_WAITING`.
- **`RUNNABLE` không có nghĩa "đang dùng CPU".** Nó có nghĩa "không bị chặn theo các loại ở trên". Một thread
  `RUNNABLE` có thể đang chạy trên CPU, đang xếp hàng chờ tới lượt CPU, hoặc đang ở trong một lời gọi hệ thống.

## 3. Đừng nhầm với trạng thái của thread pool

Ở bài M2.1 bạn từng hỏi pool có những state nào. Có **hai** thứ khác nhau cùng dùng chữ "state":

| | Của ai | Giá trị |
|---|---|---|
| `Thread.State` | **Từng thread** | `NEW`, `RUNNABLE`, `BLOCKED`, `WAITING`, `TIMED_WAITING`, `TERMINATED` |
| Vòng đời `ThreadPoolExecutor` | **Cả pool** | `RUNNING`, `SHUTDOWN`, `STOP`, `TIDYING`, `TERMINATED` |

Cả hai đều có chữ `TERMINATED` nhưng không liên quan nhau: pool `TERMINATED` khi mọi worker đã kết thúc và hàng
đợi trống.

## 4. Worker của server đang ở trạng thái nào

Worker `http-worker-N` làm vòng lặp: lấy một việc từ hàng đợi, chạy, rồi lấy tiếp. Khi không có việc, nó chờ
trên hàng đợi. Khi đang chạy `WorkHandler`, trạng thái tùy workload làm gì: đốt CPU, ngủ, chờ khóa...

Pool cũng **tạo worker lười**: `newFixedThreadPool(5)` không tạo sẵn 5 thread. Nó tạo thêm một thread mỗi khi có
việc mới và chưa đủ 5. Vì vậy đừng giả định cả 5 worker luôn tồn tại.

### Đọc trạng thái bằng `jstack`

```bash
jstack <pid>
```

`<pid>` là số tiến trình của server (`pgrep -f ServerMain`). Mỗi thread một khối, ví dụ:

```
"http-worker-1" #15 prio=5 ... waiting on condition
   java.lang.Thread.State: WAITING (parking)
```

Một bảng gợi ý khi đọc thread dump của server (đây là **giả thuyết cần kiểm chứng**, không phải kết luận):

| Cái bạn thấy | Có thể là | Cần kiểm tra thêm |
|---|---|---|
| Nhiều worker `RUNNABLE`, CPU gần 100% | Server bị giới hạn bởi CPU | Đo CPU thật bằng công cụ hệ điều hành |
| Nhiều worker `BLOCKED` | Tranh chấp khóa `synchronized` | Xem stack: đang chờ monitor nào |
| Worker `TIMED_WAITING` trong `sleep` | Workload đang ngủ, không dùng CPU | Có phải đúng ý định của bài toán không |
| Worker đều `WAITING` mà client vẫn chậm | Server rảnh, nghẽn nằm chỗ khác | Client, mạng, hoặc request chưa tới server |

## 5. Vì sao trạng thái liên quan tới context switching

Trên 1 vCPU, tại mỗi thời điểm chỉ một thread chạy được. Nếu 4 worker cùng `RUNNABLE` đốt CPU, hệ điều hành
luân phiên cho từng thread chạy một lát (time slice). Mỗi lần đổi thread là một **context switch**: lưu trạng thái
thread cũ, nạp trạng thái thread mới. Đó là một phần lý do "thêm thread không tạo thêm CPU" ở bài M2.2. Mình chưa đo
chi phí này trên máy bạn; M5 sẽ đo.

## 6. Mentor đã chuẩn bị gì trong code

| File | Thay đổi |
|---|---|
| `ThreadStates.java` (mới) | Khung: hai method ném `UnsupportedOperationException("TODO M2.6 bước 1")` |

Test mới: `ThreadStatesTest` (6 test) và `WorkerStatesTest` (3 test). Test thứ hai chạy server thật và đọc trạng thái
của các `http-worker-*`.

## 7. Bài thực hành

### Bước 0: dự đoán trước khi code

Mentor đã chạy một thí nghiệm trên máy này: tạo thread cho từng tình huống dưới đây, rồi in `getState()`.
**Trước khi xem kết quả**, bạn ghi dự đoán trạng thái cho từng dòng, trả lời trong chat:

| # | Tình huống | Dự đoán của bạn |
|---|---|---|
| 1 | `new Thread(...)` chưa gọi `start()` | |
| 2 | Đang chạy vòng lặp `while (flag) { }` | |
| 3 | Chờ vào khối `synchronized` đang bị thread khác giữ | |
| 4 | `Object.wait()` | |
| 5 | `Thread.sleep(60000)` | |
| 6 | `otherThread.join()` | |
| 7 | `ReentrantLock.lock()` khi khóa đang bị thread khác giữ | |
| 8 | `Semaphore.acquire()` khi hết permit | |
| 9 | `CountDownLatch.await(60, TimeUnit.SECONDS)` | |
| 10 | `socket.getInputStream().read()` khi chưa có dữ liệu | |
| 11 | `run()` đã kết thúc | |

Đoán sai là bình thường, chính chỗ sai mới dạy được nhiều nhất. Sau khi bạn gửi dự đoán, mình sẽ đưa kết quả thật.

### Bước 1: viết `ThreadStates`

```bash
./scripts/test.sh
```

Trước khi bạn sửa gì: **85/94** pass (9 test mới fail).

- `countByState(prefix)`: lấy mọi thread đang sống bằng `Thread.getAllStackTraces().keySet()`, giữ các thread có
  tên bắt đầu bằng `prefix`, đếm theo `getState()`. Dùng `EnumMap<Thread.State, Integer>` (sắp theo thứ tự khai báo
  của enum) và chỉ đưa vào trạng thái có ít nhất một thread. `null` thì ném `NullPointerException`.
- `describe(counts)`: ghép `"RUNNABLE=1, WAITING=2"` theo thứ tự khai báo của `Thread.State`, rỗng thì `"none"`.

Kỳ vọng: **94/94**. Chạy ba lần liên tiếp, cả ba phải xanh (trạng thái thread đổi theo thời gian, nên test có thể
nhạy với cách bạn đọc).

### Kết quả thí nghiệm của bước 0 (mentor chạy trên máy này, JDK 8, một lần chạy)

| # | Tình huống | Trạng thái |
|---|---|---|
| 1 | Chưa `start()` | `NEW` |
| 2 | `while (flag) { }` | `RUNNABLE` |
| 3 | Chờ vào `synchronized` đang bị giữ | `BLOCKED` |
| 4 | `Object.wait()` | `WAITING` |
| 5 | `Thread.sleep(60000)` | `TIMED_WAITING` |
| 6 | `otherThread.join()` | `WAITING` |
| 7 | `ReentrantLock.lock()` bị giữ | `WAITING` (không phải `BLOCKED`) |
| 8 | `Semaphore.acquire()` hết permit | `WAITING` |
| 9 | `CountDownLatch.await(60, SECONDS)` | `TIMED_WAITING` |
| 10 | `socket.getInputStream().read()` chưa có dữ liệu | **`RUNNABLE`** |
| 11 | `run()` đã kết thúc | `TERMINATED` |

Dòng 10: thread chờ socket **không dùng CPU** nhưng JVM vẫn báo `RUNNABLE`, vì việc chờ nằm ở hệ điều hành chứ
không phải ở các cơ chế do JVM quản lý (monitor, `wait`, `park`, `sleep`). Số thread `RUNNABLE` vì vậy không phải
số thread đang dùng CPU.

### Bước 2: thread dump của server thật

Terminal 1:

```bash
./scripts/run-server.sh 8080
```

Terminal 2, server đang rảnh (sau một request):

```bash
curl -s -o /dev/null "http://127.0.0.1:8080/work?durationMs=5"
```

```bash
jstack $(pgrep -f "ServerMain 8080") | grep -A1 '"http-worker'
```

Rồi tạo tải và chụp ngay trong lúc `ab` chạy (`ab` chạy nền bằng `&`):

```bash
ab -n 400 -c 4 "http://127.0.0.1:8080/work?durationMs=100" > /dev/null 2>&1 &
```

```bash
sleep 1; jstack $(pgrep -f "ServerMain 8080") | grep -A1 '"http-worker'
```

Trước khi chạy hãy đoán: có bao nhiêu worker, mỗi worker ở trạng thái nào? Mentor chạy một lần trên máy này
(cổng 18082, JDK 8):

| Tình huống | Số worker | Trạng thái |
|---|---|---|
| Vừa khởi động, chưa có request | 0 | không có thread `http-worker-*` |
| Sau một request `curl`, rảnh | 2 | cả 2 `WAITING (parking)` |
| Đang chịu `ab -c 4`, `durationMs=100` | 5 | 4 `RUNNABLE`, 1 `WAITING` |
| Sau khi `ab` xong | 5 | cả 5 `WAITING (parking)` |

Rút ra: pool tạo worker lười; 4 `RUNNABLE` khớp `WORK_MAX_CONCURRENT`; worker thứ 5 là worker dự phòng của M2.4 và
rảnh nên ở `WAITING`; sau tải các worker không biến mất mà quay về chờ việc. Đây là ảnh chụp tại một thời điểm,
không phải số liệu trung bình.

## 8. Quiz

1. `BLOCKED` khác `WAITING` ở điểm nào? Cho một ví dụ code dẫn tới mỗi trạng thái.
2. Vì sao một thread chờ dữ liệu socket lại hiện `RUNNABLE`? Điều này nghĩa là gì khi bạn đếm số worker `RUNNABLE` để
   kết luận server đang bị giới hạn bởi CPU?
3. Trạng thái `TERMINATED` của `Thread.State` và `TERMINATED` của `ThreadPoolExecutor` khác nhau thế nào?
4. Trong test `WorkerStatesTest` workload dùng `await` có timeout thì worker là `TIMED_WAITING`, còn workload đốt CPU
   thì worker là `RUNNABLE`. Mỗi trường hợp cho bạn biết gì về workload? Vì sao cả hai trường hợp worker dự phòng
   (thứ 5) đều ở `WAITING`?
5. Vì sao test đọc trạng thái trong vòng lặp chờ (poll) có thời hạn thay vì đọc đúng một lần?
