# M4-02: Chạy nhiều mức tải, có làm nóng máy

## 1. Vì sao

Buổi sáng quán vừa mở: máy pha còn nguội, nhân viên chưa quen tay, mấy ly đầu rất lâu. Bấm giờ ngay lúc đó thì kết
quả nói về "quán lúc mới mở", không phải về quán.

Java cũng vậy. Lúc đầu JVM chạy code ở dạng thông dịch, sau khi thấy đoạn nào chạy nhiều thì mới biên dịch nó thành
mã máy nhanh hơn (JIT). Lớp được nạp lần đầu, kết nối được mở lần đầu. Vì thế ta chạy một lần **làm nóng** rồi vứt số
liệu của nó, sau đó mới đo.

Và thay vì gõ từng lệnh (dễ chạy chồng lên nhau như hôm trước), một lệnh chạy lần lượt: 100, rồi 400, rồi 1.000.

## 2. Các lựa chọn

| Cách | Được | Mất |
|---|---|---|
| Không làm nóng | nhanh; đo đúng lúc khởi động nếu đó là điều bạn quan tâm | số đầu lẫn chi phí khởi động |
| Làm nóng cố định vài giây (bài này) | đơn giản | không biết chắc đã đủ nóng chưa |
| Làm nóng tới khi số ổn định | đáng tin hơn | phải định nghĩa "ổn định" |
| JMH | công cụ chuẩn để đo một đoạn code Java, tự làm nóng | dành cho micro-benchmark, không phải đo server qua mạng |

JMH mình mô tả theo tài liệu, project không dùng.

## 3. Thí nghiệm: đoán trước

`WarmupLab` chạy cùng một tải 6 lần liên tiếp, mỗi lần 1 giây. Đoán: lần nào chậm nhất? p50 hay p99 bị ảnh hưởng
nhiều hơn?

```bash
./scripts/test.sh
```

```bash
java -cp out/build/classes:out/build/test-classes com.benchmark.lab.WarmupLab
```

## 4. Task

Trong `report/Sweep.java`, theo thứ tự:

1. `run(...)`: làm nóng (nếu thời gian khác 0), rồi với từng mức: chạy, tổng hợp, ghi một dòng.
2. `parseLevels(text)`: `"100,400,1000"` thành `[100, 400, 1000]`.

Bạn đã có đủ mảnh ghép: `runner.run(rps, duration)`, `new Summary(...)`, `CsvReport.row`, `CsvReport.append`.
Với `parseLevels`: `String.split`, `trim`, `Integer.parseInt` (tự ném lỗi khi không phải số).

Chạy thật sau khi test xanh (server đang bật):

```bash
java -cp out/build/classes com.benchmark.report.SweepMain 100,400,1000 10 5
```

## 5. Quiz

1. Vì sao ghi từng dòng ngay sau mỗi mức, không gom lại ghi một lần ở cuối?
2. Tình huống nào bạn **không** muốn làm nóng trước khi đo?
