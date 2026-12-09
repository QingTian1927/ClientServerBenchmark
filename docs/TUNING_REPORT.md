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
