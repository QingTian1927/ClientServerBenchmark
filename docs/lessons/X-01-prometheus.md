# X-01: Prometheus và Grafana

## 1. Ba vai

```
server (/prometheus)  ◄──  Prometheus: cứ vài giây ghé đọc, ghi kèm giờ  ◄──  Grafana: vẽ biểu đồ
```

Prometheus **tự đến lấy** (mô hình pull). Cách ngược lại là server tự đẩy số đi (push), ví dụ StatsD hay
OpenTelemetry gửi về collector.

## 2. Counter và gauge

| Loại | Thay đổi | Ví dụ ở server này | Cách đọc |
|---|---|---|---|
| counter | chỉ tăng | request bị từ chối | `rate(work_rejected_total[1m])`: mỗi giây tăng bao nhiêu |
| gauge | lên xuống | request đang chạy, hàng đợi của pool | đọc thẳng; có thể bỏ lỡ cú tăng ngắn giữa hai lần đọc |

Hai loại còn lại là **histogram** và **summary**, dùng cho độ trễ. Ta chưa làm.

## 3. Định dạng

```
# TYPE work_in_flight gauge
work_in_flight 2
```

Cùng một tên có thể chia nhiều đường bằng **nhãn**: `pool_threads_by_state{state="BLOCKED"} 0`.
Nhãn nhiều giá trị khác nhau (ví dụ mã người dùng) sẽ làm Prometheus phình to, nên tránh.

Ở đây ta tự viết định dạng để hiểu nó. Hệ thống thật thường dùng thư viện (Micrometer hoặc client chính thức của
Prometheus), mình mô tả theo tài liệu, project không thêm dependency.

## 4. Task chặng A

Trong `server/http/PrometheusText.java`:

1. `metric(name, type, value)`: trả về hai dòng.
2. `workMetrics(stats)`: ghép ba số liệu bằng `metric`.

Endpoint `/prometheus`, số liệu pool, trạng thái thread, CPU, heap và GC đã viết sẵn trong `PrometheusHandler`.
Test: `PrometheusTest` (3 test đỏ lúc bắt đầu).

Xem kết quả sau khi test xanh (server đang bật):

```bash
curl -s http://127.0.0.1:8080/prometheus
```

## 5. Còn thiếu

- **Thời gian request chờ trong hàng đợi** (mentor nhắc "waiting time"): chưa đo. `pool_queue_size` chỉ cho biết có
  bao nhiêu việc đang chờ, không cho biết chờ bao lâu.
- Chặng B: chạy Prometheus. Chặng C: Grafana.
