# M2 · Bài 5: Đồng bộ hóa (synchronization)

## 1. Mục tiêu

Hiểu vì sao nhiều thread cùng ghi một biến thì kết quả sai, và dùng `synchronized`, `volatile`, `AtomicLong` đúng chỗ.
Áp dụng vào `ServerStats`: bộ đếm số request đang chạy, đỉnh đồng thời, số request đã xong và số bị từ chối. Về sau,
các số này giúp bạn đối chiếu với số đo phía client ở M3/M4.

## 2. Chuyện gì xảy ra với `count++`

Ở M2.1 bạn đã biết thread chia sẻ **heap**. `count++` trông như một lệnh nhưng là ba bước:

```
1. đọc count        → vào thanh ghi
2. cộng 1
3. ghi lại count
```

Hai thread xen kẽ:

```
count = 5
Thread A: đọc 5
Thread B: đọc 5
Thread A: ghi 6
Thread B: ghi 6      ← lẽ ra là 7: một lần cộng bị mất (lost update)
```

Mentor chạy thử: 4 thread, mỗi thread tăng biến chung 1.000.000 lần, kỳ vọng 4.000.000. Ba lần chạy trên máy mentor
(JDK 8):

| Cách | Lần 1 | Lần 2 | Lần 3 |
|---|---:|---:|---:|
| `int` thường | 3.999.752 | 3.999.479 | 3.999.851 |
| `volatile int` | 3.999.099 | 3.998.984 | 3.998.413 |
| `synchronized` | 4.000.000 | 4.000.000 | 4.000.000 |
| `AtomicInteger` | 4.000.000 | 4.000.000 | 4.000.000 |

Hai điều cần nhớ: kết quả sai **khác nhau mỗi lần** (nên bug khó tái hiện), và **`volatile` cũng không cứu được**.

## 3. Ba vấn đề khác nhau

| Vấn đề | Câu hỏi | Ví dụ lỗi |
|---|---|---|
| **Atomicity** (nguyên tử) | Cả thao tác có bị chen ngang không? | `count++` mất cập nhật |
| **Visibility** (thấy được) | Thread khác có thấy giá trị mới ghi không? | Thread A ghi cờ `stop = true`, thread B cứ đọc mãi `false` do cache/tối ưu |
| **Ordering** (thứ tự) | Các lệnh có bị sắp xếp lại không? | Thấy `ready = true` nhưng dữ liệu chưa kịp ghi |

Java Memory Model gom cả ba vào một khái niệm: **happens-before**. Nếu thread A thả một khóa (hoặc ghi `volatile`)
và thread B sau đó lấy cùng khóa (hoặc đọc cùng biến `volatile`), thì mọi thứ A ghi trước đó, B đều thấy.

## 4. Công cụ

| Công cụ | Đảm bảo | Dùng khi |
|---|---|---|
| `volatile` | **Visibility** và thứ tự cho từng lần đọc/ghi. **Không** atomic cho `x++` | Cờ trạng thái: một thread ghi, thread khác đọc (`stop`, `ready`) |
| `AtomicLong`, `AtomicInteger` | Atomic cho **một** biến (`incrementAndGet`, `compareAndSet`), dùng lệnh CPU, không khóa | Một bộ đếm độc lập, không liên quan biến khác |
| `synchronized` | Chỉ **một thread** vào đoạn code được bảo vệ cùng lúc, cộng với visibility | Nhiều biến phải đổi cùng nhau, hoặc "kiểm tra rồi mới làm" |

```java
class Counter {
    private long count;                       // được bảo vệ bởi "this"

    synchronized void increment() { count++; }
    synchronized long get()       { return count; }   // đọc cũng phải khóa
}
```

`synchronized` trên method dùng khóa của chính object (`this`). Có thể khóa một đoạn nhỏ:
`synchronized (lock) { ... }` với `private final Object lock = new Object();`. Khóa là **reentrant**: thread đang giữ
khóa gọi tiếp method `synchronized` khác của cùng object thì không tự chặn mình.

(Ngoài ra có `LongAdder` cho bộ đếm bị tranh chấp nhiều. Bài này chưa dùng, và mình sẽ không nói nó nhanh hơn khi chưa có số đo.)

## 5. Khi nào atomic từng biến không đủ

`ServerStats` có bốn số liên hệ với nhau:

```
inFlight   : số request đang chạy
peakInFlight : lớn nhất từng thấy của inFlight
completed, rejected : bộ đếm
Luôn đúng: 0 <= inFlight <= peakInFlight
```

Cập nhật đỉnh là **check-then-act**:

```java
inFlight++;
if (inFlight > peakInFlight) {     // kiểm tra
    peakInFlight = inFlight;       // rồi mới làm: giữa hai dòng, thread khác có thể chen vào
}
```

`requestFinished` cũng vậy: "nếu `inFlight == 0` thì ném lỗi, không thì giảm" là kiểm tra rồi làm.

Dùng ba `AtomicLong` riêng cho `inFlight`, `peak`, `completed` thì từng biến đúng, nhưng **bất biến giữa các biến thì
không**: thread đọc có thể thấy `inFlight` mới nhưng `peak` cũ, ra ảnh chụp `inFlight > peak` chưa từng tồn tại.
Khi các biến phải đúng **cùng nhau**, hãy để **một khóa** bảo vệ tất cả, và `snapshot()` đọc chúng trong cùng một
lần khóa rồi trả về object bất biến (`Snapshot` chỉ có field `final`).

Quy tắc đi kèm:

1. **Mọi** chỗ truy cập biến chung, kể cả chỗ chỉ đọc, đều phải dùng **cùng một** khóa. Quên một chỗ là mất bảo vệ.
2. Giữ khóa **ngắn**. Đừng gọi code lạ (ví dụ `delegate.handle`) khi đang giữ khóa: nếu giữ khóa trong lúc chạy workload,
   mọi request sẽ xếp hàng qua khóa đó, tương đương giới hạn 1 request một lúc.
3. Object chia sẻ giữa thread nên **bất biến** nếu có thể (như `Snapshot`).

## 6. Mentor đã chuẩn bị gì trong code

| File | Thay đổi |
|---|---|
| `ServerStats.java` (mới) | Khung: class `Snapshot` đã xong; bốn method ném `UnsupportedOperationException("TODO M2.5 bước 1")` |
| `ConcurrencyLimitHandler.java` | Thêm field `stats` và constructor 3 tham số `(delegate, maxConcurrent, stats)`; constructor 2 tham số cũ gọi sang nó với `new ServerStats()` |
| `HttpBenchmarkServer.java` | Thêm field `stats` và method `stats()` để test đọc số liệu |

Xem lại bằng `git diff`.

## 7. Bài thực hành

```bash
./scripts/test.sh
```

Trước khi bạn sửa gì: **76/85** pass (9 test mới fail).

### Bước 1: viết `ServerStats`

Theo mô tả trong Javadoc của từng method và mục 5. Các field phải được bảo vệ bởi **một** khóa, kể cả
`snapshot()`. Kỳ vọng: **82/85** (còn ba test `StatsWiringTest`).

Khi có test fail, hãy chạy lại vài lần: lỗi đồng bộ hóa có thể lúc có lúc không.

### Bước 2: nối dây

1. `ConcurrencyLimitHandler.handle`: ghi `requestRejected` khi từ chối, `requestStarted` khi chạy, và
   `requestFinished` ở chỗ nào để request lỗi vẫn được tính xong? (nhớ bài M2.4, câu 4).
2. `HttpBenchmarkServer.start`: truyền `this.stats` vào constructor 3 tham số.

Kỳ vọng: **85/85**. Chạy test ba lần liên tiếp, cả ba phải xanh.

### Bước 3: thí nghiệm của bạn (tùy chọn, nhưng nên làm)

Tạm xóa chữ `synchronized` khỏi `ServerStats`, chạy test, xem test nào fail. Sau đó trả lại và chạy lại.
Ghi lại: test nào fail, và vì sao.

## 8. Giới hạn của test

Mentor thử hỏng code bằng nhiều cách: bỏ khóa, thay bằng `volatile`, bỏ kiểm tra `inFlight == 0`, đặt
`requestFinished` ngoài `finally`. Test bắt được tất cả. Nhưng nếu chỉ **bỏ `synchronized` ở `snapshot()`** (các method
ghi vẫn có khóa), test **không** bắt được, dù code đó sai: đọc không khóa thì không có happens-before và có thể thấy dữ
liệu cũ hoặc đang ghi dở.

Bài học: test đa luồng chỉ chứng minh **có** lỗi, không chứng minh **không** có lỗi. Với đồng bộ hóa, bạn phải
**lập luận** được vì sao đúng (mục 5, quy tắc 1), không thể chỉ dựa vào "test xanh".

## 9. Quiz

1. Vẽ một chuỗi xen kẽ của hai thread khiến `count++` mất một lần cộng. Vì sao `count++` không phải một thao tác nguyên tử?
2. Vì sao `volatile long count; count++;` vẫn sai? Cho một ví dụ trong server mà `volatile` là đủ.
3. `snapshot()` chỉ đọc, vì sao vẫn phải `synchronized`? (nêu hai lý do)
4. Vì sao không dùng ba `AtomicLong` riêng cho `inFlight`, `peakInFlight`, `completed`? Bất biến nào có thể bị vỡ?
5. Vì sao không được gọi `delegate.handle(exchange)` bên trong đoạn `synchronized`?
