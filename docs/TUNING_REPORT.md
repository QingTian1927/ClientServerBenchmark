# Báo cáo tuning HTTP và gRPC server (bản nháp, 08/12/2026)

## 1. Tóm tắt

Server HTTP giới hạn **1 CPU, 3 GB**, mỗi request `/work` tốn **5 ms CPU**.

| Câu hỏi | Kết quả đo |
|---|---|
| Server chịu được bao nhiêu? | khoảng **196 request thành công mỗi giây**, CPU 100% |
| Gửi 1.000 RPS thì sao? | client gửi đủ 1.000/s; 191/s thành công, 81% nhận `503`; p95 34 ms |
| Tuning được gì? | độ trễ giảm; thông lượng gần như không đổi |
| Vì sao 503 có lúc chậm 35 ms? | container bị cgroup cắt CPU; ghim vào 1 lõi thì p95 của 503 còn 2,6 ms (mục 8) |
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

## 8. Tuning 3: 503 chậm vì bị cgroup chặn CPU

**Câu hỏi:** 503 lẽ ra trả gần như ngay, nhưng p95 chung đang khoảng 34 ms. Nó nằm ở đâu?

**Bước 1, đo riêng 503.** Số p95 34 ms ở mục 7 là của **mọi** request. Đã thêm dòng `latency error` và hai cột
`error_p50_ms`, `error_p95_ms` vào báo cáo. Kết quả: p50 của 503 là 1,5 ms nhưng p90 tới 28 ms, nghĩa là đa số trả
ngay và có một nhóm chờ rất lâu.

**Bước 2, đường đi của một request.** `HttpServer` nhận kết nối, đưa vào hàng đợi của pool, một thread rảnh lấy ra,
đọc request, chạy `ConcurrencyLimitHandler`. Việc `tryAcquire()` nằm **sau** hàng đợi, nên request sắp bị từ chối vẫn
phải xếp hàng. Vậy câu hỏi thành: điều gì làm cả hàng đi chậm?

**Giả thuyết:** `--cpus=1` là hạn mức 100 ms CPU mỗi nhịp 100 ms trên máy ảo 10 lõi. Hai thread đang đốt CPU song song
dùng hết hạn mức sau khoảng 50 ms, rồi **mọi thread của container, kể cả thread đang từ chối, đứng im** tới nhịp sau.
Số đo ủng hộ: sau hai lượt 30 giây (600 nhịp), `nr_throttled` là 600.

**Thí nghiệm:** giữ `--cpus=1`, thêm `--cpuset-cpus=0` (`CPUSET=0 ./scripts/run-server-limited.sh`). Vẫn là 1 CPU,
nhưng container không thể tiêu quá hạn mức nên không bị chặn. Ba lượt mỗi cấu hình, chạy xen kẽ, mỗi lượt làm nóng 10
giây rồi đo 30 giây ở 1.000 RPS. Bảng ghi khoảng thấp nhất đến cao nhất.

| | Chỉ `--cpus=1` | Thêm `--cpuset-cpus=0` |
|---|---|---|
| Nhịp bị chặn (30 giây) | 299–300 | **0** |
| CPU | 100% | 98% |
| Thành công/s | 189,8–190,9 | 189,8–190,2 |
| 503: p50 (ms) | 1,5–1,6 | 1,4 |
| 503: p90 (ms) | 28,2–28,9 | **2,3–2,4** |
| 503: p95 (ms) | 34,6–35,3 | **2,5–2,6** |
| 503: p99 (ms) | 43,0–44,2 | **4,3–4,5** |
| Thành công: p50 (ms) | 6,4–6,5 | 11,0–11,1 |
| Thành công: p95 (ms) | 51,9–52,4 | **13,4–13,6** |
| Mọi request: p95 (ms) | 36,8–37,5 | **11,6–11,8** |

**Kết luận:**
- Cái đuôi chậm của 503 do việc container bị chặn CPU. Bỏ việc bị chặn thì p95 của 503 từ 35 xuống 2,6 ms; thông
  lượng không đổi (CPU vẫn là nút thắt).
- Đổi lại, request thành công **chậm hơn ở mức điển hình** (p50 từ 6,5 lên 11,0 ms): hai thread chia một lõi, mỗi
  thread chỉ được nửa lõi, nên 5 ms CPU mất khoảng 10 ms. Đuôi lại ngắn hơn nhiều (p95 từ 52 xuống 13,4 ms).
- Chưa làm: chưa gắn công cụ đo bên trong `HttpServer` để chỉ ra chính xác request chờ ở hàng đợi hay ở thread
  tiếp nhận. Kết luận dựa trên việc thay đổi điều kiện rồi quan sát.
- Ghim lõi là cách chạy, không phải sửa code. Cần mentor cho biết "1 CPU" của đề có chấp nhận cách này không
  (mục 11, câu 6).

**Thí nghiệm phụ: `System.nanoTime()` thay cho CPU time trong `CpuWorkload`.** Đã thử trên bản sao, không đưa vào
code. Một đến hai lượt mỗi dòng, mỗi lượt đo 20 giây ở 1.000 RPS. "CPU mỗi request" là `% CPU / thành công mỗi giây`.

| Cấu hình | Cách đốt 5 ms | Thành công/s | CPU mỗi request |
|---|---|---|---|
| Ghim 1 lõi | CPU time (hiện tại) | 187 · 190 | khoảng 5,2 ms |
| Ghim 1 lõi | `nanoTime` | 264 · 256 | khoảng 3,7 ms |
| Chỉ `--cpus=1` | CPU time | 187 | khoảng 5,4 ms |
| Chỉ `--cpus=1` | `nanoTime` | 200 | khoảng 5,0 ms |

Với `nanoTime`, thread bị chờ CPU vẫn thấy thời gian trôi, nên một request tốn ít CPU hơn 5 ms và trần tăng khi nhiều
thread chia một lõi. Vì đề yêu cầu "5 ms CPU" nên giữ CPU time.

## 9. HTTP so với gRPC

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

### 9.1 Thêm Vert.x

Server Vert.x 5.2.3 (`VertxServerMain`): 1 event loop nhận request, kiểm tra và từ chối 503 tại chỗ; công việc 5 ms chạy
ở worker pool N = 2 thread. Cùng container 1 CPU, cùng N = 2. Mỗi lượt khởi động lại server, làm nóng 10 giây, đo 30
giây; ba lượt ở 1.000 RPS và hai lượt ở 150 RPS, xen kẽ ba server. Đây là loạt đo **khác** với bảng ở mục 9 (thời gian
đo và làm nóng khác), nên đừng ghép số hai bảng với nhau.

| Gửi (RPS) | Thành công/s HTTP | gRPC | Vert.x | p95 mọi request (ms) HTTP | gRPC | Vert.x |
|---|---|---|---|---|---|---|
| 1.000 | 189,2–189,8 | 186,0–188,3 | 189,3–190,9 | 37,5–38,1 | 37,7–45,1 | 34,3–36,1 |
| 150 | 149,6–149,7 | 148,9–149,3 | 149,3–149,4 | 8,4 | 8,5–8,7 | 8,2–8,4 |

- **Trần thông lượng của ba server gần như bằng nhau** (khác nhau dưới 2%). Vẫn là 5 ms CPU mỗi việc quyết định, không
  phải khung server.
- Ở 1.000 RPS, p50 của mọi request: Vert.x 1,4–1,5 ms, HTTP 3,6–3,8 ms, gRPC 6,4–6,8 ms. p95 của Vert.x thấp hơn HTTP
  khoảng 2–3 ms. Khoảng 81% request là lời từ chối, nên đây chủ yếu là thời gian nhận lời từ chối. Điều này khớp với
  giả thuyết "từ chối không phải xếp hàng", nhưng chưa có thí nghiệm riêng tách hàng đợi ra, nên chỉ là phù hợp, chưa
  phải bằng chứng.
- Cả ba đều bị chặn CPU (`nr_throttled` ≈ 300 trên 300 kỳ) ở 1.000 RPS, đúng như mục 8. Vert.x chưa thử với `CPUSET`.
- Chỉ thử 1 event loop (cấu hình mặc định của ta) và chưa thử số thread khác. Chưa đo bộ nhớ, và chưa đo ở số kết nối
  lớn, là chỗ event loop được kỳ vọng hơn thread-per-connection.

### 9.2 HTTP server trong Kubernetes (K3s)

Cùng HTTP server, cùng workload 5 ms, N = 2. Trong K8s: Deployment 1 bản, `limits` và `requests` đều `cpu: "1"`,
`memory: 3Gi` (`k8s/server.yaml`), cụm K3s 1 node chạy trong Docker Desktop (k3d). Mỗi lượt dựng lại Pod, làm nóng 10
giây, đo 30 giây ở 1.000 RPS, ba vòng, xen kẽ ba cách đặt máy phát tải:

- **docker:** server chạy `docker run --cpus=1`, client ở máy chủ (mốc so sánh, như các mục trên).
- **incluster:** client là một Job trong cùng cluster, gọi qua Service `benchmark-server`.
- **pf:** client ở máy chủ, gọi qua `kubectl port-forward`.

| Cách | Thành công/s (3 lượt) | p50 mọi request (ms) | p95 mọi request (ms) | Kỳ bị throttle / 300 |
|---|---|---|---|---|
| docker | 189,3–190,2 | 3,8–4,2 | 36,8–37,9 | 299–300 |
| K8s, client trong cluster | 189,5–190,0 | 1,2 | 20,5–32,1 | 294–299 |
| K8s, client qua port-forward | 187,0–188,9 | 1,7–4,6 | 25,0–37,4 | 293–299 |

- **Trần thông lượng trong K8s bằng `docker run`** (189,5–190,0 so với 189,3–190,2). Giới hạn `cpu: "1"` thực chất là cùng
  một hạn ngạch cgroup (`cpu.max = 100000 100000`, đã đọc trong Pod), và Pod cũng bị throttle gần như mọi kỳ như mục 8.
- Qua `port-forward` thông lượng thấp hơn khoảng 1% (187,0–188,9), có thể do bước chuyển tiếp thêm, nhưng ba lượt là ít.
- **Độ trễ không so sánh trực tiếp được giữa các cách**, vì máy phát tải ở chỗ khác nhau (khác đường mạng và khác CPU
  dùng chung). Khi client ở trong cluster, p50 mọi request là 1,2 ms so với 3,8–4,2 ms ở `docker`, và p95 dao động lớn
  giữa các lượt (20,5–32,1). Chưa tách được phần do K8s và phần do vị trí client.
- Chưa thử: gRPC hay Vert.x trong K8s, nhiều Pod sau một Service, `cpu` limit khác `requests`, và đo trên cụm nhiều node.

### 9.3 Nhiều kết nối WebSocket: một thread mỗi kết nối so với Vert.x

Hai server echo WebSocket cùng giao thức: `EchoWebSocketServer` (một thread cho mỗi kết nối) và
`VertxWebSocketServer` (1 event loop). Mỗi server chạy trong container 1 CPU, 3 GB. Client là một container khác trên
cùng mạng Docker (không giới hạn CPU), mở N kết nối rồi để im 8 giây (lúc này đo thread và bộ nhớ của server), sau đó
gửi 300 tin thăm dò lên các kết nối rải đều (mỗi lần một tin, đo khứ hồi), rồi cho **cả N kết nối gửi một tin cùng lúc**
và đo thời gian tới khi nhận đủ N câu trả lời. Ba vòng, xen kẽ hai server; khoảng giá trị của ba vòng.

| Số kết nối | Thread của server (thread / Vert.x) | Bộ nhớ cgroup cuối (MB, thread / Vert.x) | Mở đủ N kết nối (ms, thread / Vert.x) | Đợt gửi đồng loạt (ms, thread / Vert.x) |
|---|---|---|---|---|
| 1.000 | 1.015 / 17 | 335–340 / 111–123 | 571–621 / 510–638 | 28–37 / 26–35 |
| 5.000 | 5.015 / 17 | 636–644 / 164–175 | 1.558–1.710 / 1.277–1.400 | 289–990 / 113–166 |
| 10.000 | 10.015 / 17 | 988–999 / 235–262 | 2.820–3.068 / 2.051–2.108 | 4.769–5.583 / 215–230 |

- **Số thread của server bằng N cộng khoảng 15 cho thread nền** ở server thread-mỗi-kết-nối, còn Vert.x giữ nguyên 17
  dù N tăng.
- **Bộ nhớ** của server thread-mỗi-kết-nối tăng khoảng 94 KB mỗi kết nối so với khoảng 14 KB ở Vert.x (tính từ mức bộ
  nhớ đầu tới cuối ở N = 10.000). Con số này gồm cả bộ nhớ cgroup đếm chung (như bộ nhớ đệm), không chỉ stack của thread.
- **Độ trễ khi kết nối nằm im không khác nhau đáng kể**: p50 khứ hồi 0,15–0,27 ms ở cả hai server ở mọi N.
- **Chỗ khác biệt lớn là lúc nhiều kết nối cùng hoạt động**: với N = 10.000, đợt gửi đồng loạt xong sau 4,8–5,6 giây ở
  server thread-mỗi-kết-nối so với 0,2 giây ở Vert.x. Phù hợp với việc một CPU phải chia cho khoảng 10.000 thread, nhưng
  chưa có thí nghiệm riêng (ví dụ đếm số lần chuyển ngữ cảnh) để chứng minh nguyên nhân.
- Kết quả này **chỉ nói về kết nối im lặng và tin rất ngắn**. Không phải kết luận về công việc tốn CPU: ở `/work`, mục 9.1 cho
  thấy ba server có cùng trần.

Một lần đo trước đó, khi client chạy ở máy chủ và nối qua cổng Docker mở ra ngoài, hỏng ở khoảng một nửa số lượt
(`header parser received no bytes`) kể cả khi N = 1.000. Nguyên nhân chưa tìm ra, nhưng chuyển client vào cùng mạng Docker
thì cả 18 lượt chạy thành công. Số của lần hỏng không dùng.

## 10. Giới hạn của phép đo

- `--cpus=1` là hạn mức thời gian trên máy ảo nhiều lõi, không giống hẳn một máy chỉ có 1 vCPU.
- Client và server cùng một máy; request đi qua lớp mạng của Docker trên macOS.
- Mỗi lượt ngắn (20–30 giây), chưa đo chạy dài.
- Chưa thử: hàng chờ ngắn thay cho từ chối ngay, JVM flags, loại GC khác.

## 11. Câu hỏi cần xác nhận

1. 1.000 RPS là tải client gửi vào, hay số request phải thành công?
2. Công việc 5 ms nằm ở server (giả định hiện tại)?
3. "Dưới 100 ms" áp dụng cho percentile nào, và quan hệ với "p95 200 ms"?
4. "1 CPU, 3 GB" là giới hạn container hay của máy?
5. Có được dùng `com.sun.net.httpserver` cho yêu cầu "HTTP core Java" không?
6. Giới hạn "1 CPU" có chấp nhận cách ghim container vào một lõi (`--cpuset-cpus`), hay phải là hạn mức thời gian
   (`--cpus=1`)? Hai cách cho độ trễ đuôi khác hẳn nhau (mục 8).

## 12. Cách chạy lại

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

So sánh Vert.x (cổng 8082; chưa có `/metrics` nên dùng `BenchmarkMain`, không dùng `SweepMain`):

```bash
./scripts/run-vertx-server-limited.sh
```

```bash
java -cp "out/build/classes:out/build/lib/*" com.benchmark.report.BenchmarkMain 1000 30 100 http://127.0.0.1:8082
```

Nhiều kết nối WebSocket (cần Docker; `thread` hoặc `vertx`, số kết nối mặc định 1.000):

```bash
./scripts/ws-connections.sh vertx 10000
./scripts/ws-connections.sh thread 10000
```

Ghim container vào một lõi (Tuning 3):

```bash
CPUSET=0 ./scripts/run-server-limited.sh 8080
```

Đổi cấu hình server qua `JAVA_OPTS`, ví dụ về baseline:

```bash
JAVA_OPTS="-Dsun.net.httpserver.nodelay=false -Dwork.maxConcurrent=4" ./scripts/run-server-limited.sh 8080
```

Kết quả ghi vào `results/benchmark.csv` và `results/server.csv` (không đưa lên git). Số CPU bị chặn đọc bằng:

```bash
docker exec benchmark-server cat /sys/fs/cgroup/cpu.stat
```

## 13. Đổi workload `/work` sang HBase

Thay việc đốt CPU 5 ms bằng việc ghi một row vào HBase cho mỗi request (`-Dwork.kind=hbase`). Request giờ chủ yếu chờ
I/O, nên câu hỏi là các con số chọn cho việc đốt CPU (nhất là `work.maxConcurrent`) còn đúng không. Mọi con số dưới đây
là kết quả chạy thật trên máy này; log gốc ở `results/hbase/` (thư mục không đưa lên git).

### 13.1 Hệ thống và dữ liệu ghi

| Thành phần | Cấu hình |
|---|---|
| Server | container riêng, `--cpus=1`, `--memory=3g`, `work.kind=hbase`, pool có `work.maxConcurrent + 1` thread |
| HBase 2.6.7 | container riêng `--cpus=2`, `--memory=3g`, heap 1 GB, chế độ standalone (master, region server, ZooKeeper trong một JVM), dữ liệu trên đĩa cục bộ của container (không phải HDFS) |
| Client sinh tải | chạy trên máy chủ, vào server qua cổng mở ra máy (`127.0.0.1:18080`) |
| Mạng | server và HBase cùng mạng Docker `bench-net`; server nói thẳng với master qua cổng 16000 |

HBase không nằm trong giới hạn 1 CPU của server. `hbase.unsafe.stream.capability.enforce=false` là bắt buộc để chạy trên
đĩa cục bộ và làm WAL bền yếu hơn một cụm thật (mất điện đột ngột có thể mất dữ liệu đã xác nhận); phép đo này không
nói gì về độ bền.

**Mỗi request ghi gì:** đúng 1 row, family `m`, bốn cột: `rid` (mã request, số tăng dần từ 0), `ts` (mili-giây epoch lúc
ghi), `thr` (tên thread xử lý, ví dụ `http-worker-2`), `data` (256 byte cố định). Kích thước mỗi row ước khoảng 300 byte;
mình chưa đo kích thước thật trong HBase.

**Row key:** `<bucket>-<epochMillis 13 chữ số>-<rid 9 chữ số>`, ví dụ `2-1796871600123-000000042`, với
`bucket = rid % 4`.
- Số đệm 0 cố định độ rộng, vì HBase sắp row theo byte (`req-10` đứng trước `req-2`). Đã tự kiểm trên shell.
- Phần `rid` bảo đảm khoá duy nhất khi hai request cùng một mili-giây (trùng khoá thì ghi đè nhau).
- Khoá bắt đầu bằng thời gian cho phép quét theo khoảng, nhưng khoá chỉ tăng dần dồn mọi lần ghi vào region cuối
  (hotspot). Tiền tố bucket rải ghi ra 4 dải; đổi lại, đọc một khoảng thời gian phải quét 4 lần rồi gộp. Bảng được chia
  sẵn 4 region (`SPLITS => ['1','2','3']`).
- Cụm của ta chỉ có **một** region server, nên tác dụng của muối **chưa được chứng minh bằng số đo** ở đây.

### 13.2 Ghi thẳng vào HBase, chưa qua HTTP

`./scripts/hbase-write.sh 5000 1 4`: client trong container cùng mạng, 1 thread, 5.000 lần ghi sau 200 lần khởi động.

| Chỉ số | Giá trị |
|---|---|
| Lỗi | 0 |
| Tốc độ | 3.845,6 row/giây |
| Độ trễ `put` p50 / p95 / p99 / max | 0,22 / 0,48 / 0,77 / 5,14 ms |

Đây là một lần chạy, một thread; dùng làm mốc cho độ trễ một lệnh ghi (khoảng 0,2–0,5 ms), không phải trần của HBase.

### 13.3 Đo qua HTTP với `maxConcurrent=2`

Mỗi lượt: server khởi động lại, 10 giây khởi động nóng, 30 giây đo, ba vòng (`./scripts/hbase-sweep.sh`).

| Tải (RPS) | Thành công/giây | Tỷ lệ lỗi | CPU server (100% = 1 CPU) | CPU HBase (200% = 2 CPU) | p95 thành công |
|---|---|---|---|---|---|
| 500 | 497,4–499,1 | 0,2–0,5% | 9–10% | 5–7% | 2,1–2,6 ms |
| 1.000 | 992,6–994,6 | 0,5–0,7% | 11–12% | 10–11% | 1,8–2,3 ms |
| 2.000 | 1.932–1.981 | 0,9–3,4% | 19–24% | 15–21% | 1,6–2,1 ms |
| 4.000 | 3.682–3.895 | 2,6–7,9% | 41–43% | 39–45% | 1,8–2,2 ms |

Ở 1.000 RPS vẫn có khoảng 0,5–0,7% request không thành công. Một lượt kiểm tra riêng ở 4.000 RPS (không khởi động
nóng) cho thấy server từ chối 11.336 request (`work_rejected_total`) khi client báo 11.337 lỗi: các lỗi này là 503 do
hết chỗ, không phải HBase lỗi. Lượt nguội đó thất bại tới 28,3%, nhiều hơn hẳn trạng thái ổn định, nên giai đoạn khởi
động nóng ảnh hưởng lớn và các lượt chính thức đều có 10 giây khởi động nóng.

### 13.4 Cỡ pool: `maxConcurrent` 2, 8 và 32 ở 4.000 RPS

Năm vòng, ba cấu hình xen kẽ trong cùng một vòng; mỗi lượt khởi động lại server.

| `maxConcurrent` | Thành công/giây (5 vòng) | Trung bình | Tỷ lệ lỗi | Request server từ chối | CPU server | p99 thành công |
|---|---|---|---|---|---|---|
| 2 | 3.527 · 3.731 · 3.774 · 3.745 · 3.887 | 3.733 | 2,8–11,8% | 3.392–14.188 | 41–47% | 2,2–3,2 ms |
| 8 | 3.953 · 3.844 · 3.970 · 3.960 · 3.879 | 3.921 | 0,7–3,9% | 893–4.678 | 41–47% | 2,4–8,5 ms |
| 32 | 3.959 · 3.979 · 3.834 · 3.917 · 3.855 | 3.909 | 0,5–3,6% | 626–4.347 | 42–52% | 10,8–47,5 ms |

- `maxConcurrent=2` kém hơn rõ rệt (trung bình 3.733, lỗi trung bình khoảng 6,7%).
- 8 và 32 cho cùng thông lượng trong phạm vi dao động giữa các vòng (3.921 và 3.909). 32 chỉ làm đuôi độ trễ xấu
  hơn (p99 tới 47,5 ms) và có timeout ở hai vòng (995 và 74 request), nên không có lý do dùng 32.
- Định luật Little (số request đang xử lý trung bình = RPS × thời gian mỗi request) chỉ đúng khi dùng thời gian mà
  request thật sự giữ chỗ. Bản nháp đầu của mục này dùng độ trễ p50 phía client (1,5 ms, gồm cả mạng và xếp hàng của
  client) và ra khoảng 6 request đồng thời; con số đó sai cơ sở. Số đo trong server (mục 13.4.1) cho thấy riêng `run()`
  chỉ trung bình 0,20–0,34 ms, tức khoảng 1 request đồng thời trong workload. Thời gian đọc request và ghi phản hồi
  nằm ngoài `run()` mà ta chưa đo, nên chưa tính được số chỗ thật sự bị giữ.
- GC không giải thích được dao động: tổng 137–262 ms trong 30 giây (dưới 1% thời gian).

### 13.4.1 Thời gian lời gọi HBase đo trong server

`TimedWorkload` bọc workload và xuất histogram `workload_duration_seconds` ở `/prometheus`. Năm vòng, hai cấu hình xen
kẽ, 4.000 RPS; chỉ tính trong 30 giây đo sau 10 giây khởi động nóng (`./scripts/hbase-sweep.sh "2 8" "4000" 5`).

| | `maxConcurrent=2` | `maxConcurrent=8` |
|---|---|---|
| Số lần ghi trong 30 giây | 106.783–116.747 | 114.173–118.904 |
| Trung bình mỗi lần ghi (trong server) | 0,20–0,28 ms | 0,23–0,34 ms |
| Số lần ghi chậm hơn 2 ms | 118–408 | 224–956 |
| Số lần ghi chậm hơn 10 ms | 8–50 | 63–194 |
| Số lần ghi chậm hơn 50 ms | 0–6 | 0–39 |
| Thành công/giây (trung bình) | 3.559–3.892 (3.683) | 3.805–3.963 (3.862) |
| Tỷ lệ lỗi (trung bình) | 2,7–11,0% (7,9%) | 0,9–4,9% (3,5%) |
| Request server từ chối | 3.253–13.340 | 1.096–5.827 |

- Chi phí trung bình của một lệnh ghi nhỏ (0,20–0,34 ms), khớp với p50 = 0,22 ms đo trực tiếp ở mục 13.2: bottleneck
  không phải thời gian trung bình của lời gọi HBase.
- Đuôi chậm vẫn có sau khi khởi động nóng, nên không chỉ là các lần ghi đầu tiên. Số lần chậm hơn 50 ms thay đổi mạnh
  giữa các vòng (0–39 ở `maxConcurrent=8`) và phụ thuộc cấu hình, không phải một con số cố định.
- `maxConcurrent=8` có nhiều lần chậm hơn và trung bình cao hơn `maxConcurrent=2`: nhiều lệnh ghi đồng thời tranh
  nhau tài nguyên (CPU của server hoặc của HBase); nguyên nhân cụ thể chưa xác định.
- Ở `maxConcurrent=8`, số request bị từ chối đi cùng số lần ghi chậm hơn 10 ms qua năm vòng (63 lần chậm: 1.096 từ
  chối; 91: 4.242; 116: 5.401; 138: 4.062; 194: 5.827), khoảng 17–47 từ chối mỗi lần chậm. Đây là tương quan trên năm
  điểm, chưa chứng minh nhân quả. Ở `maxConcurrent=2` có 250–494 từ chối mỗi lần chậm hơn 10 ms, nên ở đó từ chối chủ
  yếu do giới hạn chỗ chứ không do đợt khựng.

### 13.4.2 Request chờ ở thread nào

Một lượt riêng (4.000 RPS, `maxConcurrent=8`, ghi vào bảng mới `work_thr`, 10 giây khởi động nóng rồi 30 giây đo): lấy
mẫu `/prometheus` mỗi 0,5 giây (59 mẫu) và đếm row theo cột `thr`. Số row (141.382) bằng `work_completed_total` của
server (141.382), kể cả phần khởi động nóng; kết quả trong lượt đo: thành công 3.916/giây, lỗi 2,1%.

**Số row theo thread** (pool có `maxConcurrent + 1` = 9 thread):

| Thread | `http-worker-1` | `-2` | `-3` | `-4` | `-5` | `-6` | `-7` | `-8` | `-9` |
|---|---|---|---|---|---|---|---|---|---|
| Số row | 15.677 | 15.674 | 15.711 | 15.713 | 15.706 | 15.767 | 15.739 | 15.678 | 15.717 |

Cả chín thread chia việc gần đều (chênh nhau khoảng 0,6%), kể cả thread thứ chín; không có thread nào bị kẹt hay quá
tải. Lệnh ghi là đồng bộ, nên request chờ HBase ngay trong thread `http-worker` đang xử lý nó.

**Trạng thái thread trong lúc đo** (trung bình trên 59 mẫu; lớn nhất ghi trong ngoặc):

| RUNNABLE | WAITING | TIMED_WAITING | BLOCKED | `pool_active_threads` | `work_in_flight` |
|---|---|---|---|---|---|
| 1,41 (4) | 7,46 (8) | 0 (0) | 0,14 (4) | 3,51 (9) | 2,37 (8) |

- Thread rảnh của pool cũng ở trạng thái WAITING (chờ việc trong hàng đợi), nên số WAITING không tự nó cho biết bao
  nhiêu thread đang chờ HBase. Suy luận: trung bình 3,51 thread đang chạy việc, trong đó có chính request `/prometheus`
  đang lấy mẫu (một thread RUNNABLE), còn lại khoảng 2,5 thread của `/work`, khớp với `work_in_flight` trung bình
  2,37. Trừ thread lấy mẫu ra thì chỉ khoảng 0,4 thread RUNNABLE, nên trong khoảng 2,4 request đang xử lý, khoảng 2
  đang chờ chứ không dùng CPU. Đây là suy luận từ các giả định trên, chưa chứng minh bằng thread dump (image chỉ có
  JRE, không có `jstack`).
- Thời gian một request giữ chỗ ước khoảng 2,37 ÷ 3.916 ≈ 0,6 ms (định luật Little), trong khi `run()` trung bình
  0,20–0,34 ms ở mục 13.4.1 (đo ở lượt khác): khoảng 0,3 ms nằm ngoài `run()` (đọc request, ghi phản hồi). Cũng là ước
  lượng, chưa đo trực tiếp.
- BLOCKED lớn nhất 4 thread cho thấy có lúc nhiều thread tranh một khóa; chưa biết khóa nào.

### 13.4.3 Đuôi chậm của lời gọi ghi: các giả thuyết đã kiểm

Số liệu lấy theo đoạn đo của từng lượt: histogram của server, `/jmx` của HBase (cổng 16010) và `cpu.stat` của cgroup.

| Giả thuyết | Cách kiểm | Kết quả |
|---|---|---|
| HBase chặn ghi vì MemStore đầy | `blockedRequestCount`, `updatesBlockedTime` (cộng dồn) | 0 và 0: bị loại |
| Có lệnh ghi chậm quá 1 giây trong HBase | `slowPutCount`, `slowAppendCount` | 0 và 0 |
| GC của HBase làm đứng hình | số lần và thời gian GC theo lượt, so với số lần ghi chậm hơn 10 ms | không thấy bằng chứng (r = −0,25, 10 lượt). Không loại hẳn: số của JMX không bằng thời gian đứng hình (một lượt có 478 lần GC, 9.598 ms mà độ trễ vẫn bình thường) |
| Cuộn WAL | `rollRequest` theo lượt | đúng 2 lần mỗi lượt, không biến thiên nên không đánh giá được |
| Server bị cgroup chặn CPU (CFS quota) | `cpu.stat`, rồi A/B có và không ghim lõi | tương quan rất cao nhưng bỏ chặn không bớt đuôi chậm: không phải nguyên nhân chính |

Ở `maxConcurrent=8` (5 lượt), thời gian bị chặn CPU đi rất sát số lần ghi chậm hơn 10 ms (r = 0,96), ở
`maxConcurrent=2` thì không (r = 0,26). Để kiểm nhân quả, chạy A/B xen kẽ, 5 vòng, `maxConcurrent=8`, 4.000 RPS
(`./scripts/hbase-sweep.sh "8" "4000" 5 "- 0"`); trung bình 5 vòng:

| | `--cpus=1` | `--cpus=1 --cpuset-cpus=0` |
|---|---|---|
| Thời gian bị chặn CPU trong 30 giây | 186 ms | 0 ms |
| Thành công/giây | 3.907 | 3.924 |
| Số lần ghi chậm hơn 2 ms | 395 | 744 |
| Số lần ghi chậm hơn 10 ms | 79 | 89 |
| Số lần ghi chậm hơn 50 ms | 1,6 | 4,6 |
| Request bị từ chối | 2.789 (1.640–4.067) | 2.221 (709–3.486) |
| Thời gian ghi trung bình | 0,247 ms | 0,242 ms |

Ghim lõi xoá hết việc bị chặn nhưng đuôi chậm vẫn còn, nên tương quan 0,96 không phải quan hệ nhân quả đủ để giải
thích đuôi chậm. Phép thử này **không** phân biệt được "server thiếu CPU" (ghim một lõi thì các thread vẫn xếp hàng chờ
CPU) với "chậm ở phía HBase hoặc mạng". Phép thử tiếp theo có thể làm là cho server 2 CPU, chỉ để chẩn đoán. Nguyên
nhân gốc: chưa biết.

### 13.5 Điểm CPU của server chạm trần: 8.000 RPS

| `maxConcurrent` | Thành công/giây (2 vòng) | Tỷ lệ lỗi | CPU server | CPU HBase | p95 thành công |
|---|---|---|---|---|---|
| 8 | 4.588 · 5.037 | 42,0% · 36,6% | 98% · 106% | 77% · 88% | 30,2 · 23,5 ms |
| 32 | 4.488 · 3.875 | 40,1% · 45,0% | 92% · 87% | 67% · 63% | 1.043 · 1.057 ms |

Ở mức tải này CPU của server (1 CPU) chạm khoảng 90–100% trong khi HBase còn dư (dưới 90% của 2 CPU). Thêm chỗ
(`maxConcurrent=32`) không nâng được thông lượng mà làm p95 vọt lên khoảng 1 giây vì request xếp hàng chờ CPU. Trần
thành công/giây quan sát được ở đây khoảng 3.900–5.000, đo bằng hai vòng mỗi ô nên chỉ là khoảng ước lượng.

### 13.6 Kết luận có bằng chứng, và phần chưa chứng minh

**Có bằng chứng:**
1. Đến 4.000 RPS, không CPU nào cạn (server khoảng 41–52% của 1 CPU, HBase khoảng 38–50% của 2 CPU). Phần request
   thất bại là do giới hạn concurrency, đã khớp với bộ đếm từ chối của server. (Một lượt `maxConcurrent=32`, vòng 5,
   đạt 75% CPU HBase; chưa giải thích được.)
2. `maxConcurrent=2`, chọn cho việc đốt CPU, quá nhỏ cho việc chờ I/O; 8 giảm lỗi trung bình từ khoảng 6,7% xuống
   khoảng 2%; 32 không giúp thêm.
3. Ở khoảng 8.000 RPS, CPU của server (1 CPU) là giới hạn.

**Chưa chứng minh:**
- Nguyên nhân gốc của đuôi chậm trong lời gọi HBase (mục 13.4.3: đã loại việc chặn ghi do MemStore, chưa thấy bằng
  chứng cho GC của HBase, việc cgroup chặn CPU không phải nguyên nhân chính; cuộn WAL, CPU của server và mạng chưa
  kiểm được).
- Thời gian request giữ chỗ ngoài `run()` (đọc request, ghi phản hồi): mục 13.4.2 mới chỉ ước lượng khoảng 0,3 ms
  bằng định luật Little, chưa đo trực tiếp; và việc "khoảng 2 trong 2,4 request đang chờ" cần thread dump để chứng minh.
- Khóa nào làm thread BLOCKED (tới 4 thread cùng lúc trong 13.4.2).
- Nguyên nhân những đợt "khựng" làm p99 lên 10–47 ms ở `maxConcurrent=32`, và một lần dao động lớn không lặp lại
  (một vòng ở 4.000 RPS chỉ đạt 2.557 thành công/giây trong đợt đo trước, không xuất hiện trong 15 lượt sau).
- Tác dụng của muối khi chỉ có một region server.

### 13.7 Giới hạn của phép đo

- Client sinh tải chạy trên máy chủ và vào server qua cổng mở ra máy, nên độ trễ có cộng thêm đường đi này; máy chủ
  còn chạy việc khác (tải trung bình 1 phút trong lúc đo từ khoảng 4 đến 8).
- Ba đến năm vòng mỗi ô, hai vòng ở 8.000 RPS: đủ để thấy xu hướng, chưa đủ cho khoảng tin cậy chặt.
- HBase standalone trên đĩa cục bộ, không phải cụm thật; không đo độ bền, đọc hay compaction.

### 13.8 Cách chạy lại phần HBase

```bash
HBASE_HOME=$HOME/hbase/hbase-2.6.7 ./scripts/run-hbase.sh     # HBase: 2 CPU, 3 GB, heap 1 GB
./scripts/hbase-write.sh 5000 1 4                              # ghi thẳng, đo độ trễ put
./scripts/hbase-sweep.sh "2 8 32" "4000" 5                     # qua HTTP, xen kẽ maxConcurrent
```

## 14. Đưa 1.000 RPS thành công: nhiều bản server sau một proxy L7

Workload là `/work` đốt CPU 5 ms (bản gốc, không phải HBase). Mỗi bản server giữ đúng giới hạn 1 CPU, 3 GB;
`maxConcurrent=2`.

### 14.1 Các hướng

| Hướng | Nâng được trần không | Ghi chú |
|---|---|---|
| Thêm CPU cho một server | có, gần theo số lõi | đổi giới hạn 1 CPU của đề bài |
| Giảm CPU mỗi request | có | đổi công việc được giả lập |
| Đổi cách chia việc (thread, event loop) | không | 5 ms CPU vẫn là 5 ms CPU; chỉ ảnh hưởng độ trễ |
| Nhiều bản 1 CPU sau bộ cân bằng tải | có | **chọn hướng này** vì giữ nguyên giới hạn mỗi server |

### 14.2 Tính tài nguyên

Một bản cho khoảng 190 request thành công/giây (số đo, mục 2 và bảng dưới). 1.000 / 190 ≈ 5,3, nên cần ít nhất 6
bản. Máy ảo k3s có 10 CPU và khoảng 7,7 GiB. Mỗi Pod xin `cpu: 1` và `memory: 512Mi` (giới hạn vẫn 3Gi): với
`requests` memory 3Gi như trước thì chỉ xếp được 2 Pod.

### 14.3 Cách đo

`./scripts/k8s-scale.sh "<số bản>" 1000 <vòng> "svc traefik"`: client chạy trong một Pod, khởi động nóng 15 giây,
đo 30 giây. `svc` gọi thẳng Service (kube-proxy, chia theo kết nối, L4). `traefik` đi qua Ingress
`k8s/ingress.yaml` (Traefik có sẵn trong k3s, chia theo request, L7).

### 14.4 Kết quả ở 1.000 RPS

Một bản (3 vòng, qua Service): 190–192 thành công/giây, khoảng 81% bị từ chối.

Sáu và tám bản, trung bình 5 vòng, hai đường đo xen kẽ (trong ngoặc là thấp nhất – cao nhất):

| | 6 bản, L4 | 6 bản, L7 | 8 bản, L4 | 8 bản, L7 |
|---|---|---|---|---|
| Thành công/giây | 848 (835–866) | 997 (994–998) | 892 (870–917) | 998 (997–999) |
| Lỗi (503) | 15,2% | 0,32% (0,2–0,6) | 10,8% | 0,20% (0,1–0,3) |
| p95 của request thành công | 8,3 ms | 10,5 ms | 9,0 ms | 10,5 ms |
| p99 | 15,8 ms | 15,5 ms | 15,5 ms | 16,5 ms |
| Request mỗi Pod trong 30 giây (ít nhất – nhiều nhất, TB) | 2.993 – 7.511 | 5.000 – 5.000 | 1.529 – 6.321 | 3.750 – 3.750 |
| CPU của node (tổng 1.000%) | 462% | 564% | 497% | 558% |
| CPU của Traefik (100% = 1 lõi) | – | 21% | – | 22% |

- **Nguyên nhân L4 không đạt là chia tải lệch, không phải thiếu CPU.** kube-proxy chọn Pod một lần cho mỗi kết nối,
  mà client dùng lại kết nối cho nhiều request. Ở một lượt đo trước đó với 8 bản, có Pod không nhận request nào.
  Thêm từ 6 lên 8 bản chỉ giảm lỗi từ 15% xuống 11%.
- **L7 chia đều tuyệt đối** và đưa thành công lên 997–998/giây.
- Giá của L7: thêm một chặng (p95 cao hơn khoảng 1,5–2 ms; p95 ở L4 chỉ tính trên phần thành công nên không so
  hoàn toàn ngang nhau) và khoảng 0,2 lõi cho Traefik. Traefik không bị giới hạn CPU, nên đây là tài nguyên nằm
  ngoài giới hạn 1 CPU của các bản server.
- p95 ở cả bốn ô thấp hơn nhiều so với mục tiêu 200 ms.

### 14.5 Phần chưa đạt và giới hạn

- **Chưa phải mọi request đều thành công:** còn 0,2–0,3% bị từ chối. Giải thích hợp lý là request đến dồn cục trong
  khoảnh khắc ngắn, vượt 2 chỗ của một Pod (`maxConcurrent=2`), và server từ chối ngay thay vì xếp hàng. Chưa được
  chứng minh bằng số đo. Hai hướng thử tiếp: tăng số bản, hoặc cho chờ trong một hàng đợi có giới hạn.
- Mỗi lượt đo 30 giây; chưa đo tải kéo dài.
- Client, server và Traefik cùng chạy trên một máy, trong một node k3s. Chưa thử nhiều node.
- Các số đo ở đây là đường đi trong cluster, không so trực tiếp với số đo qua Docker ở các mục trước, trừ mốc một
  bản (khoảng 190/giây, khớp).

## 15. Retry ngay lập tức khi server quá tải

Câu hỏi: client gặp 503 mà gọi lại ngay thì chuyện gì xảy ra? Client `RetryingWorkClient` gọi lại khi 503, timeout
hoặc lỗi kết nối; bật bằng `-Dclient.maxRetries=N`. Một server 1 CPU, `maxConcurrent=2`, 1.000 RPS, đo 30 giây, ba
vòng xen kẽ, mỗi lượt một server mới (`./scripts/retry-storm.sh "0 3" 1000 3`). Trung bình ba vòng:

| | Không retry | Tối đa 3 lần retry |
|---|---|---|
| Lượt server nhận mỗi giây | 1.000 | 3.740 |
| Request thành công mỗi giây | 188 | 170 |
| Lỗi cuối cùng phía client | 81,2% | 83,1% |
| p95 của request thành công | 52,5 ms | 63,7 ms |

- **Tải lên server nhân khoảng 3,7 lần** (nhiều nhất có thể là 4: một lần đầu và ba lần lại).
- **Thành công không tăng mà giảm khoảng 10%** (cả ba vòng đều thấp hơn). Giải thích hợp lý là server tốn thêm CPU
  để nhận và từ chối các lượt gọi lại; CPU không được đo trong phép thử này.
- Kết luận chỉ cho trường hợp quá tải kéo dài. Phép thử chưa đo lỗi thoáng qua, nơi retry có thể có ích.

### 15.1 Thêm backoff và jitter

`-Dclient.backoffMillis=100`: trước lần thử lại thứ 1, 2, 3 chờ ngẫu nhiên trong 0–100, 0–200, 0–400 ms. Ba vòng,
ba kiểu xen kẽ (`./scripts/retry-storm.sh "0 3 3:100" 1000 3`). Đây là một đợt đo mới nên số không trùng hẳn bảng
trên. Trung bình ba vòng:

| | Không retry | Retry ngay | Retry có backoff và jitter |
|---|---|---|---|
| Lượt server nhận mỗi giây | 1.000 | 3.740 | 3.709 |
| Request thành công mỗi giây | 186 | 169 | 170 (165–175) |
| p95 của request thành công (gồm cả thời gian chờ) | 53 ms | 64 ms | 527 ms |

- **Backoff không giảm tải và không tăng thành công** khi quá tải kéo dài: request mới vẫn đến đều 1.000/giây và mỗi
  request vẫn gọi gần đủ 4 lần, chỉ là muộn hơn.
- **Độ trễ tệ hơn hẳn:** p95 527 ms, vượt mục tiêu 200 ms, vì độ trễ gồm cả thời gian chờ.
- Muốn giảm tải trong tình huống này phải giảm số lần gọi lại: giới hạn tỉ lệ retry trên toàn client (mục 15.2)
  hoặc ngắt mạch (circuit breaker, mục 15.3).

### 15.2 Retry budget

`-Dclient.retryBudgetPercent=10`: mỗi request mới bỏ 10 xu vào ngân sách chung, mỗi lần gọi lại tốn 100 xu, tích tối
đa cho 100 lần. Gọi lại ngay, không backoff, để chỉ khác nhau ở ngân sách. Ba vòng, ba kiểu xen kẽ
(`./scripts/retry-storm.sh "0 3 3:0:10" 1000 3`), trung bình:

| | Không retry | Retry không giới hạn | Retry với budget 10% |
|---|---|---|---|
| Lượt server nhận mỗi giây | 1.000 | 3.742 | 1.100 |
| Request thành công mỗi giây | 189 | 170 | 186 |
| p95 của request thành công | 52 ms | 63 ms | 53 ms |

- Budget chặn tải ở đúng 1.100 lượt/giây (thêm 10%), và thành công gần bằng khi không retry.
- Budget **không làm tăng** thành công khi quá tải kéo dài; tác dụng của nó là giới hạn thiệt hại. Chưa đo trường
  hợp lỗi thoáng qua, nơi retry mới có thể cứu được request.

### 15.3 Circuit breaker

`CircuitBreakingWorkClient` bọc ngoài `RetryingWorkClient`: sau N lỗi liên tiếp (503, timeout, lỗi kết nối) cầu dao mở
và chặn ngay tại client trong một khoảng cooldown; hết cooldown chỉ cho một request thử đi, thành công thì đóng lại,
thất bại thì mở lại. Request bị chặn không gọi server và không được báo cho cầu dao như một lỗi. Bật bằng
`-Dclient.breakerFailures=N` và `-Dclient.breakerCooldownMillis=C`. Mọi kiểu dưới đây dùng retry 3 lần, backoff
100 ms, budget 10%; một server 1 CPU, 1.000 RPS, 30 giây, ba vòng xen kẽ
(`./scripts/retry-storm.sh "3:100:10 3:100:10:5:1000 ..." 1000 3`). Trung bình ba vòng:

| Cấu hình | Ngưỡng lỗi | Cooldown | Thành công mỗi giây | Server nhận mỗi giây | p95 thành công |
|---|---|---|---|---|---|
| Không cầu dao | không có | không có | 189 | 1.100 | 55 ms |
| B | 5 | 1.000 ms | 24 | 75 | 97 ms |
| C | 20 | 1.000 ms | 24 | 95 | 105 ms |
| D | 5 | 5.000 ms | 4,5 | 15 | 99 ms |
| E | 5 | 200 ms | 98 | 301 | 91 ms |

- **Cầu dao giảm mạnh tải lên server nhưng cũng giảm mạnh số request thành công** trong tình huống này: server
  không chết mà vẫn xử lý được khoảng 190 request/giây, nên chặn nhiều là bỏ phí khả năng của nó. Ngay cấu hình nhẹ
  nhất (E) cũng chỉ đạt khoảng một nửa so với không có cầu dao.
- **Cooldown quyết định kết quả nhiều hơn ngưỡng lỗi:** cooldown 5 giây còn 4,5 thành công mỗi giây, cooldown 200 ms
  được 98. Tăng ngưỡng từ 5 lên 20 gần như không đổi (24 và 24). Giả thuyết: ở tỉ lệ lỗi 81% thì 20 lỗi liên tiếp
  cũng đến rất nhanh, nên cầu dao vẫn mở gần hết thời gian; chưa kiểm chứng riêng.
- **Cầu dao chỉ chặn bớt, không đưa server ra khỏi quá tải:** ở cấu hình E server vẫn nhận khoảng 300 lượt mỗi giây,
  cao hơn khả năng khoảng 190, và vẫn từ chối hàng nghìn request.
- Tỉ lệ lỗi phía client tăng lên 90–99,6% vì request bị chặn được tính là lỗi kết nối. Con số này không so sánh trực
  tiếp được với 81% khi không có cầu dao.
- Kết luận chỉ cho server quá tải một phần như phép thử này. Cầu dao thường dùng cho server hỏng hẳn hoặc quá chậm,
  nơi mỗi request gửi đi làm tình hình tệ hơn; trường hợp đó chưa đo.

## 16. Idempotency: gọi lại không được ghi trùng

Câu hỏi: khi server đã ghi vào HBase nhưng client không nhận được phản hồi (timeout) rồi gọi lại, có ghi trùng không?
Trước thay đổi này row key là `bucket-epochMillis-rid`, mà `rid` do server sinh bằng bộ đếm và `epochMillis` là giờ ghi,
nên mỗi lần gọi lại ra một row mới.

**Thiết kế (chỉ đường HTTP với HBase, không đổi interface `Workload` và `AsyncWorkClient` của mentor):**
- Row key chỉ tính từ `rid`: `bucket-rid` (`HBaseResultStore.rowKey(rid, buckets)`); giờ ghi vẫn lưu ở cột `ts`.
  Cái giá: key không còn xếp theo thời gian, không quét khoảng thời gian bằng key được nữa.
- Client sinh một mã cho mỗi request (`RetryingWorkClient`, xin đúng một lần, mọi lần thử dùng lại) và gửi trong header
  `Idempotency-Key` (`WorkClient`); `WorkHandler` đọc header, kiểm tra (số không âm, trong phạm vi `long`, sai thì 400),
  rồi gọi `IdempotentWorkload.run(durationMs, requestId)`; `HBaseWorkload` dùng mã đó làm `rid`.
- `Put` vào cùng row key ghi đè (HBase thêm một version), nên gọi lại cùng mã không tạo row mới.

**Phép đo.** Hạ timeout của client xuống 3 ms (`-Dclient.timeoutMillis=3`) để một phần request bị timeout dù server
vẫn ghi xong (mô phỏng mất phản hồi; đây là cách làm có chủ ý, không phải lỗi mạng thật). 500 RPS, tối đa 3 lần gọi
lại (gọi ngay, không backoff), server 1 CPU và `maxConcurrent=8`, HBase 2 CPU, mỗi lượt: bảng trống, server mới,
10 giây khởi động nóng, 30 giây đo; ba vòng, hai chế độ xen kẽ (`./scripts/idempotency.sh 3 500 3`). `rows` là số row
HBase có thêm trong đoạn đo, `sent` là số request client gửi (15.000):

| Vòng | Không gửi mã: rows − sent | Có gửi mã: rows − sent |
|---|---|---|
| 1 | +46 | −15 |
| 2 | +85 | −4 |
| 3 | +110 | −3 |
| Trung bình | **+80** | **−7** |

- **Không gửi mã, `rows` luôn lớn hơn số request**: ít nhất 46, 85 và 110 row ghi trùng. Đây là cận dưới, vì có request
  không để lại row nào cũng làm hiệu này nhỏ đi.
- **Có gửi mã, `rows` không bao giờ vượt `sent`** (nhỏ hơn 3–15 row: các request mà mọi lần thử đều không tới được bước
  ghi). Mỗi mã chỉ ứng với tối đa một row.
- Số request thành công mỗi giây gần như như nhau (498,4 và 498,5); số lần gọi lại thay đổi mạnh giữa các vòng
  (94–279 mỗi 15.000 request) vì timeout 3 ms là điều kiện rất nhiễu. Chỉ có ba vòng, nên con số +80 chỉ cho biết bậc
  độ lớn, không phải một giá trị chính xác.

**Lỗi chỉ thấy được khi đo thật.** Lần chạy đầu ở chế độ có mã vẫn ra `rows` lớn hơn `sent` (15.025 so với 15.000), điều
mà thiết kế nói là không thể. Nguyên nhân: `ServerMain` bọc workload trong `TimedWorkload` để đo thời gian, mà lớp này
chỉ cài `Workload`, nên `WorkHandler` thấy "workload không biết dùng mã" và âm thầm bỏ qua header. Mọi test trước đó dùng
đối tượng giả nên đều qua. Đã sửa (`TimedWorkload` truyền mã xuống) và thêm test ở chỗ nối (`WorkHandler` bọc
`TimedWorkload`). Hai lần chạy đầu của quy trình đo cũng bị bỏ vì lỗi của chính phép đo: xoá bảng khi server đang giữ
kết nối làm mọi request trả 500, và biểu thức đọc kết quả `count` bị sai; số liệu hai lần đó không dùng.

**Giới hạn:**
- Mã hiện là bộ đếm trong một tiến trình client: hai client cùng chạy sẽ cấp trùng mã và ghi đè lên nhau. Hệ thống thật
  cần mã duy nhất toàn cục (ví dụ UUID), kéo theo đổi định dạng key.
- Row ghi đè mang `ts` và tên thread của **lần ghi cuối**, không phải lần đầu.
- Chỉ phủ HTTP với HBase. gRPC và Vert.x chưa gửi hay đọc mã; workload đốt CPU không có trạng thái nên không cần.
- Chưa kiểm tra trường hợp hai lần thử của cùng một mã chạy **đồng thời** trên server (hai ghi đè cùng lúc); với `Put`
  thì kết quả cuối vẫn là một row, nhưng chưa có phép đo riêng.

## 17. Kafka: dự đoán viết trước khi đo

Mentor yêu cầu viết dự đoán trước khi đo. Phần dự đoán này được viết trước khi có số đo Kafka (commit chung với kết quả, nên lịch sử git không chứng minh được thứ tự); kết quả đo ở 17.1 trở đi.

**Tình huống:** 1000 request mỗi giây vào Kafka, consumer chỉ xử lý được 190 message mỗi giây. Vì sink hiện ghi thẳng
HBase nên nhanh hơn nhiều; để có đúng 190 mỗi giây, sink sẽ được làm chậm có chủ đích (mỗi message tốn khoảng 5 ms như
workload CPU ban đầu). Điều này sẽ được ghi lại khi đo.

**Dự đoán của người học:**

1. Sau 10 phút, hàng đợi dài (1000 × 60 × 10) − (190 × 60 × 10) = 600.000 − 114.000 = **486.000 message**.
2. Độ trễ đầu-cuối: thời gian xử lý một message là 1000 / 190 ≈ 5,26 ms; nhân với số message đang chờ (486.000) ra
   tổng thời gian chờ, **khoảng 2.558 giây (khoảng 42,6 phút)** cho message đến vào phút thứ 10. Người học coi như hàng
   đợi đã đầy khi tính.
3. Kafka giúp **burst ngắn**, không giúp quá tải kéo dài: quá tải kéo dài mà thêm Kafka thì cũng như một hàng đợi
   thường cấp cho một pool xử lý. Ưu điểm của Kafka ở đây là khả năng giữ lại (retain) message.

(Hai con số 486.000 và 2.558 giây do Claude tính theo công thức của người học; lập luận và công thức là của người học.)

### 17.1 Kết quả đo, so với dự đoán

Một lượt (`./scripts/kafka-backlog.sh 1000 600 5`): tải 1.000 RPS trong 10 phút vào server (bỏ message vào Kafka,
`maxConcurrent=32`, 1 CPU), sink bị làm chậm bằng cách đốt 5 ms CPU mỗi message (container 1 CPU), 3 partition, rồi chờ
sink xử lý hết. Chỉ một lượt, chưa lặp lại. Sink thực tế xử lý khoảng 190–192 message mỗi giây, khớp với giả định.

| | Dự đoán | Đo được |
|---|---|---|
| Hàng đợi (lag) lúc tải dừng, khoảng phút 10 | 486.000 | **480.789** (−1,1%) |
| Độ trễ đầu-cuối của message gửi vào cuối đợt tải | khoảng 2.558 giây (42,6 phút) | **khoảng 2.520 giây (42,0 phút)** (−1,5%) |

- Lag tăng đều khoảng 750–840 message mỗi giây trong đợt tải (995 vào trừ 190 ra ≈ 805), không có điểm nào "đầy": Kafka
  giữ hết 480.789 message, không từ chối và không mất message nào (sink ghi 597.973 message: 596.973 request
  được nhận cộng 1.000 message khởi động).
- Chênh nhỏ so với dự đoán đến từ việc 3.027 trên 600.000 request (0,5%) bị lỗi HTTP ở đầu vào, nên tốc độ vào thực tế
  là 995 chứ không phải 1.000 mỗi giây. Chưa rõ nguyên nhân của các lỗi này (log server không có exception; nghi vấn là
  503 do vượt `maxConcurrent`, chưa kiểm chứng).
- Sink xả với tốc độ 191,6 message mỗi giây, mất 2.512 giây từ lúc tải dừng đến khi hàng đợi về 0.
- **Điều đáng chú ý:** phía client vẫn thấy thành công 99,5% với p95 6,9 ms, trong khi message thật sự đến HBase muộn
  tới 42 phút. Latency client đo được ở đường Kafka chỉ là thời gian "đã nhận", không phải thời gian "đã ghi".
- Dự đoán số 3 (Kafka giúp burst ngắn, không giúp quá tải kéo dài) **chưa được kiểm tra riêng**: phép đo này cho thấy
  quá tải kéo dài làm hàng đợi dài vô hạn, nhưng chưa đo trường hợp burst ngắn.

### 17.2 Burst ngắn: có Kafka và không có

Tiêu chí đặt trước khi đo: dự đoán "Kafka giúp burst ngắn" được ủng hộ nếu (a) đầu vào gần như không từ chối, (b) mọi
message được nhận đều được ghi vào HBase, (c) thời gian xả gần bằng (số message tồn) chia 190. Burst: 1.000 RPS trong
30 giây rồi dừng (`./scripts/kafka-backlog.sh 1000 30 5`), sink bị làm chậm 5 ms CPU mỗi message. So với một server 1 CPU
ghi thẳng bằng workload CPU 5 ms (cùng nghẽn khoảng 190 mỗi giây, `./scripts/retry-storm.sh "0" 1000 1`). Mỗi bên một lượt,
chưa lặp lại; hai bên khác workload nên chỉ so được nghẽn đầu vào, không so được thời gian xử lý từng message.

| | Qua Kafka (sink chậm 190/s) | Ghi thẳng, nghẽn 190/s |
|---|---|---|
| Request thành công ở đầu vào | 29.893 / 30.000 (99,6%) | khoảng 5.650 / 30.000 (18,8%) |
| Request bị từ chối | 107 (0,36%) | 24.355 (81,2%) |
| p95 của request thành công | 7,1 ms | 52,7 ms |
| Message sink đã ghi (không tính khởi động) | 29.893 (đúng bằng số được nhận) | khoảng 5.650 |
| Thời gian từ lúc dừng tải đến khi xử lý hết | 134 giây (lag lúc dừng tải 23.704) | không có hàng đợi |

- (a) Đạt một phần: 0,36% bị từ chối, nhỏ nhưng vẫn lớn hơn ngân sách lỗi 0,1% của SLO 99,9%.
- (b) Đạt: 29.893 message được nhận, sink ghi 30.893 (gồm 1.000 message khởi động), không mất message nào. Đây là số sink
  đếm, chưa đếm lại row trong HBase.
- (c) Gần đạt: 23.704 / 190 ≈ 125 giây theo tính, đo được 134 giây (cao hơn khoảng 7%; sink chậm hơn 190 một chút ở
  đầu lượt, chưa tìm hiểu thêm).
- Kết luận có giới hạn: với một burst 30 giây, Kafka nhận được gần như toàn bộ lượng tải và xử lý hết sau khoảng
  2 phút, trong khi đường ghi thẳng làm mất khoảng 81% request. Cái giá là độ trễ đầu-cuối của message cuối đợt tải
  lên tới khoảng 133 giây, dù client chỉ thấy p95 7,1 ms. Cùng với 17.1 (quá tải kéo dài thì hàng đợi tăng đều và
  message cuối chờ khoảng 42 phút), kết quả phù hợp với dự đoán số 3.
- Chưa giải thích được: đường Kafka vẫn từ chối khoảng 0,4% request (0,5% ở lượt 10 phút) trong khi server chỉ ở
  khoảng 16% công suất (mỗi lần gửi mất khoảng 5 ms với 32 chỗ chạy cùng lúc). Nếu nguyên nhân giống nhau thì mức
  0,3% của cấu hình 6 pod chưa chắc do thiếu công suất; cần đếm riêng số 503 và số lỗi khác ở phía server để biết.

### 17.3 Lỗi đầu vào của đường Kafka là mã nào

Server giờ xuất thêm hai thứ ở `/prometheus`: `http_responses_total{code=...}` (đếm theo mã trạng thái, bằng một
`Filter` gắn vào `/work`) và `worker_queue_wait_seconds` (thời gian tác vụ chờ trong hàng đợi của pool trước khi một
thread chạy nó, bằng cách bọc `Executor`). Chạy lại burst 30 giây ở 1.000 RPS (`./scripts/kafka-backlog.sh 1000 30 5`), một
lượt, lấy số của server sau khi tải dừng:

| | Số liệu |
|---|---|
| Phản hồi 200 / 503 | 30.544 / 456 |
| `work_rejected_total` (giới hạn chạy cùng lúc từ chối) | 456, đúng bằng số 503 |
| Phản hồi khác 200 và 503 (500, 4xx) | 0 |
| Chờ trong hàng đợi pool, dưới 0,25 ms | 30.341 / 31.108 (97,5%) |
| Chờ trong hàng đợi pool, trên 5 ms / trên 10 ms / trên 50 ms | 87 / 33 / 0 |
| Thời gian lời gọi workload (gửi lên Kafka và chờ xác nhận): trung bình | 3,6 ms |
| Lời gọi workload trên 10 ms / trên 50 ms | 539 / 153 |
| CPU của server | khoảng 16% của 1 CPU; GC 59 lần, tổng 65 ms |

- **Mọi lỗi đầu vào là 503 do giới hạn `maxConcurrent=32`**, không phải lỗi 500 hay lỗi khác.
- Tỉ lệ lỗi dao động giữa các lượt cùng cấu hình: 0,36% (107/30.000) ở lượt trước, 1,5% (456) ở lượt này, 0,5% ở lượt
  10 phút. Chỉ có ba lượt, chưa đủ để nói con số nào là điển hình.
- Với 1.000 request mỗi giây và trung bình 3,6 ms mỗi lời gọi, số request chạy cùng lúc trung bình chỉ khoảng 4, xa so
  với giới hạn 32. Để chạm 32 phải có những khoảng ngắn mà nhiều lời gọi cùng chậm một lúc. Có 153 lời gọi trên 50 ms
  (0,5%), cùng cỡ với số lỗi, nên **giả thuyết (chưa kiểm chứng)** là lỗi đến từ những đợt chậm đồng loạt trong lời gọi
  gửi lên Kafka, không phải từ việc thiếu công suất kéo dài. GC (tổng 65 ms) và chờ trong hàng đợi pool (không có tác
  vụ nào trên 50 ms) không đủ để giải thích.
- Chưa biết vì sao các lời gọi chậm đồng loạt. Cần một phép đo chi tiết hơn (số request đang chạy lấy mẫu mỗi
  vài chục mili giây, đối chiếu với độ trễ từng lần gửi lên Kafka).
- Nếu giả thuyết đúng, hướng "hàng đợi có giới hạn" (cho request chờ vài chục ms thay vì từ chối ngay) hợp với loại lỗi
  này hơn hướng thêm pod; nhưng với cấu hình 6 pod ghi bằng workload CPU thì nguyên nhân có thể khác, chưa kiểm tra.
