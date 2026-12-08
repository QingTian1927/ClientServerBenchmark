# M6-01: gRPC, bước đầu là hợp đồng `.proto`

## 1. gRPC là gì

Client gọi một hàm nằm trên server gần như gọi hàm trong cùng chương trình. Nó gồm:

- **Protocol Buffers**: mẫu tin khai trước trong file `.proto`; công cụ `protoc` sinh code Java từ file đó. Trên đường
  truyền, mỗi trường được nhận ra bằng **số thứ tự**, không phải tên.
- **HTTP/2**: nhiều lời gọi đi xen kẽ trên cùng một kết nối.

| Cách | Hợp khi |
|---|---|
| REST + JSON | API công khai, cần đọc bằng mắt, gọi từ trình duyệt |
| gRPC | service gọi service nội bộ, cần hợp đồng chặt |
| WebSocket | server cần chủ động đẩy tin |

Đổi giao thức không giảm 5 ms CPU của workload. Phần chênh lệch ngoài 5 ms đó phải đo mới biết.

## 2. Ví dụ (quán cà phê, không phải đáp án)

```protobuf
syntax = "proto3";

option java_package = "com.example.coffee";
option java_multiple_files = true;

service CoffeeShop {
  rpc Order (OrderRequest) returns (OrderReply);
}

message OrderRequest {
  string drink = 1;     // 1, 2 là số ô trên phiếu, không phải giá trị mặc định
  int32 cups = 2;
}

message OrderReply {
  int32 wait_seconds = 1;
}
```

## 3. Việc của bạn

Tạo file `src/main/proto/benchmark.proto`, tương đương với `GET /work?durationMs=...` đang trả `{"durationMs":N}`:

| Thành phần | Yêu cầu |
|---|---|
| `java_package` | `com.benchmark.server.grpc.proto` |
| Service | `BenchmarkService` |
| Hàm | `Work`, nhận `WorkRequest`, trả `WorkResponse` |
| `WorkRequest` | một trường số nguyên `duration_ms` |
| `WorkResponse` | một trường số nguyên `duration_ms` |

Kiểm tra:

```bash
./scripts/build.sh
```

Code sinh ra nằm trong `out/build/generated-sources/protobuf/`. Mở `BenchmarkServiceGrpc.java` và tìm tên hàm `work`.
Không sửa code sinh ra: lần build sau nó bị tạo lại.

## 4. Câu hỏi để nghĩ (trả lời sau khi build được)

HTTP `/work` không có `durationMs` thì dùng 5 ms. Trong proto3, nếu client không gán `duration_ms` thì server đọc
được số mấy? Làm sao phân biệt "không gửi" với "gửi số 0"?

## 5. Bước sau

Viết service Java dùng lại `CpuWorkload`, rồi client gRPC để bắn tải và so với HTTP.
