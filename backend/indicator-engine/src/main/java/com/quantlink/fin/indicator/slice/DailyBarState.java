package com.quantlink.fin.indicator.slice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** 1d daily-bar state; barCut is separate from the stream cursor. */
public final class DailyBarState implements IndicatorState {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final DailyBar bar;
    private int samples;
    private int lastSessionId = -1;
    private long lastSeq = -1;

    public DailyBarState(TradingCalendar calendar) {
        this.bar = new DailyBar(calendar);
    }

    @Override
    public void onEvent(MarketEvent event) {
        LocalDateTime time = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(event.eventTimeMillis()), SHANGHAI);
        DailyBar.Snapshot snapshot = bar.onTick(time, event.close());
        if (snapshot != null) {
            samples++;
            lastSessionId = event.sessionId();
            lastSeq = event.seq();
        }
    }

    @Override
    public boolean initialized() {
        return bar.snapshot() != null;
    }

    @Override
    public int samples() {
        return samples;
    }

    @Override
    public double value() {
        DailyBar.Snapshot snapshot = bar.snapshot();
        return snapshot == null ? 0 : snapshot.close();
    }

    @Override
    public long lastSeq() {
        return lastSeq;
    }

    @Override
    public int lastSessionId() {
        return lastSessionId;
    }

    @Override
    public String stateType() {
        return "DAILY_BAR";
    }

    @Override
    public String snapshotJson() {
        try {
            DailyBar.Snapshot snapshot = bar.snapshot();
            var node = MAPPER.createObjectNode();
            node.put("samples", samples);
            node.put("lastSessionId", lastSessionId);
            node.put("lastSeq", lastSeq);
            if (snapshot != null) {
                node.put("tradingDay", snapshot.tradingDay().toString());
                node.put("open", snapshot.open());
                node.put("high", snapshot.high());
                node.put("low", snapshot.low());
                node.put("close", snapshot.close());
                node.put("closed", snapshot.closed());
                node.put("lastEventTime", snapshot.lastEventTime() == null
                    ? null : snapshot.lastEventTime().toString());
            }
            return MAPPER.writeValueAsString(node);
        } catch (Exception ex) {
            throw new IllegalStateException("daily snapshot failed", ex);
        }
    }

    public static DailyBarState restoreJson(String json) {
        try {
            JsonNode node = MAPPER.readTree(json);
            DailyBarState state = new DailyBarState(new TradingCalendar(java.util.Set.of()));
            state.samples = node.path("samples").asInt();
            state.lastSessionId = node.path("lastSessionId").asInt(-1);
            state.lastSeq = node.path("lastSeq").asLong(-1);
            if (node.hasNonNull("tradingDay")) {
                state.bar.restore(
                    java.time.LocalDate.parse(node.path("tradingDay").asText()),
                    node.path("open").asDouble(), node.path("high").asDouble(),
                    node.path("low").asDouble(), node.path("close").asDouble(),
                    node.path("closed").asBoolean(),
                    node.hasNonNull("lastEventTime")
                        ? LocalDateTime.parse(node.path("lastEventTime").asText()) : null);
            }
            return state;
        } catch (Exception ex) {
            throw new IllegalStateException("daily restore failed", ex);
        }
    }
}
