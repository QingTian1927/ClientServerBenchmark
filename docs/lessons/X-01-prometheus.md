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

## 6. Chặng B: chạy Prometheus và Grafana

Cấu hình nằm trong `monitoring/` (Prometheus 3.16.0, Grafana 13.3.2, đọc server mỗi 2 giây).

```bash
docker compose -f monitoring/docker-compose.yml up -d
```

Server phải đang mở cổng 8080. Kiểm tra Prometheus có đọc được không: mở http://127.0.0.1:9090/targets, trạng thái
phải là `UP`.

Dừng khi học xong:

```bash
docker compose -f monitoring/docker-compose.yml down
```

## 7. Chặng C: tự vẽ biểu đồ

Mở http://127.0.0.1:3000, tạo Dashboard, thêm một panel với nguồn Prometheus đã khai sẵn.

| Panel | Truy vấn |
|---|---|
| Thành công mỗi giây | `rate(work_completed_total[10s])` |
| Bị từ chối mỗi giây | `rate(work_rejected_total[10s])` |
| CPU (%) | `rate(process_cpu_millis_total[10s]) / 10` |
| Thread theo trạng thái | `pool_threads_by_state` |
| Hàng đợi của pool | `pool_queue_size` |

`process_cpu_millis_total` tăng 1.000 mỗi giây khi bận trọn một CPU, nên chia 10 ra phần trăm.

Lưu ý khi đọc: `/prometheus` dùng chung pool với `/work`, nên chính lần đọc số cũng chiếm một thread.
