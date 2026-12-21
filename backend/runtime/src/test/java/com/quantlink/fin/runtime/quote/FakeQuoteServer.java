package com.quantlink.fin.runtime.quote;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Minimal RFC 6455 server for tests: handshake, masked client frames, text
 * frames, ping/pong and close. Each connection queues the text frames the
 * client sends; a test takes them in order and answers as the quote center
 * would.
 */
final class FakeQuoteServer implements AutoCloseable {
    /** A frame the client sent. */
    record Frame(int opcode, String text) {
        static final int TEXT = 0x1;
        static final int CLOSE = 0x8;
    }

    final List<Connection> connections = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Connection> accepted = new LinkedBlockingQueue<>();
    /** False to simulate a service that stopped answering pings. */
    volatile boolean answerPings = true;

    private final ServerSocket server;

    FakeQuoteServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon(true).name("fake-quote-server").start(this::accept);
    }

    String url() {
        return "ws://127.0.0.1:" + server.getLocalPort() + "/";
    }

    /** Waits for the next client connection that was not handed out yet. */
    Connection awaitConnection() throws InterruptedException {
        Connection connection = accepted.poll(10, TimeUnit.SECONDS);
        if (connection == null) throw new AssertionError("no connection arrived");
        return connection;
    }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                Connection connection = new Connection(socket);
                connections.add(connection);
                accepted.offer(connection);
                connection.serve();
            } catch (IOException ex) {
                return;
            }
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Connection connection : connections) connection.close();
    }

    /** One accepted socket: the handshake, then the client's frames. */
    final class Connection implements AutoCloseable {
        private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;
        private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        private volatile boolean open = true;

        Connection(Socket socket) throws IOException {
            this.socket = socket;
            this.in = new BufferedInputStream(socket.getInputStream());
            this.out = new BufferedOutputStream(socket.getOutputStream());
        }

        /** The next text frame the client sends; fails when it does not come. */
        String awaitText() throws Exception {
            Frame frame = frames.poll(10, TimeUnit.SECONDS);
            if (frame == null) throw new AssertionError("no frame arrived");
            if (frame.opcode() != Frame.TEXT) throw new AssertionError("frame is not text: " + frame);
            return frame.text();
        }

        /** True when no further frame arrived within {@code millis}. */
        boolean silent(long millis) throws InterruptedException {
            return frames.poll(millis, TimeUnit.MILLISECONDS) == null;
        }

        void sendText(String text) throws IOException {
            byte[] payload = text.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(payload.length + 10);
            bytes.write(0x81);
            if (payload.length < 126) {
                bytes.write(payload.length);
            } else if (payload.length <= 0xFFFF) {
                bytes.write(126);
                bytes.write(payload.length >>> 8);
                bytes.write(payload.length);
            } else {
                bytes.write(127);
                for (int shift = 56; shift >= 0; shift -= 8) bytes.write(payload.length >>> shift);
            }
            bytes.writeBytes(payload);
            synchronized (out) {
                out.write(bytes.toByteArray());
                out.flush();
            }
        }

        private void serve() {
            try {
                handshake();
                while (open) {
                    Frame frame = read();
                    if (frame == null) break;
                    switch (frame.opcode()) {
                        case 0x9 -> {
                            if (answerPings) write(0xA, new byte[0]);
                        }
                        case Frame.CLOSE -> {
                            open = false;
                            write(0x8, new byte[0]);
                            socket.close();
                        }
                        default -> frames.offer(frame);
                    }
                }
            } catch (Exception ex) {
                open = false;
            }
        }

        private void handshake() throws Exception {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int[] tail = {-1, -1, -1, -1};
            while (!(tail[0] == '\r' && tail[1] == '\n' && tail[2] == '\r' && tail[3] == '\n')) {
                int b = in.read();
                if (b == -1) throw new EOFException("client closed before the handshake");
                tail[0] = tail[1];
                tail[1] = tail[2];
                tail[2] = tail[3];
                tail[3] = b;
                bytes.write(b);
            }
            String key = null;
            for (String line : bytes.toString(StandardCharsets.US_ASCII).split("\r\n")) {
                if (line.regionMatches(true, 0, "Sec-WebSocket-Key:", 0, "Sec-WebSocket-Key:".length())) {
                    key = line.substring("Sec-WebSocket-Key:".length()).trim();
                }
            }
            if (key == null) throw new IOException("no Sec-WebSocket-Key");
            byte[] digest = java.security.MessageDigest.getInstance("SHA-1")
                .digest((key + GUID).getBytes(StandardCharsets.US_ASCII));
            String accept = java.util.Base64.getEncoder().encodeToString(digest);
            String response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n";
            synchronized (out) {
                out.write(response.getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        }

        /** One masked client frame, or null when the socket is closed. */
        private Frame read() throws IOException {
            int first = in.read();
            if (first == -1) return null;
            int opcode = first & 0x0F;
            int second = in.read();
            boolean masked = (second & 0x80) != 0;
            long length = second & 0x7F;
            if (length == 126) {
                length = in.read() << 8 | in.read();
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) length = length << 8 | in.read();
            }
            byte[] mask = new byte[4];
            if (masked) in.readNBytes(mask, 0, 4);
            byte[] payload = new byte[(int) length];
            in.readNBytes(payload, 0, (int) length);
            if (masked) {
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
            }
            return new Frame(opcode, new String(payload, StandardCharsets.UTF_8));
        }

        private void write(int opcode, byte[] payload) throws IOException {
            byte[] bytes = new byte[payload.length + 2];
            bytes[0] = (byte) (0x80 | opcode);
            bytes[1] = (byte) payload.length;
            System.arraycopy(payload, 0, bytes, 2, payload.length);
            synchronized (out) {
                out.write(bytes);
                out.flush();
            }
        }

        @Override
        public void close() throws IOException {
            open = false;
            socket.close();
        }
    }

    /** The market-data message the quote center sends for {@code contract}. */
    static String marketData(String contract, long volume) {
        return "{\"ActionDay\":20261208,\"AskPriceList\":[10951.0,0.0],\"AskVolumeList\":[6,0],"
            + "\"BidPriceList\":[10948.0,0.0],\"BidVolumeList\":[1,0],\"ContractCode\":\"" + contract + "\","
            + "\"ContractName\":\"" + contract + "\",\"LastPrice\":10950.0,\"MarketType\":6,"
            + "\"MsgType\":524424,\"Position\":290423,\"TimeStamp\":133200549386,"
            + "\"TradingDay\":20261208,\"UpperLimitPrice\":12992.0,\"LowerLimitPrice\":8661.0,"
            + "\"Volume\":" + volume + "}";
    }
}
