# M4-03: Server tốn bao nhiêu CPU, bộ nhớ, GC

## 1. Ý chính: đọc công tơ hai lần

Muốn biết tháng này dùng bao nhiêu điện, bạn đọc công tơ đầu tháng và cuối tháng rồi **trừ**. Công tơ chỉ tăng.

```
đầu tháng: 1.200 kWh      cuối tháng: 1.350 kWh      đã dùng: 150 kWh
```

JVM cũng có công tơ: tổng thời gian CPU đã dùng, tổng số lần GC, tổng thời gian GC. Ta đọc trước và sau mỗi mức tải.

`cpu_percent = (CPU đã dùng / thời gian thực trôi qua) × 100`

Ví dụ: trong 10 giây, server dùng 5 giây CPU thì là 50%. **100% là bận trọn một core.** Máy bạn có 10 core nên có thể
vượt 100%. Server của Capstone chỉ được 1 vCPU, tức trần là khoảng 100%.

**GC** (garbage collection) là JVM tạm dọn các object không còn dùng. Dọn nhiều hoặc lâu thì request phải chờ.
**Heap** là vùng nhớ chứa object; nó lên xuống theo hình răng cưa, nên một lần đọc chỉ là một thời điểm, không phải
mức dùng cao nhất.

## 2. Các cách lấy số liệu

| Cách | Được | Mất |
|---|---|---|
| MXBean trong JDK, server tự báo qua `/metrics` (bài này) | không thêm gì, client tự ghi | phải sửa server |
| `jstat -gc <pid>` | không sửa code | chạy tay, riêng GC và bộ nhớ |
| JDK Flight Recorder (JFR) | rất chi tiết, dùng khi tìm nguyên nhân | file phải mở bằng công cụ |
| `docker stats` | số của cả container | cần Docker, không biết GC |
| Micrometer + Prometheus + Grafana | cách thường gặp ở hệ thống thật | thêm dependency và hạ tầng |

Ba dòng giữa và cuối mình mô tả theo tài liệu, chưa chạy trong project. M5 sẽ dùng JFR khi cần tìm nguyên nhân.

Đọc `metrics/ProcessMetrics.read()` để thấy các MXBean được gọi thế nào.

## 3. Task

1. `report/ServerUsage`: ba hàm `cpuPercent`, `gcCount`, `gcMillis` (đọc sau trừ đọc trước).
2. `server/http/HttpBenchmarkServer`: một dòng đăng ký `/metrics` (chỗ `TODO M4.4`).

Phần đọc MXBean, endpoint, gọi `/metrics` và ghi `results/server.csv` đã viết sẵn.
Test là đặc tả: `ServerUsageTest`, `MetricsEndpointTest` (6 test đỏ lúc bắt đầu).

## 4. Chạy thật

Bật lại server rồi:

```bash
java -cp out/build/classes com.benchmark.report.SweepMain 100,400,1000 10 5
```

```bash
cat results/server.csv
```

Đoán trước: ở mức nào `cpu_percent` cao nhất, và có vượt 100 không? Nếu server chỉ được 1 core thì mức đó sẽ ra sao?

## 5. Quiz

1. `cpu_percent = 360` nghĩa là gì? Server 1 vCPU có chạy được tải đó như vậy không?
2. Vì sao phải trừ hai lần đọc, không lấy thẳng số đọc lần sau?
