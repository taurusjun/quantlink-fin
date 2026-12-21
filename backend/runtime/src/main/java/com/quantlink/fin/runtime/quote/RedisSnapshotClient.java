package com.quantlink.fin.runtime.quote;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Smallest Redis client that can read the first-screen snapshot: one connection,
 * {@code MGET} on a list of keys, RESP2 replies only.
 *
 * <p>The panel reads the snapshot once at start, so a full client library is
 * not worth a dependency. Values are returned as raw JSON text; parsing is the
 * caller's job.</p>
 */
public final class RedisSnapshotClient implements AutoCloseable {
    /** Result of one {@link #mget}: the values in key order, null for a missing key. */
    public record Snapshot(List<String> values, long millis) { }

    private final String host;
    private final int port;
    private final int timeoutMillis;
    private Socket socket;
    private InputStream in;
    private OutputStream out;

    public RedisSnapshotClient(String host, int port, int timeoutMillis) {
        this.host = host;
        this.port = port;
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * Reads every key in one round trip. The connection is opened on first use.
     * The client is safe to share: every command holds the connection until its
     * reply has been read, so two callers cannot interleave on one socket.
     */
    public Snapshot mget(List<String> keys) throws IOException {
        if (keys.isEmpty()) return new Snapshot(List.of(), 0);
        long started = System.nanoTime();
        synchronized (this) {
            connect();
            out.write(command("MGET", keys));
            out.flush();
            List<String> values = new ArrayList<>(keys.size());
            Object reply = readReply();
            if (!(reply instanceof List<?> list) || list.size() != keys.size()) {
                throw new IOException("unexpected MGET reply: " + reply.getClass().getSimpleName());
            }
            for (Object item : list) {
                values.add(item == null ? null : (String) item);
            }
            return new Snapshot(Collections.unmodifiableList(values),
                (System.nanoTime() - started) / 1_000_000);
        }
    }

    /**
     * All keys matching a glob pattern, read with {@code SCAN} so a large
     * database is walked in slices rather than copied in one reply.
     */
    public List<String> keys(String pattern) throws IOException {
        synchronized (this) {
            connect();
            List<String> found = new ArrayList<>();
            String cursor = "0";
            do {
                out.write(command("SCAN", List.of(cursor, "MATCH", pattern, "COUNT", "1000")));
                out.flush();
                Object reply = readReply();
                if (!(reply instanceof List<?> pair) || pair.size() != 2) {
                    throw new IOException("unexpected SCAN reply");
                }
                cursor = String.valueOf(pair.get(0));
                if (!(pair.get(1) instanceof List<?> batch)) {
                    throw new IOException("unexpected SCAN batch");
                }
                for (Object key : batch) {
                    if (key instanceof String text) found.add(text);
                }
            } while (!"0".equals(cursor));
            return found;
        }
    }

    private void connect() throws IOException {
        if (socket != null && socket.isConnected() && !socket.isClosed()) return;
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), timeoutMillis);
        socket.setSoTimeout(timeoutMillis);
        socket.setTcpNoDelay(true);
        in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
        out = new BufferedOutputStream(socket.getOutputStream(), 1 << 16);
    }

    private static byte[] command(String name, List<String> args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + args.size() * 32);
        writeLine(bytes, "*" + (args.size() + 1));
        writeLine(bytes, "$" + name.length());
        writeLine(bytes, name);
        for (String arg : args) {
            byte[] raw = arg.getBytes(StandardCharsets.UTF_8);
            writeLine(bytes, "$" + raw.length);
            bytes.writeBytes(raw);
            writeLine(bytes, "");
        }
        return bytes.toByteArray();
    }

    private static void writeLine(ByteArrayOutputStream bytes, String line) {
        bytes.writeBytes(line.getBytes(StandardCharsets.US_ASCII));
        bytes.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
    }

    /** Reads one RESP2 reply: status, error (thrown), integer, bulk string or array. */
    private Object readReply() throws IOException {
        String line = readLine();
        char kind = line.isEmpty() ? '?' : line.charAt(0);
        String body = line.substring(1);
        switch (kind) {
            case '+': return body;
            case '-': throw new IOException("redis error: " + body);
            case ':': return Long.parseLong(body);
            case '$': {
                int length = Integer.parseInt(body);
                if (length < 0) return null;
                byte[] raw = new byte[length];
                in.readNBytes(raw, 0, length);
                readLine();
                return new String(raw, StandardCharsets.UTF_8);
            }
            case '*': {
                int length = Integer.parseInt(body);
                if (length < 0) return null;
                List<Object> items = new ArrayList<>(length);
                for (int i = 0; i < length; i++) {
                    items.add(readReply());
                }
                return items;
            }
            default: throw new IOException("unexpected redis reply: " + line);
        }
    }

    private String readLine() throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(64);
        int previous = -1;
        int b;
        while ((b = in.read()) != -1) {
            if (previous == '\r' && b == '\n') {
                byte[] raw = line.toByteArray();
                return new String(raw, 0, raw.length - 1, StandardCharsets.UTF_8);
            }
            line.write(b);
            previous = b;
        }
        throw new IOException("redis connection closed");
    }

    @Override
    public synchronized void close() {
        try {
            if (out != null) {
                out.write("*1\r\n$4\r\nQUIT\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
        } catch (IOException ignored) {
            // the connection is being dropped anyway
        }
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
            // nothing left to close
        }
        socket = null;
    }
}
