package com.quantlink.fin.runtime.quote;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedisSnapshotClientTest {
    /** Serves one RESP2 connection and records every command it receives. */
    private static final class FakeRedis implements AutoCloseable {
        private final ServerSocket server;
        private final BlockingQueue<Socket> sockets = new LinkedBlockingQueue<>();
        /** Raw bytes of each command, in arrival order. */
        final List<String> commands = new ArrayList<>();

        FakeRedis() throws IOException {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread.ofPlatform().daemon(true).name("fake-redis").start(this::serve);
        }

        int port() {
            return server.getLocalPort();
        }

        private void serve() {
            try {
                Socket socket = server.accept();
                sockets.add(socket);
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();
                while (true) {
                    String command = readCommand(in);
                    if (command == null) return;
                    synchronized (commands) {
                        commands.add(command);
                    }
                    if (command.startsWith("*1\r\n$4\r\nQUIT")) {
                        out.write("+OK\r\n".getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                        return;
                    }
                    synchronized (this) {
                        out.write(reply.getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    }
                }
            } catch (IOException ex) {
                // the client went away
            }
        }

        /** What the server answers to the next command that is not QUIT; set by the test. */
        volatile String reply = "";

        /**
         * Reads one RESP2 command, an array of bulk strings, and returns its
         * raw bytes; null when the client closed the connection.
         */
        private static String readCommand(InputStream in) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            String count = readLine(in, bytes);
            if (count == null) return null;
            int elements = Integer.parseInt(count.substring(1));
            for (int i = 0; i < elements; i++) {
                String header = readLine(in, bytes);
                int length = Integer.parseInt(header.substring(1));
                byte[] payload = new byte[length + 2];
                in.readNBytes(payload, 0, payload.length);
                bytes.writeBytes(payload);
            }
            return bytes.toString(StandardCharsets.UTF_8);
        }

        private static String readLine(InputStream in, ByteArrayOutputStream into) throws IOException {
            int b = in.read();
            if (b == -1) return null;
            ByteArrayOutputStream line = new ByteArrayOutputStream(32);
            while (b != '\n') {
                line.write(b);
                into.write(b);
                b = in.read();
                if (b == -1) throw new IOException("connection closed inside a command");
            }
            into.write(b);
            return line.toString(StandardCharsets.UTF_8).trim();
        }

        @Override
        public void close() throws IOException {
            server.close();
            for (Socket socket : sockets) socket.close();
        }
    }

    @Test
    void everyKeyIsReadInOneRoundTrip() throws Exception {
        try (FakeRedis redis = new FakeRedis()) {
            redis.reply = "*3\r\n$13\r\n{\"TradingDay\"\r\n$-1\r\n$3\r\nabc\r\n";
            RedisSnapshotClient client = new RedisSnapshotClient("127.0.0.1", redis.port(), 5_000);
            RedisSnapshotClient.Snapshot snapshot = client.mget(List.of("ag2702", "ag2702C11000", "au2702"));

            assertEquals(java.util.Arrays.asList("{\"TradingDay\"", null, "abc"), snapshot.values());
            assertTrue(snapshot.millis() >= 0);
            String command = redis.commands.get(0);
            assertEquals("*4\r\n$4\r\nMGET\r\n$6\r\nag2702\r\n$12\r\nag2702C11000\r\n$6\r\nau2702\r\n", command);

            // the second read reuses the connection
            redis.reply = "*1\r\n$3\r\nabc\r\n";
            assertEquals(List.of("abc"), client.mget(List.of("ag2702")).values());
            client.close();
            // close() writes QUIT and returns; the server thread reads it a moment
            // later, so the count is waited for rather than asserted at once
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (redis.commands.size() < 3 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(3, redis.commands.size());
            assertEquals("*2\r\n$4\r\nMGET\r\n$6\r\nag2702\r\n", redis.commands.get(1));
            assertEquals("*1\r\n$4\r\nQUIT\r\n", redis.commands.get(2));
        }
    }

    @Test
    void anEmptyKeyListIsNoRequest() throws Exception {
        try (FakeRedis redis = new FakeRedis()) {
            RedisSnapshotClient client = new RedisSnapshotClient("127.0.0.1", redis.port(), 5_000);
            assertTrue(client.mget(List.of()).values().isEmpty());
            assertTrue(redis.commands.isEmpty());
            client.close();
        }
    }

    @Test
    void anErrorReplyIsReportedNotParsed() throws Exception {
        try (FakeRedis redis = new FakeRedis()) {
            redis.reply = "-ERR unknown command\r\n";
            RedisSnapshotClient client = new RedisSnapshotClient("127.0.0.1", redis.port(), 5_000);
            IOException error = assertThrows(IOException.class, () -> client.mget(List.of("ag2702")));
            assertTrue(error.getMessage().contains("ERR unknown command"));
            client.close();
        }
    }

    @Test
    void aMissingKeyIsNull() throws Exception {
        try (FakeRedis redis = new FakeRedis()) {
            redis.reply = "*2\r\n$-1\r\n$-1\r\n";
            RedisSnapshotClient client = new RedisSnapshotClient("127.0.0.1", redis.port(), 5_000);
            List<String> values = client.mget(List.of("ag2702", "au2702")).values();
            assertNull(values.get(0));
            assertNull(values.get(1));
            client.close();
        }
    }
}
