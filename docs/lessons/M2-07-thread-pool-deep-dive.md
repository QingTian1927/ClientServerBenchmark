# M2 · Bài 7 (đào sâu): Thread pool

Bài này sinh ra từ nhận xét của mentor: bạn mới biết đúng một loại pool. Mục tiêu: biết `ThreadPoolExecutor` hoạt động
thế nào bên trong, các tham số, các lựa chọn thay thế, và chọn loại nào cho bài toán nào. Phần này cũng là nền cho
M3.3 (client gửi theo RPS) và M5 (tuning).

## 1. `ThreadPoolExecutor`: bảy tham số

```java
new ThreadPoolExecutor(
    corePoolSize,        // số thread "ở lại"
    maximumPoolSize,     // số thread tối đa
    keepAliveTime, unit, // thread VƯỢT core rảnh quá khoảng này thì bị thu hồi
    workQueue,           // hàng đợi chứa việc chưa có thread
    threadFactory,       // cách tạo thread (tên, daemon, ưu tiên)
    handler);            // làm gì khi pool không nhận thêm được
```

Mọi pool trong `java.util.concurrent.Executors` (`newFixedThreadPool`, `newCachedThreadPool`...) chỉ là
`ThreadPoolExecutor` với bộ tham số cụ thể.

### Thứ tự khi có việc mới (`execute`)

```
1. Số thread < core?                 → TẠO thread mới chạy việc này (dù các thread khác đang rảnh)
2. Ngược lại, hàng đợi còn chỗ?      → ĐẶT việc vào hàng đợi
3. Ngược lại, số thread < max?       → TẠO thread mới (vượt core) chạy việc này
4. Ngược lại                         → TỪ CHỐI (gọi handler)
```

Ba hệ quả hay bị bỏ sót:

- **Thread vượt core chỉ được tạo khi hàng đợi ĐẦY**, không phải khi core đang bận.
- **Hàng đợi không giới hạn thì `max` vô nghĩa**: bước 3 không bao giờ tới.
- **Pool tạo thread lười**: chưa có việc thì chưa có thread (bạn đã thấy ở `jstack` M2.6). `prestartAllCoreThreads()` tạo sẵn.

Có thêm `allowCoreThreadTimeOut(true)`: cho cả thread core cũng bị thu hồi khi rảnh.

## 2. Các loại hàng đợi

| Hàng đợi | Giới hạn | Đặc điểm | Hợp khi |
|---|---|---|---|
| `LinkedBlockingQueue` (không đối số) | Không | Việc chờ vô hạn, `max` bị bỏ qua | Tải ổn định, chấp nhận hàng đợi dài |
| `ArrayBlockingQueue(n)` | Có (n) | Mảng cố định, một khóa cho cả hai đầu | Cần chặn bộ nhớ và biết lúc nào quá tải |
| `SynchronousQueue` | 0 | Không chứa gì: giao thẳng việc cho một thread rảnh, nếu không thì pool tạo thread mới | Việc ngắn, nhiều, muốn không chờ |
| `PriorityBlockingQueue` | Không | Lấy việc theo thứ tự ưu tiên | Có việc quan trọng hơn |
| `DelayedWorkQueue` | Không | Chỉ dùng nội bộ cho scheduler | (không tự dùng) |

## 3. Chính sách từ chối (`RejectedExecutionHandler`)

| Chính sách | Hành vi | Rủi ro |
|---|---|---|
| `AbortPolicy` (mặc định) | Ném `RejectedExecutionException` | Phải có nơi xử lý ngoại lệ |
| `CallerRunsPolicy` | Thread gọi `execute` tự chạy việc đó | Làm chậm bên gửi (backpressure), nhưng nếu bên gửi là thread nhận kết nối thì dừng luôn việc nhận |
| `DiscardPolicy` | Lặng lẽ bỏ việc | Mất việc mà không ai biết |
| `DiscardOldestPolicy` | Bỏ việc cũ nhất trong hàng đợi rồi thử lại | Mất việc cũ |

Nối với M2.4: `HttpServer` của JDK gọi `executor.execute(...)` cho việc "đọc và xử lý request". Nếu pool ném
`RejectedExecutionException`, client không nhận được gì (đã đo). `CallerRunsPolicy` ở đó thì thread của `HttpServer`
tự xử lý request, nên nó không nhận kết nối mới trong lúc đó.

## 4. `Executors`: các lớp tiện ích và bẫy

| Hàm | Thực chất | Bẫy |
|---|---|---|
| `newFixedThreadPool(n)` | core=max=n, `LinkedBlockingQueue` không giới hạn | Hàng đợi vô hạn: quá tải thì bộ nhớ và độ trễ tăng vô hạn (M2.4) |
| `newCachedThreadPool()` | core=0, max=`Integer.MAX_VALUE`, `SynchronousQueue`, keepAlive 60 s | Số thread không giới hạn: tải đột biến tạo hàng nghìn thread |
| `newSingleThreadExecutor()` | Một thread, hàng đợi vô hạn, bọc để không chỉnh được | Như fixed(1) |
| `newScheduledThreadPool(n)` | `ScheduledThreadPoolExecutor` | Xem mục 6 |
| `newWorkStealingPool()` | `ForkJoinPool` với số thread = số CPU | Mục 5 |

Quy tắc thực tế: ở production hãy dựng `ThreadPoolExecutor` bằng tay để **chọn rõ** queue và handler, thay vì để
`Executors` chọn giúp.

## 5. Các họ pool khác

- **`ForkJoinPool`** và **work stealing**: mỗi thread có hàng đợi riêng (deque); thread rảnh "ăn trộm" việc từ cuối
  hàng đợi của thread bận. Hợp với nhiều việc nhỏ, CPU-bound, có thể tách nhỏ đệ quy. Có một pool dùng chung
  `ForkJoinPool.commonPool()` mà `parallelStream()` và `CompletableFuture.supplyAsync(...)` (khi không truyền executor)
  đều dùng. **Cẩn thận**: nếu việc chặn I/O chạy trong common pool, bạn làm đói mọi thứ khác dùng pool đó.
- **Virtual thread** (Java 21, **không có** trong JDK 17 của bạn): thread siêu nhẹ do JVM lập lịch, tạo cho mỗi việc
  một cái, dành cho việc chờ I/O nhiều. Với việc CPU-bound như `/work` của bạn nó không thêm CPU.
- **Thread riêng cho mỗi việc** (`new Thread(...)`): đơn giản nhưng không giới hạn, không tái sử dụng.

## 6. `ScheduledThreadPoolExecutor`

Chạy việc sau một độ trễ hoặc định kỳ. Client của M3.3 sẽ dùng nó để phát request đúng nhịp.

| Hàm | Ý nghĩa |
|---|---|
| `schedule(task, delay, unit)` | Chạy một lần sau `delay` |
| `scheduleAtFixedRate(task, initial, period, unit)` | Các lần chạy cách nhau **đúng `period` tính từ lúc bắt đầu** lần trước. Nếu việc lâu hơn `period`, lần sau bắt đầu ngay khi lần trước xong, không chạy chồng lên nhau |
| `scheduleWithFixedDelay(task, initial, delay, unit)` | Lần sau bắt đầu `delay` **sau khi lần trước kết thúc** |

Bẫy kinh điển: **nếu việc ném exception, các lần chạy sau bị hủy mà không có lời báo nào.** Luôn bọc thân việc trong
`try/catch`.

## 7. Chọn cỡ pool

| Loại việc | Gợi ý | Lý do |
|---|---|---|
| CPU-bound | Số thread xấp xỉ số CPU (hoặc CPU + 1) | Thêm thread không thêm CPU, chỉ thêm chuyển ngữ cảnh |
| I/O-bound | Số CPU × (1 + thời gian chờ / thời gian tính toán) | Thread chờ không dùng CPU, nên có thể nhiều hơn số CPU |
| Hỗn hợp | Tách thành hai pool | Việc chờ không được chặn việc tính |

Công thức bên dưới là **hướng dẫn để thử**, không phải đáp án: số đúng phải đo (M5).

Áp dụng cho server của bạn: `/work` là CPU-bound (5 ms CPU thật), mục tiêu độ trễ dưới 100 ms. Định luật Little nói
số việc đang ở trong hệ thống = tốc độ đến × thời gian ở trong hệ thống. Với 1 vCPU đã bão hòa, trần là 200 RPS và
độ trễ xấp xỉ (số việc đang chạy) × 5 ms; nên 20 việc đồng thời cho độ trễ ~100 ms, còn 4 việc cho ~20 ms. Đó là
suy luận từ giả định, chưa đo.

## 8. Quan sát pool đang chạy

`getPoolSize()`, `getActiveCount()`, `getQueue().size()`, `getLargestPoolSize()`, `getCompletedTaskCount()`,
`getTaskCount()`. Có thể ghi đè `beforeExecute` và `afterExecute` để đo thời gian chờ và thời gian chạy của từng việc.

## 9. Bài thực hành

### Bước 0: dự đoán (phòng thí nghiệm `PoolLab`)

Chương trình `PoolLab` gửi 10 việc (mỗi việc ngủ 300 ms) liên tục, không chờ, vào từng cấu hình dưới đây. Với mỗi
kịch bản hãy dự đoán trong chat **trước khi chạy**: số việc được nhận, số bị từ chối, số thread nhiều nhất, tổng thời gian.

| Kịch bản | Cấu hình |
|---|---|
| A | core=2, max=2, `LinkedBlockingQueue` không giới hạn |
| B | core=0, max=`Integer.MAX_VALUE`, `SynchronousQueue` |
| C | core=2, max=4, `ArrayBlockingQueue(2)`, `AbortPolicy` |
| D | core=2, max=4, `LinkedBlockingQueue` không giới hạn |
| E | core=2, max=2, `ArrayBlockingQueue(2)`, `CallerRunsPolicy` (việc quá tải chạy trên thread nào? thời gian *gửi xong* có bằng ~0 không?) |
| F | `ScheduledThreadPoolExecutor` 1 thread, việc 300 ms, chu kỳ 100 ms, quan sát 1,5 giây: `scheduleAtFixedRate` và `scheduleWithFixedDelay` mỗi cái bắt đầu bao nhiêu lần? |
| G | `CompletableFuture.supplyAsync(...)` chạy trên thread nào khi máy có 10 CPU, và khi JVM thấy chỉ 1 CPU? |

Sau khi bạn dự đoán, chạy:

```bash
jdk17
./scripts/test.sh
java -cp out/build/classes:out/build/test-classes com.benchmark.lab.PoolLab
```

Kịch bản G chạy riêng bằng chương trình nhỏ nằm ngoài repo; mình sẽ đưa kết quả sau khi bạn trả lời.

### Kết quả PoolLab (mentor chạy một lần trên máy này, JDK 17)

| Kịch bản | Nhận | Từ chối | Thread nhiều nhất | Thời gian |
|---|---|---|---|---|
| A: core=2, max=2, hàng đợi vô hạn | 10 | 0 | 2 | ~1526 ms |
| B: `SynchronousQueue`, max vô hạn | 10 | 0 | 10 | ~305 ms |
| C: core=2, max=4, `ArrayBlockingQueue(2)` | 6 | 4 | 4 | ~608 ms |
| D: core=2, max=4, hàng đợi vô hạn | 10 | 0 | 2 | ~1520 ms |
| E: `CallerRunsPolicy` | 10 | 0 | 2 | gửi xong ~911 ms; `main` tự chạy 3 việc |
| F: 1 thread, việc 300 ms, chu kỳ 100 ms, 1,5 giây | `scheduleAtFixedRate` bắt đầu ~2, 306, 611, 916, 1220 ms (5 lần); `scheduleWithFixedDelay` bắt đầu ~0, 409, 819, 1229 ms (4 lần) | | | |

C: việc 1, 2 tạo thread; 3, 4 vào hàng đợi; 5, 6 tạo thread 3, 4 (nhận chính việc vừa đến); 7 đến 10 bị từ chối.
Thread vượt core nhận việc vừa đến, không lấy từ hàng đợi, nên việc 5 và 6 chạy trước việc 3 và 4.

G: `CompletableFuture.supplyAsync` không truyền executor. Với 10 CPU chạy trên `ForkJoinPool.commonPool-worker-N` (daemon);
với 1 CPU (`-XX:ActiveProcessorCount=1`) JDK tạo một `Thread-N` mới, không phải daemon, cho mỗi việc.
Luôn truyền executor của mình vào `supplyAsync`.

### Bước 1: `PoolFactories`

Viết `boundedFixed`, `elastic`, `directHandoff`, `callerRuns`, `describe` trong
`src/main/java/com/benchmark/concurrent/PoolFactories.java`. Javadoc mô tả hành vi, test (`PoolFactoriesTest`,
8 test) là đặc tả. Mọi hàm dựng bằng constructor `ThreadPoolExecutor`, không dùng `Executors`.

Lưu ý: test chỉ chạy được khi cả dự án biên dịch. Hiện `WorkClient` (M3.1) của bạn đang viết dở, nên hãy làm cho nó
biên dịch được trước (có thể để `get` ném `UnsupportedOperationException` như khung).

Trước khi bạn sửa gì, với `WorkClient` ở dạng khung: **103/111** pass (8 test mới fail). Kỳ vọng sau cùng: **111/111**
nếu M3.1 cũng đã xong, chạy ba lần liên tiếp đều xanh.

## 10. Quiz

1. Pool có core=2, max=4, hàng đợi `ArrayBlockingQueue(2)`. Giải thích từng bước điều gì xảy ra với 7 việc dài
   gửi liên tiếp (thread nào được tạo khi nào, việc nào chờ, việc nào bị từ chối).
2. Vì sao `newFixedThreadPool` nguy hiểm khi quá tải còn `newCachedThreadPool` nguy hiểm theo cách ngược lại?
3. **Tình huống:** bạn cần pool cho (a) server `com.sun.net.httpserver` chạy `/work` 5 ms CPU, (b) client gửi
   1.000 request/giây đang chờ response, (c) tác vụ nền ghi log. Mỗi trường hợp chọn loại pool nào (hoặc cơ chế
   khác), cỡ thế nào, hàng đợi và chính sách từ chối ra sao, và vì sao?
