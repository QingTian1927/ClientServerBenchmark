# M4-01: Ghi báo cáo ra file CSV

## 1. Vì sao cần

Báo cáo in ra màn hình rồi mất. Sang M5 bạn sẽ chỉnh server và chạy lại nhiều lần, rồi phải trả lời "lần nào tốt
hơn?". Giống chủ quán có một cuốn sổ: dòng đầu ghi tên các cột, mỗi ngày thêm đúng một dòng, không xé trang cũ.

```
ngày , khách , bị đuổi
thứ 2, 100   , 0
thứ 3, 1000  , 340
```

File CSV là cuốn sổ đó: các cột ngăn bằng dấu phẩy, mở được bằng bảng tính.

## 2. Các lựa chọn định dạng

| Định dạng | Hợp với | Điểm yếu |
|---|---|---|
| Chữ in ra màn hình | người đọc ngay | máy khó đọc lại, không giữ được |
| CSV (bài này) | nhiều lần chạy cùng một bộ cột, vẽ biểu đồ | không có cấu trúc lồng nhau, không có kiểu dữ liệu |
| JSON | một lần chạy có cấu trúc phức tạp, chương trình khác đọc | dài, bảng tính khó mở; JDK không có sẵn thư viện đọc/ghi |

Chọn CSV vì ta so sánh nhiều lần chạy và không phải thêm dependency.

## 3. Hai cái bẫy

1. **Dấu phẩy thập phân.** Máy đặt tiếng Việt viết `0,34`, mà dấu phẩy lại là dấu ngăn cột. Đoán số cột rồi chạy:

   ```bash
   java -cp out/build/classes:out/build/test-classes com.benchmark.lab.CsvLocaleLab
   ```

2. **Không có số thì để trống, đừng ghi 0.** "p95 = 0 ms" đọc như server cực nhanh.

## 4. Task

Làm theo thứ tự, trong `report/CsvReport.java`:

1. `append(file, row)`: mở sổ. Chưa có sổ thì tạo và ghi tên cột, rồi thêm một dòng vào cuối.
2. `row(targetRps, summary)`: viết một dòng, đúng thứ tự cột trong `HEADER`.

`BenchmarkMain` đã gọi sẵn hai hàm này và ghi vào `results/benchmark.csv` (không đưa lên git).
Test là đặc tả: `CsvReportTest` (4 test đỏ lúc bắt đầu).

Công cụ cho `append`: `Files.exists`, `Files.createDirectories(file.getParent())`,
`Files.writeString(file, text)` và `Files.writeString(file, text, StandardOpenOption.APPEND)`.

Công cụ cho `row`: `String.format(Locale.ROOT, "%d,%.4f,%s", ...)`; các getter của `Summary`.

## 5. Các bước còn lại của M4

- M4.2: chạy nhiều mức RPS trong một lệnh, có lần chạy làm nóng (warm-up) bỏ đi.
- M4.3: histogram độ trễ.
- M4.4: CPU, bộ nhớ, GC của server (mentor yêu cầu trong báo cáo).

## 6. Quiz (sau khi code xong)

1. Vì sao `append` phải thêm vào cuối chứ không ghi đè?
2. Một cột `p95_ms` bị trống. Điều gì đã xảy ra ở lần chạy đó?
