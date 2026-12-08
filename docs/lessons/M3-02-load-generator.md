# M3 · Bài 2 và 3: Gom kết quả và bộ phát tải

Hai bài M3.2 và M3.3 của kế hoạch cũ được gộp (theo nhận xét của mentor: đi nhanh hơn, học cả các lựa chọn thay thế).
Cuối bài bạn có một client phát **đúng 1.000 RPS** (hoặc mức bạn chọn), không chờ response, tự đếm kết quả an toàn
đa luồng. Đây chính là công cụ mà M5 (tuning) sẽ dùng.

| Phần | Bạn viết | Dùng lại từ |
|---|---|---|
| M3.2 | `ResultCollector` | M2.5 đồng bộ hóa |
| M3.3a | `WorkClient.getAsync` | M3.1 phân loại kết quả, `CompletableFuture` |
| M3.3b | `LoadGenerator.run` | M2.7 `ScheduledThreadPoolExecutor`, M2.4 giới hạn đồng thời |

## 1. Hai cách tạo tải: closed loop và open loop

**Closed loop**: mỗi "người dùng" gửi một request, **chờ response**, rồi mới gửi tiếp. Tốc độ phát phụ thuộc
tốc độ server trả lời: server chậm thì client tự phát chậm theo. `ab -c 4` (bạn đã dùng ở M2.4) là closed loop với 4 luồng.

**Open loop**: request đến theo **lịch cố định** (ví dụ cứ 1 ms một request ở 1.000 RPS), bất kể request trước đã
xong hay chưa. Đây mới là cách mô phỏng người dùng thật: người dùng thật không chờ nhau.

| | Closed loop | Open loop |
|---|---|---|
| Server chậm đi | Client tự giảm tải: **che giấu** quá tải | Tải giữ nguyên: hàng đợi và độ trễ **lộ ra** |
| Đo "server chịu được bao nhiêu RPS" | Sai: số đo là tốc độ client + server cùng tạo ra | Đúng nghĩa |
| Đo độ trễ khi quá tải | Đẹp hơn thực tế | Thực tế |
| Cài đặt | Vòng lặp + thread | Bộ hẹn giờ + gửi không chặn |

Đề bài đặt mục tiêu 1.000 RPS và p95 dưới 200 ms: đó là mục tiêu **open loop**. Một client closed loop 4 luồng
không thể "ép" server quá tải theo cách đề bài cần xem.

### Coordinated omission (bỏ sót có phối hợp)

Giả sử mục tiêu là 100 RPS (cứ 10 ms một request) và server **đứng 1 giây** ở giây thứ 5. Client closed loop một luồng
bị kẹt 1 giây ở đúng một request. Nó chỉ ghi nhận **một** request chậm (1.000 ms) trong khi theo lịch đáng lẽ có
100 request phải gửi trong giây đó, và người dùng thật của 100 request này đều phải chờ. Số liệu của client closed loop
**bỏ sót** 99 request chậm, nên p95 và p99 trông đẹp một cách giả tạo. Đây là ví dụ tính tay, không phải số đo.

Cách chống: **tính độ trễ từ giờ DỰ ĐỊNH gửi**, không từ giờ gửi thật. Nếu bộ phát bị trễ nhịp (hoặc server nghẽn kéo
theo), phần chờ đó vẫn nằm trong độ trễ. Đó là lý do `getAsync(durationMs, intendedStartNanos)` nhận giờ dự định gửi
(câu hỏi Q4 bạn đã đưa mentor; hiện bạn chọn giả định này, mentor chưa xác nhận trực tiếp).

### Công cụ có sẵn (đọc tài liệu của chúng, mình chưa chạy ở đây)

| Công cụ | Kiểu | Ghi chú |
|---|---|---|
| `ab` | closed loop (`-c` luồng) | Bạn đã dùng; đủ cho khảo sát nhanh |
| `wrk` | closed loop (luồng x kết nối) | Rất nhanh; không có chế độ tốc độ cố định |
| `wrk2` | open loop, tốc độ cố định (`-R`) | Bản `wrk` do Gil Tene sửa để tránh coordinated omission |
| `vegeta` | open loop, tốc độ cố định | Mô hình "attack rate" |
| JMeter, Gatling, k6 | cả hai, tùy cấu hình | Gatling và k6 có chế độ "tốc độ đến" (open model) |

Vì sao vẫn tự viết? Đề bài yêu cầu client Java tự sinh báo cáo (M4), và hiểu cơ chế bên trong là mục tiêu học.

## 2. `ResultCollector`: nhiều thread cùng ghi (M3.2)

Khi chạy `sendAsync`, hàm xử lý khi xong (`whenComplete`) **không chạy trên thread của bạn**. Thí nghiệm
(JDK 17, máy này): nó chạy trên `ForkJoinPool.commonPool-worker-1`; khi JVM chỉ thấy 1 CPU
(`-XX:ActiveProcessorCount=1`) thì chạy trên một `Thread-N` tạo riêng (lại là hiệu ứng ở kịch bản G của M2.7).
Vậy `record()` bị gọi **từ nhiều thread cùng lúc**: đây đúng là bài M2.5 trong một bối cảnh mới.

Cần ghi hai thứ: **đếm theo loại** và **độ trễ của từng request** (M4 cần mọi độ trễ để tính p50, p95, p99).
Và `snapshot()` phải **nhất quán**: số độ trễ luôn bằng tổng số kết quả (bất biến nhiều trường, giống
`inFlight/peak` của M2.5).

### Các lựa chọn cài đặt bộ đếm (landscape)

| Cách | Cơ chế bên trong | Hợp khi | Hạn chế |
|---|---|---|---|
| `synchronized` / `ReentrantLock` | Một khóa: mọi thread xếp hàng | Bất biến nhiều trường, đơn giản nhất | Tranh chấp khi rất nhiều thread |
| `AtomicLong` | Vòng lặp CAS (đọc, tính, ghi nếu chưa ai đổi, không thì thử lại) | Một biến độc lập | Nhiều thread cùng tranh một ô nhớ thì CAS thất bại và thử lại nhiều |
| `LongAdder` | Chia thành nhiều ô (`Cell[]`), mỗi thread tăng ô của nó, `sum()` cộng lại | Đếm với tranh chấp rất cao | `sum()` không phải ảnh chụp nguyên tử, **không** bảo vệ bất biến nhiều trường |
| Mỗi thread một bộ đếm riêng rồi gộp | Không tranh chấp khi ghi | Rất nhiều ghi, ít đọc | Phức tạp hơn; công cụ thật dùng cách này với histogram (HdrHistogram) |

Hệ quả cho bài này: bạn cần **bất biến giữa số đếm và danh sách độ trễ**, nên các cách "mỗi biến một cơ chế khác nhau"
đọc rời (ví dụ `LongAdder` cho đếm và hàng đợi không khóa cho độ trễ) sẽ cho ảnh chụp lệch nhau khi đang ghi.
Một khóa quanh cả hai là lựa chọn an toàn; tốc độ khác biệt chỉ đáng kể ở tải rất cao (xem thí nghiệm).

**Thí nghiệm `CounterLab`**: so sánh `Plain` (không đồng bộ), `Synchronized`, `Locked`, `Atomic`, `Adder` với 1, 2, 4, 8 thread,
mỗi thread tăng 5.000.000 lần.

```bash
java -cp out/build/classes:out/build/test-classes com.benchmark.lab.CounterLab
```

Hãy **dự đoán trước khi chạy** (bước 0).

## 3. `getAsync`: gửi không chặn (M3.3a)

`HttpClient.sendAsync(request, handler)` trả về `CompletableFuture<HttpResponse<T>>` **ngay lập tức**. Đo trên máy này:
`sendAsync` trả về sau khoảng 0,08 ms, trong khi response về sau khoảng 106 ms (workload ngủ 100 ms).

Những thứ đã đo để bạn khỏi đoán:

| Quan sát (JDK 17) | Ý nghĩa |
|---|---|
| `HttpClient.executor()` trả `Optional.empty` nếu bạn không đặt | Dùng pool nội bộ; thread tên `HttpClient-1-Worker-N` (daemon) và `HttpClient-1-SelectorManager` (một thread theo dõi nhiều socket) |
| `version()` mặc định là `HTTP_2` | Với `http://` thuần và server HTTP/1.1 của bạn thì thực tế chạy HTTP/1.1; có thể ép bằng `.version(HttpClient.Version.HTTP_1_1)` |
| Timeout và lỗi kết nối đều tới **trong `CompletionException`** | `HttpTimeoutException` và `ConnectException` là **nguyên nhân** (`getCause()`), không phải exception ngoài cùng |
| `whenComplete`/`handle` chạy trên thread của JDK | Code trong đó phải nhanh và an toàn đa luồng |

Điểm bẫy cần tự nghĩ: ở `get()` bạn bắt `HttpTimeoutException` trực tiếp. Ở `getAsync`, trong `handle((response, error) -> ...)`
bạn nhận `error`; nếu bạn kiểm tra `error instanceof HttpTimeoutException` thì **kết quả là gì**? (Test sẽ cho bạn biết.)

Các tham số khác của `HttpClient` hay phải chỉnh khi tải lớn (theo tài liệu JDK, mình chưa thử ở đây):
`executor(...)` đặt pool riêng; thuộc tính hệ thống `jdk.httpclient.connectionPoolSize` giới hạn số kết nối giữ lại;
`jdk.httpclient.keepalive.timeout` đặt thời gian giữ kết nối rảnh. Với HTTP/1.1 mỗi request đang bay dùng một kết nối riêng,
nên `maxInFlight` lớn nghĩa là nhiều socket (cần kiểm chứng ở M5, chưa đo).

## 4. `LoadGenerator`: phát theo nhịp (M3.3b)

### Cách giữ nhịp: các lựa chọn

| Cách | Vấn đề |
|---|---|
| Vòng lặp `while { gửi; Thread.sleep(chu kỳ) }` | Chu kỳ thật = chu kỳ + thời gian gửi + sai số `sleep`: tụt nhịp dần |
| Vòng lặp tính giờ hẹn `start + k * chu kỳ` rồi ngủ tới giờ | Đúng nhịp nhưng một thread vừa hẹn giờ vừa gửi; gửi đồng bộ thì chậm theo server |
| `ScheduledThreadPoolExecutor.scheduleAtFixedRate` | Giữ nhịp theo **giờ bắt đầu**, không cộng dồn lỗi (M2.7 kịch bản F); nếu một lần chạy trễ thì các lần sau chạy sát nhau để bắt kịp |
| `DelayQueue` / tự viết bánh xe thời gian | Linh hoạt nhưng nặng; không cần ở quy mô này |

Chọn `scheduleAtFixedRate` với **một** thread, và thân việc chỉ làm những thứ **nhanh**: tính giờ dự định, xin permit, gọi
`getAsync`. Gọi `get()` (chặn) trong thân việc là sai (xem M2.7 F: việc dài hơn chu kỳ thì cả bộ hẹn giờ tụt nhịp).

Công thức giờ dự định của request thứ `k` (đếm từ 0): `start + k * (1 giây / targetRps)`. Tính **từ `k`**, không tính từ
`System.nanoTime()` lúc đó, vì chính cái "bây giờ" đó là thứ bị trễ.

### Giới hạn số request đang bay

Không giới hạn thì khi server chậm, số request đang bay tăng không giới hạn (định luật Little: đến × thời gian ở lại,
bạn đã tính 200 và 500 ở M2.7), tốn socket và bộ nhớ. Dùng `Semaphore(maxInFlight)`: tới nhịp mà hết permit thì
**không gửi** và đếm vào `dropped` (client tự bão hòa). Đây khác với `503` (server từ chối): hai con số này phải tách riêng trong báo cáo.

Nhớ M2.4: permit phải được trả trong **mọi** đường kết thúc (thành công, lỗi, timeout).

### Những chỗ dễ sai

- **Exception trong thân việc của `scheduleAtFixedRate` hủy mọi lần chạy sau, không báo gì** (M2.7 mục 6). Bọc cẩn thận.
- Dừng sau đúng `targetRps × giây` lần: bộ hẹn giờ cứ chạy mãi nếu bạn không dừng nó.
- Thread của bộ hẹn giờ mặc định **không** phải daemon: quên `shutdown` thì JVM không thoát (và test đếm thread sẽ bắt).
- Trước khi trả kết quả phải **chờ mọi request đã gửi xong**, không thì `snapshot()` thiếu.
- `InterruptedException`: không nuốt (nguyên tắc từ M2.1), nhưng vẫn phải giải phóng bộ hẹn giờ.

### Thí nghiệm `LoadLab`: bốn cách tạo tải

Server thật của bạn với workload ngủ 10 ms, mục tiêu 150 RPS trong 3 giây:

| Cách | Mô tả |
|---|---|
| A | 1 thread: `get()` rồi ngủ một chu kỳ |
| B | 1 thread: canh theo lịch `start + k * chu kỳ`, nhưng vẫn `get()` chờ response |
| C | 4 thread, mỗi thread `get()` liên tục không nghỉ |
| D | `LoadGenerator` của bạn (open loop, `sendAsync`) |

```bash
java -cp out/build/classes:out/build/test-classes com.benchmark.lab.LoadLab
```

A, B, C chạy được ngay cả khi `LoadGenerator` còn là khung (D sẽ báo lỗi chưa làm). **Dự đoán trước khi chạy** (bước 0).

## 5. Mentor đã chuẩn bị gì trong code

| File | Thay đổi |
|---|---|
| `ResultCollector.java` (mới) | Khung: `record` và `snapshot` ném `UnsupportedOperationException`. `Snapshot` đã viết sẵn (bất biến) |
| `WorkClient.getAsync` (thêm) | Khung ném `UnsupportedOperationException` |
| `LoadGenerator.java` (mới) | Khung `run` ném `UnsupportedOperationException`; lớp `LoadResult` đã viết sẵn |
| Test mới | `ResultCollectorTest` (6), `WorkClientAsyncTest` (6), `LoadGeneratorTest` (8) |
| Lab mới | `CounterLab`, `LoadLab` |

Mình đã kiểm tra bộ test bằng một lời giải mẫu (131/131, năm lần liên tiếp) và 10 phiên bản cố ý làm hỏng (một lỗi mỗi bản):
không đồng bộ, đọc ảnh chụp không khóa, độ trễ tính từ lúc gọi thay vì giờ dự định, không mở `CompletionException`,
không giữ nhịp, quên đóng bộ hẹn giờ, rò permit khi lỗi, gọi `get()` chặn, không chờ request xong, không đếm `dropped`.
Cả 10 đều bị test bắt. **Một lỗi mình biết test không bắt được**: tính giờ dự định bằng `System.nanoTime()` lúc gọi thay vì
`start + k * chu kỳ` (test không thể ép bộ hẹn giờ trễ nhịp một cách đáng tin). Phần này sẽ qua review của mình, không qua test.

## 6. Bài thực hành

```bash
jdk17
./scripts/test.sh
```

Trước khi bạn sửa gì: **111/131** pass (20 test mới fail).

**Bước 0 (dự đoán, ghi trong chat):**
1. `CounterLab`: với 1 thread và với 8 thread, cách nào nhanh nhất, cách nào chậm nhất, và cách nào cho giá trị sai? Vì sao?
2. `LoadLab` A, B, C: mỗi cách đạt khoảng bao nhiêu RPS thật (mục tiêu 150)? Độ trễ p50 gần 10 ms hay khác?
   (Gợi ý: định luật Little, và một request mất bao lâu nếu cộng cả phía client?)

**Bước 1: `ResultCollector`.** Cài `record` và `snapshot`. Kỳ vọng: **117/131**.

**Bước 2: `WorkClient.getAsync`.** Dùng lại cách phân loại của `get`, nhưng chú ý exception bị bọc. Kỳ vọng: **123/131**.

**Bước 3: `LoadGenerator.run`.** Kỳ vọng: **131/131**, chạy ba lần liên tiếp đều xanh. Test bước 3 mất vài giây mỗi test vì chạy thật theo nhịp.

Gợi ý chỉ đưa sau khi bạn thử, hoặc khi bạn xin.

## 7. Quiz (ngắn)

1. Vì sao client closed loop che giấu quá tải còn open loop thì không? Giải thích bằng ví dụ server đứng 1 giây.
2. Vì sao độ trễ tính từ giờ **dự định** gửi chứ không phải giờ gửi thật? Nếu bộ phát trễ 300 ms thì số đo khác nhau thế nào?
3. Vì sao `record()` phải an toàn đa luồng, và vì sao dùng `LongAdder` cho đếm cộng một hàng đợi không khóa cho độ trễ vẫn có thể cho ảnh chụp sai?
4. **Tình huống:** bạn cho `LoadGenerator` phát 1.000 RPS lên server của bạn (trần lý thuyết 200 RPS, `maxInFlight = 100`, timeout 500 ms).
   Bạn kỳ vọng thấy gì trong `sent`, `dropped`, và các loại `Outcome`? Chọn `maxInFlight` thế nào cho hợp lý (dựa vào Little)?
