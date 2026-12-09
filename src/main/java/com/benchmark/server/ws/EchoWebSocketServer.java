package com.benchmark.server.ws;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server WebSocket tối thiểu: chào client ngay khi nối (server nói trước), rồi nhắc lại mọi tin nhận được.
 * Mỗi kết nối giữ riêng một thread suốt đời nó. Mặc định chỉ nghe trên 127.0.0.1 ({@code -Dws.bind} để đổi).
 *
 * Do mentor viết, dùng {@link WebSocketCodec} của bạn.
 */
public final class EchoWebSocketServer implements AutoCloseable {

    private static final int MAX_HEADER_BYTES = 8_192;

    private final ServerSocket serverSocket;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();

    public EchoWebSocketServer(int port) throws IOException {
        this(port, InetAddress.getLoopbackAddress(), 50);
    }

    /** Nghe trên địa chỉ khác (ví dụ 0.0.0.0 trong container) và hàng đợi chờ nhận lớn hơn khi có nhiều client nối cùng lúc. */
    public EchoWebSocketServer(int port, InetAddress bind, int backlog) throws IOException {
        serverSocket = new ServerSocket(port, backlog, bind);
        Thread acceptor = new Thread(this::acceptLoop, "ws-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    private void acceptLoop() {
        while (!serverSocket.isClosed()) {
            try {
                Socket socket = serverSocket.accept();
                open.add(socket);
                Thread connection = new Thread(() -> serve(socket), "ws-conn-" + socket.getPort());
                connection.setDaemon(true);
                connection.start();
            } catch (IOException e) {
                if (!serverSocket.isClosed()) {
                    System.err.println("accept lỗi: " + e);
                }
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            if (!handshake(in, out)) {
                return;
            }
            out.write(WebSocketCodec.encodeText("welcome"));
            while (true) {
                Frame frame = WebSocketCodec.readFrame(in);
                if (frame.opcode() == Frame.CLOSE) {
                    out.write(new byte[]{(byte) 0x88, 0});
                    return;
                }
                if (frame.opcode() == Frame.TEXT) {
                    String text = new String(frame.payload(), StandardCharsets.UTF_8);
                    out.write(WebSocketCodec.encodeText("echo: " + text));
                }
            }
        } catch (IOException e) {
            // Client ngắt kết nối: kết thúc thread này.
        } catch (RuntimeException e) {
            System.err.println("kết nối lỗi: " + e);
        } finally {
            open.remove(socket);
        }
    }

    /** Đọc request HTTP xin nâng cấp và trả 101. */
    private static boolean handshake(InputStream in, OutputStream out) throws IOException {
        Map<String, String> headers = readHeaders(in);
        String key = headers.get("sec-websocket-key");
        if (key == null || !"websocket".equalsIgnoreCase(headers.get("upgrade"))) {
            out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            return false;
        }
        String response = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + WebSocketCodec.acceptKey(key) + "\r\n\r\n";
        out.write(response.getBytes(StandardCharsets.US_ASCII));
        return true;
    }

    private static Map<String, String> readHeaders(InputStream in) throws IOException {
        StringBuilder head = new StringBuilder();
        while (head.indexOf("\r\n\r\n") < 0) {
            int b = in.read();
            if (b < 0 || head.length() >= MAX_HEADER_BYTES) {
                throw new IOException("header không hợp lệ");
            }
            head.append((char) b);
        }
        Map<String, String> headers = new HashMap<>();
        for (String line : head.toString().split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
            }
        }
        return headers;
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        for (Socket socket : open) {
            socket.close();
        }
    }

    /** EchoWebSocketServer [port], mặc định 8090. */
    public static void main(String[] args) throws IOException, InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8090;
        InetAddress bind = InetAddress.getByName(System.getProperty("ws.bind", "127.0.0.1"));
        EchoWebSocketServer server = new EchoWebSocketServer(port, bind, Integer.getInteger("ws.backlog", 50));
        System.out.println("WebSocket server: ws://127.0.0.1:" + server.port());
        Thread.currentThread().join();
    }
}
