# M2 · Bài 2: CPU workload 5 ms

## 1. Mục tiêu

Viết `CpuWorkload`: một đoạn code **tiêu thụ CPU thật** trong N mili giây, để `/work` có việc nặng giống đề bài.
Bài này chưa gắn vào `/work` (bài sau).

## 2. Giả định chưa được mentor xác nhận

| Câu | Giả định đang dùng | Nếu mentor trả lời khác |
|---|---|---|
| Q1: workload chạy ở đâu | Ở **server** (trong `/work`) | Chuyển sang client, `CpuWorkload` dùng lại được |
| Q2: 5 ms là gì | **CPU time thật** | Nếu là `sleep`: viết một class khác cùng chữ ký `run(int)` |

Vì vậy workload nằm trong class riêng, không viết thẳng vào handler: đổi giả định chỉ sửa một chỗ.

## 3. Hai loại thời gian

| Loại | Là gì | Đo bằng |
|---|---|---|
| **Wall-clock time** | Thời gian trôi qua trên đồng hồ treo tường | `System.nanoTime()` |
| **CPU time** | Thời gian CPU **thật sự chạy code của thread này** | `ThreadMXBean.getCurrentThreadCpuTime()` |

Thread bị hệ điều hành tạm dừng (nhường CPU cho thread khác) hoặc đang ngủ thì wall-clock vẫn chạy còn CPU time
đứng yên. Đo trên máy này (JDK 8, 10 core, một thread, 5 ms):

| Cách chờ 5 ms | CPU time | Wall-clock |
|---|---|---|
| `Thread.sleep(5)` | ~0,02 ms | ~6,3 ms |
| Vòng lặp canh `nanoTime()` | ~5,0 ms | ~5,0 ms |
| Vòng lặp canh CPU time | ~5,0 ms | ~5,0 ms |

`sleep` mất 5 ms nhưng **gần như không dùng CPU**, nên không mô phỏng được "việc nặng CPU".

## 4. Vì sao phải canh CPU time chứ không canh wall-clock

Khi nhiều thread tranh CPU, mỗi thread bị tạm dừng một phần. Vòng lặp canh wall-clock vẫn "hết 5 ms" theo
đồng hồ treo tường dù chỉ chạy được một phần việc.

Thử 24 thread, mỗi thread làm 40 lần "5 ms" trên 10 core (tổng phải là 24 × 40 × 5 = 4800 ms CPU):

| Cách canh | Tổng CPU thật sự tiêu thụ |
|---|---|
| Wall-clock | 3728 ms (**thiếu** hơn 1000 ms việc) |
| CPU time | 4807 ms |

Các con số này đo chính `CpuWorkload` trên máy này, không phải kết luận về hiệu năng của server.

Với đề bài (1 vCPU, nhiều request cùng lúc) thì chính sự tranh CPU này tạo ra trần RPS. Nếu workload làm ít việc đi
khi bị tranh, benchmark sẽ cho kết quả đẹp hơn thực tế.

## 5. Cách viết

```
deadline = (CPU time của thread hiện tại bây giờ) + durationMs
lặp trong khi (CPU time hiện tại) < deadline:
    làm một lô phép tính
```

`getCurrentThreadCpuTime()` trả về **nano giây**, chỉ tính CPU của **thread gọi nó**.

Ba cái bẫy:

1. **Canh đồng hồ quá dày.** Mỗi lần hỏi đồng hồ là một lời gọi hệ thống, tốn hơn phép tính nhỏ. Làm một lô
   (ví dụ 1.000 phép tính) rồi mới hỏi.
2. **Dead code elimination.** JIT thấy kết quả phép tính không ai dùng sẽ **xóa cả vòng lặp tính**, chỉ còn vòng
   canh đồng hồ. Cần "dùng" kết quả, ví dụ ghi vào một biến `static volatile long`. Kiểm tra bằng test thì
   không bắt được lỗi này, chỉ có đọc code mới thấy.
3. **Chọn phép tính thật sự phải làm.** Tránh những phép tính mà JIT có thể rút gọn thành một công thức duy nhất
   (ví dụ cộng các số nguyên liên tiếp). Dùng số nguyên với nhân, cộng, dịch bit, ví dụ `acc = acc * 31 + (acc >>> 7) + i`.

## 6. Liên hệ Capstone

Nếu 5 ms là CPU time thật và 1 vCPU chỉ cho 1 giây CPU mỗi giây, thì mỗi request tốn 0,005 giây CPU và trần
lý thuyết là 1 / 0,005 = **200 RPS**, thấp hơn target 1.000 RPS. Đây vẫn là suy luận từ giả định, **chưa đo**.
Số liệu thật sẽ có ở M4 và M7.

## 7. Bài thực hành

```bash
./scripts/test.sh
```

Trước khi bạn sửa gì: **53/58** pass.

### Bước A: các nhánh đơn giản

Trong `CpuWorkload.run`:
1. `durationMs < 0` → `IllegalArgumentException`.
2. `durationMs == 0` → trả về ngay.
3. Phần burn tạm để nguyên `throw new UnsupportedOperationException(...)`.

Kỳ vọng: **55/58**.

### Bước B: tiêu thụ CPU

Dùng `ThreadMXBean` (xem mục 5). Kỳ vọng: **58/58**. Test `manyThreadsCompeting...` cố ý chạy nhiều thread hơn
số core để bắt cách canh sai đồng hồ.

## 8. Quiz

1. Nếu `/work` dùng `Thread.sleep(5)` thay vì CPU time, server 1 vCPU với pool 4 thread có còn trần 200 RPS
   không? Vì sao? Tính trần nếu bỏ qua mọi chi phí khác.
2. Vì sao canh đồng hồ theo lô thay vì mỗi phép tính?
3. Bỏ dòng `sink = acc;` thì JIT có thể làm gì? Vì sao test không bắt được?
