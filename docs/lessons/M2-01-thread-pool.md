# M2 · Bài 1: Thread và thread pool

## 1. Mục tiêu

Hiểu thread, thread pool và race condition cơ bản; cho server xử lý nhiều request đồng thời.
CPU workload 5 ms làm ở bài sau.

## 2. Process và thread

| | Process | Thread |
|---|---|---|
| Là gì | Chương trình đang chạy (một JVM) | Một luồng thực thi trong process |
| Bộ nhớ | Riêng | **Chung heap** với các thread khác; **riêng stack** |
| Hệ quả | Cô lập | Chia sẻ object dễ, nhưng dễ ghi đè lẫn nhau |

Biến local nằm trên stack nên mỗi thread có bản riêng. Field của object nằm trên heap nên dùng chung.

## 3. Tạo và chạy thread

```java
Runnable task = () -> System.out.println(Thread.currentThread().getName());
Thread thread = new Thread(task, "worker");
thread.start();   // xin JVM chạy task trên thread mới
thread.join();    // thread hiện tại chờ thread kia xong
```

`Runnable` là **việc cần làm**, `Thread` là **người làm**. Một `Thread` chỉ `start()` được một lần;
lần hai ném `IllegalThreadStateException`.

## 4. Thread pool

Tạo thread cho từng request thì tốn chi phí tạo, và 10.000 request thành 10.000 thread (mỗi thread tốn bộ nhớ
cho stack). Thread pool giữ một số thread cố định và tái sử dụng chúng.

```java
ExecutorService pool = Executors.newFixedThreadPool(2);
try {
    Future<Integer> answer = pool.submit(() -> 21 * 2);
    System.out.println(answer.get());   // chờ kết quả
} finally {
    pool.shutdown();
}
```

Bên trong `newFixedThreadPool(n)`:

```
submit(task)
   ├─ chưa đủ n thread → tạo thread mới (qua ThreadFactory) chạy task
   └─ đủ n thread      → xếp task vào hàng đợi (KHÔNG giới hạn)

mỗi worker: lặp { lấy task từ hàng đợi → chạy }
```

| Method | Ý nghĩa |
|---|---|
| `shutdown()` | Không nhận task mới, chạy nốt task đã nhận. Không chờ |
| `shutdownNow()` | Interrupt các worker, trả về task chưa chạy |
| `awaitTermination(...)` | Chờ pool dừng hẳn, có thời hạn |

**Daemon thread:** thread mà JVM **không chờ**. Khi mọi thread thường (non-daemon) đã xong, JVM thoát và dừng
daemon thread giữa chừng. Thread thường thì JVM chờ tới khi nó kết thúc. Thread của pool mặc định là thread
thường, đứng chờ task mãi, nên không `shutdown()` thì chúng không tự biến mất và giữ JVM sống.

Hàng đợi không giới hạn nghĩa là khi quá tải, task dồn lại, latency và bộ nhớ tăng. Sẽ xử lý ở bài sau.

## 5. ThreadFactory

Pool gọi `ThreadFactory` mỗi khi cần thread mới. Đặt tên rõ giúp đọc log và thread dump
(`http-worker-3` thay vì `pool-1-thread-3`).

```java
ThreadFactory factory = task -> new Thread(task, "demo");
```

## 6. Race condition

`count++` là ba bước: đọc, cộng, ghi.

```
count = 5
Thread A đọc 5
Thread B đọc 5
Thread A ghi 6
Thread B ghi 6     → hai lần tăng nhưng chỉ được 6
```

`AtomicInteger.incrementAndGet()` làm cả ba bước thành một thao tác không bị chen ngang và trả về giá trị mới.

## 7. HttpServer và executor

- Không gọi `setExecutor`: một thread vừa nhận connection, vừa đọc request, vừa chạy handler.
- Một client gửi header dở dang làm thread đó ngồi chờ, mọi request khác bị chặn (đã kiểm tra trên JDK 8).
- `setExecutor(pool)` phải gọi **trước** `start()`.
- `HttpServer.stop()` **không** shutdown executor của bạn (đã kiểm tra trên JDK 8). `stop()` chỉ đóng "cửa quán"
  (ngừng nhận connection); pool là "đầu bếp" do bạn thuê nên bạn phải tự gọi `workers.shutdown()`.
- Quên `shutdown()` thì mỗi lần `start()`/`stop()` để lại tối đa 4 thread sống. Test
  `stop_terminatesWorkerThreads` sẽ đỏ với thông báo `workers still alive: [...]`.

## 8. Liên hệ Capstone

Thread pool giúp khi thread phải **chờ** (mạng, I/O, client chậm). Nó không tạo thêm CPU: nếu 5 ms là CPU time
thật trên server 1 vCPU thì trần lý thuyết vẫn là 200 RPS dù có bao nhiêu thread. Số thread phù hợp chỉ biết
sau khi đo.

## 9. Bài thực hành

```bash
./scripts/test.sh
```

Trước khi bạn sửa gì: **44/53** pass.

### Bước 1: `NamedThreadFactory` (test: `NamedThreadFactoryTest`)

1. Constructor nhận `prefix`; `null` → `NullPointerException` ngay.
2. `newThread(task)` trả thread **chưa start**, chạy đúng `task`.
3. Tên là `prefix + số`, số bắt đầu từ 1, riêng cho từng factory.
4. Gọi `newThread` từ nhiều thread cùng lúc không được trùng tên.

Kỳ vọng: **50/53**.

### Bước 2: dùng pool trong `HttpBenchmarkServer` (test: `ServerConcurrencyTest`)

1. `start()` tạo fixed thread pool 4 thread (con số tạm), thread tên `http-worker-N`, gắn vào server.
2. `stop()` dừng server rồi shutdown pool.
3. `start()` lại sau `stop()` vẫn phục vụ được.

Kỳ vọng: **53/53**.

## 10. Quiz

1. Đoạn dưới in gì? Vì sao?
   ```java
   Thread t = new Thread(() -> System.out.println(Thread.currentThread().getName()), "worker");
   t.run();
   t.start();
   ```
2. Nếu bộ đếm trong factory là `int` thường, chuyện gì có thể xảy ra? Test pass một lần có chứng minh code đúng?
3. Pool có 4 thread, 4 client cùng gửi header dở dang rồi im lặng. Request thứ 5 ra sao?
4. Vì sao `stop()` phải shutdown pool?
