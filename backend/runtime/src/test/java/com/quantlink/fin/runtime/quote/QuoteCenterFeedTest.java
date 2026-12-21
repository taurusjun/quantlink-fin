package com.quantlink.fin.runtime.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuoteCenterFeedTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LOGIN_OK =
        "{\"Code\":0,\"Msg\":\"login success\",\"MsgType\":524290,\"UserName\":\"u\"}";
    private static final String SUB_OK = "{\"Code\":0,\"Msg\":\"sub success.\",\"MsgType\":524292}";
    private static final List<String> CHAIN = List.of("ag2702", "ag2702C11000");

    private final List<QuoteCenterMessageParser.Parsed> quotes = new CopyOnWriteArrayList<>();
    private final AtomicInteger snapshots = new AtomicInteger();

    private QuoteCenterFeed.Listener listener() {
        return new QuoteCenterFeed.Listener() {
            @Override
            public void onSnapshot() {
                snapshots.incrementAndGet();
            }

            @Override
            public void onQuote(QuoteCenterMessageParser.Parsed message) {
                quotes.add(message);
            }
        };
    }

    /** Pings every 100 ms and gives up on a ping after 400 ms, so liveness is quick to test. */
    private QuoteCenterFeed feed(FakeQuoteServer server, long snapshotWindowMs) {
        return new QuoteCenterFeed(server.url(), "youpei", "p@ss\"word", listener(),
            snapshotWindowMs, 100, 400);
    }

    /** Accepts a session: answers the login and the subscription. */
    private static FakeQuoteServer.Connection accept(FakeQuoteServer server) throws Exception {
        FakeQuoteServer.Connection connection = server.awaitConnection();
        assertEquals(QuoteCenterFeed.LOGIN_REQ, JSON.readTree(connection.awaitText()).get("MsgType").asInt());
        connection.sendText(LOGIN_OK);
        assertEquals(QuoteCenterFeed.SUB_REQ, JSON.readTree(connection.awaitText()).get("MsgType").asInt());
        connection.sendText(SUB_OK);
        return connection;
    }

    private static void until(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(10);
        }
    }

    @Test
    void itLogsInSubscribesAndFlagsTheSubscriptionSnapshot() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            QuoteCenterFeed feed = feed(server, 3_000);
            feed.start(CHAIN);
            FakeQuoteServer.Connection connection = server.awaitConnection();
            JsonNode login = JSON.readTree(connection.awaitText());
            assertEquals("youpei", login.get("UserName").asText());
            assertEquals("p@ss\"word", login.get("Pwd").asText());
            connection.sendText(LOGIN_OK);
            JsonNode subscribe = JSON.readTree(connection.awaitText());
            assertEquals(QuoteCenterFeed.SUB_REQ, subscribe.get("MsgType").asInt());
            assertEquals("ag2702", subscribe.get("6").get(0).asText());
            assertEquals("ag2702C11000", subscribe.get("6").get(1).asText());
            connection.sendText(SUB_OK);

            connection.sendText(FakeQuoteServer.marketData("ag2702", 1));
            connection.sendText(FakeQuoteServer.marketData("ag2702C11000", 1));
            until(() -> quotes.size() == 2, "the snapshot burst");
            assertEquals(QuoteCenterFeed.State.UP, feed.state());
            assertEquals("", feed.lastError());
            assertEquals(1, snapshots.get());
            assertEquals(1, feed.sessions());
            // the burst is the service's cached state of every contract
            assertTrue(quotes.get(0).snapshot());
            assertTrue(quotes.get(1).snapshot());
            assertEquals("ag2702", quotes.get(0).instrumentId());
            assertEquals(1, quotes.get(0).quote().volume());

            connection.sendText(FakeQuoteServer.marketData("ag2702", 2));
            until(() -> quotes.size() == 3, "the first live push");
            assertFalse(quotes.get(2).snapshot());
            assertEquals(2, quotes.get(2).quote().volume());
            feed.close();
        }
    }

    @Test
    void aLoginRefusalIsNotRetried() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            QuoteCenterFeed feed = feed(server, 3_000);
            feed.start(CHAIN);
            FakeQuoteServer.Connection connection = server.awaitConnection();
            connection.awaitText();
            connection.sendText("{\"Code\":1,\"Msg\":\"bad account\",\"MsgType\":524290}");
            until(() -> feed.state() == QuoteCenterFeed.State.REFUSED, "the refusal");
            assertEquals("login refused: bad account", feed.lastError());
            // longer than the reconnect delay: a wrong password must not be sent again
            Thread.sleep(2_600);
            assertEquals(1, server.connections.size());
            assertEquals(0, snapshots.get());
            feed.close();
        }
    }

    @Test
    void aDroppedConnectionIsReconnectedAndResubscribed() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            QuoteCenterFeed feed = feed(server, 3_000);
            feed.start(CHAIN);
            FakeQuoteServer.Connection first = accept(server);
            first.sendText(FakeQuoteServer.marketData("ag2702", 1));
            until(() -> quotes.size() == 1, "the first burst");
            first.close();

            FakeQuoteServer.Connection second = accept(server);
            second.sendText(FakeQuoteServer.marketData("ag2702", 2));
            until(() -> quotes.size() == 2, "the session after the reconnect");
            assertEquals(2, feed.sessions());
            assertEquals(2, snapshots.get());
            assertTrue(quotes.get(1).snapshot());
            assertEquals(QuoteCenterFeed.State.UP, feed.state());
            assertEquals(2, server.connections.size());
            feed.close();
        }
    }

    @Test
    void aServiceThatStopsAnsweringPingsIsReconnected() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            server.answerPings = false;
            QuoteCenterFeed feed = feed(server, 3_000);
            feed.start(CHAIN);
            accept(server);
            until(() -> server.connections.size() == 2, "the reconnect");
            accept(server);
            until(() -> feed.sessions() == 2, "the second session");
            feed.close();
        }
    }

    @Test
    void anAnsweredPingKeepsTheSession() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            QuoteCenterFeed feed = feed(server, 3_000);
            feed.start(CHAIN);
            accept(server);
            // one ping has been sent and its timeout has been checked by now
            Thread.sleep(2_300);
            assertEquals(1, server.connections.size());
            assertEquals(QuoteCenterFeed.State.UP, feed.state());
            assertEquals(1, feed.sessions());
            feed.close();
        }
    }

    @Test
    void theSnapshotWindowClosesWhenAContractNeverArrives() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            QuoteCenterFeed feed = feed(server, 300);
            feed.start(CHAIN);
            FakeQuoteServer.Connection connection = accept(server);
            connection.sendText(FakeQuoteServer.marketData("ag2702", 1));
            until(() -> quotes.size() == 1, "the one cached state");
            assertTrue(quotes.get(0).snapshot());
            Thread.sleep(700);
            connection.sendText(FakeQuoteServer.marketData("ag2702C11000", 1));
            until(() -> quotes.size() == 2, "the late message");
            // after the window every message is a change, whichever contract it is for
            assertFalse(quotes.get(1).snapshot());
            feed.close();
        }
    }

    @Test
    void closingLogsOut() throws Exception {
        try (FakeQuoteServer server = new FakeQuoteServer()) {
            QuoteCenterFeed feed = feed(server, 3_000);
            feed.start(CHAIN);
            FakeQuoteServer.Connection connection = accept(server);
            feed.close();
            JsonNode logout = JSON.readTree(connection.awaitText());
            assertEquals(QuoteCenterFeed.LOGOUT_REQ, logout.get("MsgType").asInt());
            until(() -> feed.state() == QuoteCenterFeed.State.DOWN, "the shutdown");
            assertNotEquals(QuoteCenterFeed.State.REFUSED, feed.state());
        }
    }
}
