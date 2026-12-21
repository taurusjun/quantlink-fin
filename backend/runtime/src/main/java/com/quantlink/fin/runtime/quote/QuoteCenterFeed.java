package com.quantlink.fin.runtime.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Subscription to the quote-center market-data service.
 *
 * <p>The service speaks JSON text frames over WebSocket: log in, subscribe a
 * list of contracts per market, then it pushes every change of those
 * contracts. Right after a subscription it sends its cached last state of
 * every subscribed contract, one message each and with no end marker. The
 * burst ends when every contract has been seen or shortly after; until then
 * messages are flagged as snapshot so the receiver can tell the cached states
 * apart from the changes that follow.</p>
 *
 * <p>This client keeps the session up on its own. The service does not answer
 * application-level heartbeats, so liveness is checked with WebSocket pings
 * (the vendor demo relies on the same mechanism). A dropped connection is
 * reconnected and re-subscribed with backoff; a refused login or subscription
 * is not retried, because repeating it cannot succeed.</p>
 */
public final class QuoteCenterFeed implements AutoCloseable {
    /** Where the session stands. */
    public enum State { CONNECTING, UP, DOWN, REFUSED }

    public static final int LOGIN_REQ = 0x00080001;
    public static final int LOGIN_RSP = 0x00080002;
    public static final int SUB_REQ = 0x00080003;
    public static final int SUB_RSP = 0x00080004;
    public static final int LOGOUT_REQ = 0x00080005;
    /** Market type code of the service for the Shanghai Futures Exchange. */
    public static final int SHFE = 6;

    private static final long RECONNECT_DELAY_MS = 2_000;
    private static final long MAX_RECONNECT_DELAY_MS = 30_000;
    private static final long SNAPSHOT_WINDOW_MS = 3_000;
    private static final long PING_INTERVAL_MS = 30_000;
    private static final long PONG_TIMEOUT_MS = 10_000;
    private static final long REPLY_TIMEOUT_MS = 10_000;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Receiver of the feed; every method is called from the feed's own thread. */
    public interface Listener {
        /** A subscription succeeded; the service is about to resend every contract's cached state. */
        void onSnapshot();

        /** A market-data message for a subscribed contract. */
        void onQuote(QuoteCenterMessageParser.Parsed message);
    }

    /** The service rejected a login or a subscription. */
    private static final class RefusedException extends IOException {
        RefusedException(String message) {
            super(message);
        }
    }

    private final URI uri;
    private final String user;
    private final String password;
    private final Listener listener;
    private final long snapshotWindowMs;
    private final long pingIntervalMs;
    private final long pongTimeoutMs;
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10)).build();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private volatile State state = State.CONNECTING;
    private volatile String lastError = "";
    private volatile int sessions;
    private WebSocket socket;
    private volatile Frames frames;
    private Thread worker;
    private List<String> contracts = List.of();

    public QuoteCenterFeed(String url, String user, String password, Listener listener) {
        this(url, user, password, listener, SNAPSHOT_WINDOW_MS, PING_INTERVAL_MS, PONG_TIMEOUT_MS);
    }

    QuoteCenterFeed(String url, String user, String password, Listener listener,
                    long snapshotWindowMs, long pingIntervalMs, long pongTimeoutMs) {
        this.uri = URI.create(url);
        this.user = user;
        this.password = password;
        this.listener = listener;
        this.snapshotWindowMs = snapshotWindowMs;
        this.pingIntervalMs = pingIntervalMs;
        this.pongTimeoutMs = pongTimeoutMs;
    }

    public State state() {
        return state;
    }

    /** Why the session last went down or was refused; never contains the password. */
    public String lastError() {
        return lastError;
    }

    /** Sessions established so far, the first one included. */
    public int sessions() {
        return sessions;
    }

    /** Opens the session in the background and keeps it up until {@link #close()}. */
    public synchronized void start(List<String> contractList) {
        contracts = List.copyOf(contractList);
        if (worker != null) return;
        worker = Thread.ofPlatform().name("qf-quote-feed").daemon(true).start(this::run);
    }

    private void run() {
        long delay = RECONNECT_DELAY_MS;
        while (running.get()) {
            try {
                // One queue per session, so a late close signal of a previous
                // socket cannot end the next one.
                BlockingQueue<String> inbox = new LinkedBlockingQueue<>();
                connectAndLogin(inbox);
                subscribe(inbox);
                sessions++;
                state = State.UP;
                lastError = "";
                listener.onSnapshot();
                readLoop(inbox);
            } catch (RefusedException ex) {
                lastError = ex.getMessage();
                closeSocket();
                if (running.get()) state = State.REFUSED;
                return;
            } catch (Exception ex) {
                lastError = describe(ex);
            }
            closeSocket();
            if (!running.get()) break;
            state = State.DOWN;
            sleep(delay);
            delay = Math.min(delay * 2, MAX_RECONNECT_DELAY_MS);
        }
        state = State.DOWN;
    }

    private void connectAndLogin(BlockingQueue<String> inbox) throws Exception {
        state = State.CONNECTING;
        Frames listenerFrames = new Frames(inbox);
        socket = http.newWebSocketBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .buildAsync(uri, listenerFrames).get(15, TimeUnit.SECONDS);
        frames = listenerFrames;
        send(frame(Map.of("MsgType", LOGIN_REQ, "UserName", user, "Pwd", password)));
        JsonNode reply = awaitReply(inbox);
        if (reply == null || reply.path("MsgType").asInt(-1) != LOGIN_RSP) {
            throw new IOException("no login reply");
        }
        if (reply.path("Code").asInt(-1) != 0) {
            // the service's own text says why; it never echoes the password
            throw new RefusedException("login refused: " + reply.path("Msg").asText(""));
        }
    }

    private void subscribe(BlockingQueue<String> inbox) throws Exception {
        send(frame(Map.of("MsgType", SUB_REQ, String.valueOf(SHFE), contracts)));
        JsonNode reply = awaitReply(inbox);
        if (reply == null || reply.path("MsgType").asInt(-1) != SUB_RSP) {
            throw new IOException("no subscribe reply");
        }
        if (reply.path("Code").asInt(-1) != 0) {
            throw new RefusedException("subscribe refused: " + reply.path("Msg").asText(""));
        }
    }

    /**
     * Hands every market-data message to the listener until the socket goes
     * away, the service stops answering pings, or the feed is closed.
     */
    private void readLoop(BlockingQueue<String> inbox) {
        long deadline = System.currentTimeMillis() + snapshotWindowMs;
        Set<String> awaited = new HashSet<>(contracts);
        long nextPing = System.currentTimeMillis() + pingIntervalMs;
        long pingSentAt = 0;                                    // 0 while no ping is outstanding
        while (running.get()) {
            String text;
            try {
                text = inbox.poll(1, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
            long now = System.currentTimeMillis();
            if (text != null && text.isEmpty()) return;          // the socket is gone
            if (pingSentAt == 0 && now >= nextPing) {
                pingSentAt = now;
                try {
                    socket.sendPing(ByteBuffer.wrap(new byte[]{'q', 'f'}));
                } catch (Exception ex) {
                    return;                                       // the socket is closed
                }
            }
            if (pingSentAt != 0 && frames.pongSince(pingSentAt)) {
                pingSentAt = 0;
                nextPing = now + pingIntervalMs;
            }
            if (pingSentAt != 0 && now - pingSentAt > pongTimeoutMs) return;   // half-open connection
            if (text == null) continue;
            QuoteCenterMessageParser.Parsed message = QuoteCenterMessageParser.parse(text);
            if (!message.isMarketData()) continue;
            boolean snapshot = !awaited.isEmpty() && now < deadline;
            if (snapshot) awaited.remove(message.instrumentId());
            listener.onQuote(snapshot ? message.inSnapshot() : message);
        }
    }

    /** Collects the text frames of one socket and notes its pongs; an empty text is queued when the socket is gone. */
    private static final class Frames implements WebSocket.Listener {
        private final BlockingQueue<String> inbox;
        private final StringBuilder buffer = new StringBuilder();
        private volatile long pongMs;

        Frames(BlockingQueue<String> inbox) {
            this.inbox = inbox;
        }

        /** True when a pong arrived at or after {@code millis}. */
        boolean pongSince(long millis) {
            return pongMs >= millis;
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket,
                                         CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                if (!inbox.offer(text)) {
                    inbox.poll();
                    inbox.offer(text);
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onPong(WebSocket webSocket, ByteBuffer message) {
            pongMs = System.currentTimeMillis();
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket,
                                           int statusCode, String reason) {
            inbox.offer("");
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            inbox.offer("");
        }
    }

    private JsonNode awaitReply(BlockingQueue<String> inbox) throws InterruptedException, IOException {
        String text = inbox.poll(REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        return text == null || text.isEmpty() ? null : JSON.readTree(text);
    }

    private void send(String json) throws IOException {
        WebSocket current = socket;
        if (current == null) throw new IOException("not connected");
        try {
            current.sendText(json, true).get(5, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IOException("send failed: " + ex.getClass().getSimpleName());
        }
    }

    private static String frame(Map<String, Object> body) throws IOException {
        return JSON.writeValueAsString(body);
    }

    /** The failure without the exception text: it can carry the full request, login frame included. */
    private static String describe(Exception ex) {
        return ex instanceof IOException ? ex.getMessage() : ex.getClass().getSimpleName();
    }

    private void closeSocket() {
        WebSocket current = socket;
        socket = null;
        if (current != null) {
            try {
                current.abort();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized void close() {
        running.set(false);
        WebSocket current = socket;
        socket = null;
        if (current != null) {
            try {
                current.sendText(frame(Map.of("MsgType", LOGOUT_REQ)), true)
                    .get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // the session is being dropped anyway
            }
            try {
                current.abort();
            } catch (Exception ignored) {
                // already closed
            }
        }
        Thread thread = worker;
        worker = null;
        if (thread != null) thread.interrupt();
        http.close();
    }
}
