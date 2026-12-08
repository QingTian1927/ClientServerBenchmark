# M3-03: Tổng hợp kết quả và percentile

Bạn đã có bộ phát tải và danh sách độ trễ. Bài này biến chúng thành vài con số đọc được, và học cách các con số đó
có thể đánh lừa.

## 1. Percentile bằng ví dụ

Mười độ trễ (ms), đã sắp xếp:

| hạng | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| ms | 8 | 9 | 10 | 10 | 11 | 12 | 13 | 15 | 40 | 900 |

"p90 = 40 ms" nghĩa là **90% request xong trong vòng 40 ms**. Cách tính nearest rank:
`hạng = ceil(percentile × n / 100)`, ở đây `ceil(90 × 10 / 100) = 9`, phần tử thứ 9 là 40.

Trung bình của dãy này là 102,8 ms: chín trên mười request nhanh hơn con số đó. Một request 900 ms kéo trung bình
đi xa, nên yêu cầu của mentor dùng p95 chứ không chỉ trung bình.

Lưu ý khi viết code: nhân trước, chia sau (`p * n / 100`). `p / 100 * n` có sai số số thực.

## 2. Bản đồ lựa chọn

| Cách | Bộ nhớ | Độ chính xác | Khi nào dùng |
|---|---|---|---|
| Giữ hết rồi sắp xếp (bài này) | tăng theo số request | chính xác | benchmark ngắn: 1.000 RPS trong 60 s là 60.000 giá trị |
| Nội suy tuyến tính | như trên | khác nearest rank khi ít mẫu | bảng tính, thư viện thống kê |
| Histogram theo khoảng (HdrHistogram, histogram của Prometheus) | cố định | xấp xỉ theo độ rộng khoảng | server chạy lâu, cần gộp nhiều máy |
| t-digest | nhỏ | xấp xỉ, tốt ở đuôi | hệ giám sát |

Các thư viện ở hai dòng cuối mình mô tả theo tài liệu, chưa chạy trong project. Không thêm dependency ở bước này.

## 3. Ba cái bẫy

1. **Trung bình che mất đuôi.** Xem mục 1.
2. **Không lấy trung bình của các percentile.** Muốn p95 của hai cửa sổ thì phải tính trên toàn bộ dữ liệu.
3. **Lỗi trả nhanh làm số đo đẹp lên.** Server quá tải trả 503 trong vài ms. Nếu trộn chung, p50 "cải thiện" đúng lúc
   hệ thống đang hỏng. Vì vậy báo cáo cả hai: mọi request, và riêng request thành công. Đó là lý do
   `ResultCollector` cần giữ thêm `successLatencies` (dưới **cùng khóa** với hai trường kia).

Tương tự cho RPS: `sentRps` là tải bạn tạo ra, `successRps` là việc server làm được. Báo cáo một con số "RPS" mà
không nói là cái nào thì vô nghĩa.

Giới hạn của cách tính này: thời gian phát không gồm lúc chờ response cuối, nên `successRps` cao hơn thực tế một
chút, nhất là khi lần chạy ngắn hoặc server trả lời chậm.

## 4. Thí nghiệm: đoán trước, chạy sau

Mở `src/test/java/com/benchmark/lab/PercentileLab.java`, đọc dữ liệu A, B, C và ghi dự đoán:

- A: trung bình, p50, p95 cái nào lớn, cái nào nhỏ? p95 có cho thấy request 3.000 ms không?
- B: "trung bình của hai p95" có bằng "p95 của toàn bộ" không?
- C: p95 của mọi request và p95 của request thành công chênh nhau bao nhiêu?

```bash
./scripts/test.sh
```

```bash
java -cp out/build/classes:out/build/test-classes com.benchmark.lab.PercentileLab
```

## 5. Task

1. `report/Percentiles.nearestRank`.
2. Một dòng trong `ResultCollector.record` (chỗ có `TODO M3.4`).
3. Tám hàm trong `report/Summary` (`toText` và `BenchmarkMain` đã viết sẵn).

Test là đặc tả: `PercentilesTest`, `SummaryTest`, và test mới trong `ResultCollectorTest`. Lúc bắt đầu có 10 test đỏ.

## 6. Chạy thật (sau khi test xanh)

Tab 1:

```bash
./scripts/run-server.sh 8080
```

Tab 2, lần lượt 100, 400 và 1.000 RPS, mỗi lần 10 giây:

```bash
java -cp out/build/classes com.benchmark.report.BenchmarkMain 1000 10
```

Đoán trước `errorRate` và `successRps` cho mỗi mức. Chú ý: máy bạn **không phải 1 vCPU**, nên trần 200 RPS không áp
dụng ở đây. Giới hạn đáng xét là `WORK_MAX_CONCURRENT = 4` với mỗi việc 5 ms. Client và server cũng chung một máy.
Số đo này chỉ để học cách đọc báo cáo, chưa phải kết quả của Capstone (cần giới hạn 1 vCPU, làm ở M5).

## 7. Quiz (sau khi code xong)

1. p95 = 80 ms, `errorRate` = 60%. Server này có "đạt yêu cầu p95 200 ms" không?
2. Vì sao `successLatencies` phải được thêm trong cùng khóa với `counts`?
3. Chạy 60 giây ở 1.000 RPS, bạn giữ bao nhiêu độ trễ? Chạy 24 giờ thì sao, và bạn đổi sang cách nào ở mục 2?
