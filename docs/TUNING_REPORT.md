# Báo cáo tuning HTTP và gRPC server (bản nháp, 08/12/2026)

## 1. Tóm tắt

Server HTTP giới hạn **1 CPU, 3 GB**, mỗi request `/work` tốn **5 ms CPU**.

| Câu hỏi | Kết quả đo |
|---|---|
| Server chịu được bao nhiêu? | khoảng **196 request thành công mỗi giây**, CPU 100% |
| Gửi 1.000 RPS thì sao? | client gửi đủ 1.000/s; 191/s thành công, 81% nhận `503`; p95 34 ms |
| Tuning được gì? | độ trễ giảm; thông lượng gần như không đổi |
| gRPC có khác không? | trong điều kiện đã đo, trần và độ trễ gần như HTTP (mục 8) |

**1.000 request thành công mỗi giây không đạt được** với cấu hình này (xem mục 2).

## 2. Cách tính trần RPS cho việc ăn CPU

```
1 CPU có 1.000 ms CPU mỗi giây
mỗi request cần 5 ms
trần = 1.000 / 5 = 200 request mỗi giây
cần cho 1.000 RPS = 1.000 × 5 ms = 5 CPU
```

Số đo khớp: ở 100 RPS server dùng 52% CPU, tức khoảng 5,2 ms CPU mỗi request (5 ms công việc cộng phần nhận và trả
response). Thêm thread không tạo thêm thời gian CPU.

## 3. Hệ thống được đo

- **Server:** `com.sun.net.httpserver.HttpServer` (Java core), pool cố định, giới hạn số request `/work` chạy cùng
  lúc bằng semaphore; hết chỗ trả `503` ngay, không xếp hàng.
- **Client:** open loop (gửi theo nhịp, không chờ response trước), tối đa 100 request đang bay, timeout 2 s.
  Độ trễ tính từ **giờ dự định gửi**.
- **Percentile:** nearest rank.

| Môi trường | |
|---|---|
| Máy | Apple M5, 10 CPU, 16 GB, macOS |
| Docker | 29.9.3; máy ảo 10 CPU, khoảng 8 GB |
| Giới hạn container | `--cpus=1 --memory=3g --memory-swap=3g` |
| JVM server | Temurin 17.0.21.1; mặc định tự chọn: 1 processor, heap tối đa 768 MB, Serial GC |
| Client | chạy ngoài container, cùng máy |

Mỗi mức tải chạy 20 giây (riêng 1.000 RPS: 30 giây), có 10 giây làm nóng không tính, server khởi động lại trước mỗi
lượt.

## 4. Baseline

Cấu hình ban đầu: giới hạn 4 request cùng lúc, `TCP_NODELAY` tắt (mặc định của JDK). Năm lượt.

| Gửi (RPS) | Thành công/s | Lỗi | CPU | p95 (ms), từng lượt |
|---|---|---|---|---|
| 100 | 100 | 0% | 52% | 8,2 · 49,0 · 49,6 · 8,1 · 8,2 |
| 150 | 149–150 | dưới 1% | 77–79% | 48,4 · 48,7 · 48,6 · 48,7 · 48,7 |
| 200 | 196–197 | khoảng 2% | 100% | 20,6 · 48,1 · 57,6 · 47,5 · 54,1 |
| 300 | 196–197 | 34–35% | 100% | 46,9 · 47,1 · 47,2 · 46,7 · 46,9 |

Điểm bất thường: độ trễ thường cộng thêm khoảng 40 ms ngay cả khi CPU còn rảnh.

## 5. Tuning 1: bật `TCP_NODELAY`

**Giả thuyết:** thuật toán Nagle ở bên gửi và delayed ACK ở bên nhận chờ nhau khoảng 40 ms.

**Thay đổi:** `-Dsun.net.httpserver.nodelay=true` (đặt sẵn trong `ServerMain`). Giữ nguyên mọi thứ khác. Năm lượt.

| Gửi (RPS) | p95 trước (ms) | p95 sau (ms) |
|---|---|---|
| 100 | 8 hoặc 49 | 8,0–8,5 |
| 150 | khoảng 48,6 | **7,2–7,3** |
| 200 | 21–58 | **18,5–20,0** |
| 300 | khoảng 47 | 45–47 (không đổi) |

Thông lượng và tỷ lệ lỗi không đổi. Kết quả ủng hộ giả thuyết khi server chưa bão hòa; chưa bắt gói tin để xác nhận
trực tiếp cơ chế.

## 6. Tuning 2: số request `/work` chạy cùng lúc

**Thay đổi:** `-Dwork.maxConcurrent=N`, pool có N + 1 thread, `TCP_NODELAY` bật. Hai lượt mỗi giá trị, lượt sau chạy
theo thứ tự ngược.

| N | Thành công/s khi gửi 200 / 300 | p95 khi gửi 200 (ms) | p95 khi gửi 300 (ms) | Thời gian bị chặn CPU (cả lượt) |
|---|---|---|---|---|
| 1 | **131 / 150** | 6,7 · 6,8 | 6,3 · 6,3 | 0,1 s |
| **2** | 196–197 / 195–197 | **7,5 · 9,2** | **38,3 · 37,4** | khoảng 15 s |
| 4 | 196–197 / 196 | 19,1 · 19,7 | 47,1 · 46,3 | khoảng 38 s |
| 8 | 194–196 / 196 | 42,2 · 40,3 | 59,8 · 60,2 | khoảng 80 s |

"Thời gian bị chặn CPU" là `throttled_usec` trong `cpu.stat` của cgroup.

- **N = 1 phí CPU** (chỉ dùng 67–77%): không có chỗ chờ, request đến khi đang bận thì bị từ chối, sau đó CPU rảnh.
- **N = 4, 8** không tăng thông lượng, chỉ làm mỗi request lâu hơn. Thời gian bị cgroup chặn tăng theo N.
- **Chọn N = 2**, tốt nhất trong các giá trị đã thử.

## 7. Cấu hình hiện tại ở 1.000 RPS

`TCP_NODELAY` bật, N = 2, hai lượt 30 giây.

| | Lượt 1 | Lượt 2 |
|---|---|---|
| Gửi được | 1.000/s | 1.000/s |
| Client tự bỏ (`dropped`) | 0 | 0 |
| Thành công/s | 191,0 | 190,7 |
| `503` | 80,9% | 80,9% |
| Timeout, lỗi kết nối | 0 | 0 |
| p50 / p95 / p99, mọi request (ms) | 2,6 / 33,7 / 50,0 | 2,8 / 34,1 / 49,1 |
| p95 request thành công (ms) | 50,0 | 48,7 |
| CPU | 100% | 100% |
| Heap đang dùng cuối lượt | 16 MB | 9 MB |
| GC | 41 lần, 8 ms | 42 lần, 9 ms |

Bộ nhớ và GC không phải nút thắt. Thông lượng thấp hơn mức gửi 300 (191 so với 196), có thể do tốn CPU để từ chối
nhiều request hơn; chưa đo riêng.

## 8. HTTP so với gRPC

Hai server cùng giới hạn container, cùng workload 5 ms, cùng N = 2 và pool N + 1 thread, cùng bộ phát tải. Mỗi mức 20
giây, làm nóng 15 giây, server khởi động lại trước mỗi lượt. Ba lượt mỗi giao thức, chạy xen kẽ. Bảng ghi khoảng thấp
nhất đến cao nhất của ba lượt.

| Gửi (RPS) | Thành công/s HTTP | Thành công/s gRPC | p95 thành công HTTP (ms) | p95 thành công gRPC (ms) | CPU HTTP | CPU gRPC |
|---|---|---|---|---|---|---|
| 100 | 100 | 100 | 8,1–8,2 | 8,2–8,3 | 52% | 52–53% |
| 150 | 149,6–149,8 | 149,4–149,7 | 7,3 | 7,2–7,4 | 77% | 77–79% |
| 200 | 194–197 | 194–195 | 8,2–10,3 | 10,7–11,3 | 100% | 100% |
| 300 | 196,7–197,3 | 193–195 | 38,7–39,0 | 38,3–40,0 | 100% | 100% |
| 1.000 | 185,5–190,1 | 187,5–190,0 | 49,2–50,3 | 50,3–51,5 | 100% | 100% |

- **Đổi giao thức không nâng trần:** phần lớn thời gian CPU của mỗi request là 5 ms công việc, giao thức không đụng tới.
- Ở 200 và 300 RPS, gRPC thấp hơn HTTP rất ít (khoảng 1% thông lượng ở 300; p95 cao hơn 1–3 ms ở 200). Ba lượt là ít,
  chưa tìm nguyên nhân.
- Ở 1.000 RPS, p50 của **mọi** request là 3,0–3,3 ms (HTTP) so với 5,5–5,7 ms (gRPC). Khoảng 81% request bị từ chối,
  nên số này chủ yếu phản ánh thời gian nhận được lời từ chối.

**Không nên suy rộng thành "gRPC không nhanh hơn HTTP".** Tin nhắn ở đây chỉ vài byte và công việc tốn CPU lấn át.
Client gRPC dùng một kết nối HTTP/2 cho mọi lời gọi, client HTTP/1.1 dùng nhiều kết nối. Chưa đo với tin lớn, không có
workload, hay streaming.

## 9. Giới hạn của phép đo

- `--cpus=1` là hạn mức thời gian trên máy ảo nhiều lõi, không giống hẳn một máy chỉ có 1 vCPU.
- Client và server cùng một máy; request đi qua lớp mạng của Docker trên macOS.
- Mỗi lượt ngắn (20–30 giây), chưa đo chạy dài.
- Chưa thử: hàng chờ ngắn thay cho từ chối ngay, JVM flags, loại GC khác.

## 10. Câu hỏi cần xác nhận

1. 1.000 RPS là tải client gửi vào, hay số request phải thành công?
2. Công việc 5 ms nằm ở server (giả định hiện tại)?
3. "Dưới 100 ms" áp dụng cho percentile nào, và quan hệ với "p95 200 ms"?
4. "1 CPU, 3 GB" là giới hạn container hay của máy?
5. Có được dùng `com.sun.net.httpserver` cho yêu cầu "HTTP core Java" không?

## 11. Cách chạy lại

```bash
./scripts/run-server-limited.sh 8080
```

```bash
java -cp "out/build/classes:out/build/lib/*" com.benchmark.report.SweepMain 100,150,200,300 20 10
```

So sánh gRPC (kết quả ghi vào `results/benchmark-grpc.csv` và `results/server-grpc.csv`):

```bash
./scripts/run-grpc-server-limited.sh
```

```bash
java -cp "out/build/classes:out/build/lib/*" com.benchmark.report.SweepMain 100,150,200,300,1000 20 15 grpc://127.0.0.1:50051
```

Đổi cấu hình server qua `JAVA_OPTS`, ví dụ về baseline:

```bash
JAVA_OPTS="-Dsun.net.httpserver.nodelay=false -Dwork.maxConcurrent=4" ./scripts/run-server-limited.sh 8080
```

Kết quả ghi vào `results/benchmark.csv` và `results/server.csv` (không đưa lên git). Số CPU bị chặn đọc bằng:

```bash
docker exec benchmark-server cat /sys/fs/cgroup/cpu.stat
```
