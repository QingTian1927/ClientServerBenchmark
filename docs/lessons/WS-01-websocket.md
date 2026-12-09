# WS-01: WebSocket tự viết, bản tối thiểu

## 1. Ý tưởng

HTTP: khách hỏi thì quán mới trả lời. WebSocket: giữ máy điện thoại, bên nào cũng nói được bất cứ lúc nào. Đổi việc
hỏi lặp lại lấy kết nối phải giữ.

| Cách | Hoạt động |
|---|---|
| Polling | client hỏi đều đặn |
| Long polling | server giữ request tới khi có tin |
| SSE | một kết nối, chỉ server đẩy |
| WebSocket | một kết nối, hai chiều |
| gRPC streaming | nhiều tin trên một lời gọi HTTP/2 |

## 2. Bắt tay

```
Client: GET / HTTP/1.1
        Upgrade: websocket
        Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==

Server: HTTP/1.1 101 Switching Protocols
        Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=
```

`Accept` = Base64( SHA-1( key + GUID ) ). Nó chứng minh server thật sự hiểu WebSocket; **không** phải để bảo mật hay
xác thực người dùng.

## 3. Khung tin

```
byte 0: 0x80 (khung cuối) | opcode (1 = text, 8 = đóng)
byte 1: 0x80 nếu có mặt nạ | độ dài 0..125, hoặc 126 = "xem 2 byte sau", 127 = "xem 8 byte sau"
[2 hoặc 8 byte độ dài]
[4 byte mặt nạ, nếu có]
nội dung
```

Client **bắt buộc** gửi có mặt nạ, server gửi không mặt nạ. Bỏ mặt nạ: `byte thật = byte nhận ^ mặt_nạ[i % 4]`.

## 4. Việc của bạn (`WebSocketCodec`)

| Bước | Method | Test |
|---|---|---|
| A | `acceptKey` | `AcceptKeyTest` |
| B | `encodeText` | `EncodeTextTest` |
| C | `readFrame` | `ReadFrameTest` |

Gợi ý bước A: `MessageDigest.getInstance("SHA-1")`, `Base64.getEncoder()`.
Gợi ý bước C: `InputStream.read()` trả -1 khi hết; `DataInputStream.readFully` ném `EOFException` khi thiếu byte.
`byte` trong Java có dấu: dùng `& 0xFF` khi muốn số 0..255.

Xong cả ba thì `EchoWebSocketServerTest` xanh.

## 5. Điều cần để ý trong server

`EchoWebSocketServer` giữ **một thread cho mỗi kết nối**, kể cả khi kết nối im lặng. 10.000 khách là 10.000 thread.
Đây là lý do có mô hình event loop, chủ đề Vert.x tiếp theo.
