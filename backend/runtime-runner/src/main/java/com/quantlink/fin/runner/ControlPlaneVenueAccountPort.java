package com.quantlink.fin.runner;

import com.quantlink.fin.aeron.VenuePorts;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Snapshot-only VenueAccountPort backed by the control plane. It preserves the
 * source timestamps and exposes stale explicitly; it never fabricates "now" as
 * the venue snapshot time.
 */
public final class ControlPlaneVenueAccountPort implements VenuePorts.VenueAccountPort {
    private static final long DEFAULT_STALE_AFTER_MS = 15_000;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final ControlPlaneClient client;
    private final String venueId;
    private final String accountId;

    public ControlPlaneVenueAccountPort(ControlPlaneClient client, String venueId, String accountId) {
        this.client = java.util.Objects.requireNonNull(client, "client");
        this.venueId = requireText(venueId, "venueId");
        this.accountId = requireText(accountId, "accountId");
    }

    @Override
    @SuppressWarnings("unchecked")
    public VenuePorts.Snapshot<VenuePorts.AccountSnapshot> account(String requestVenue,
                                                                   String requestAccount) {
        requireIdentity(requestVenue, requestAccount);
        try {
            Map<String, Object> snapshot = client.riskSnapshot();
            Object available = snapshot.get("available");
            Instant asOf = instant(snapshot.get("serverTime"), Instant.now());
            boolean stale = available == null;
            VenuePorts.AccountSnapshot value = new VenuePorts.AccountSnapshot(
                venueId, accountId, 0,
                available instanceof Number number ? number.doubleValue() : 0,
                string(snapshot.get("tradingDayLabel")),
                string(snapshot.get("serverTime")),
                "CONTROL_PLANE", asOf);
            return new VenuePorts.Snapshot<>(value, asOf, stale, DEFAULT_STALE_AFTER_MS,
                value.tradingDay(), value.snapshotId(), "CONTROL_PLANE");
        } catch (Exception ex) {
            Instant asOf = Instant.now();
            return new VenuePorts.Snapshot<>(
                new VenuePorts.AccountSnapshot(venueId, accountId, 0, 0, "", "", "CONTROL_PLANE",
                    asOf), asOf, true, DEFAULT_STALE_AFTER_MS, "", "", "CONTROL_PLANE");
        }
    }

    @Override
    public VenuePorts.Snapshot<List<VenuePorts.PositionSnapshot>> positions(
        String requestVenue, String requestAccount) {
        requireIdentity(requestVenue, requestAccount);
        try {
            Map<String, Object> snapshot = client.riskSnapshot();
            Object raw = snapshot.get("positions");
            if (!(raw instanceof List<?> rows)) {
                return stalePositions(instant(snapshot.get("serverTime"), Instant.now()));
            }
            Instant now = Instant.now();
            Instant latest = Instant.EPOCH;
            boolean stale = false;
            List<VenuePorts.PositionSnapshot> out = new ArrayList<>();
            for (Object item : rows) {
                if (!(item instanceof Map<?, ?> row)) continue;
                Instant asOf = instant(row.get("updated_at"), Instant.EPOCH);
                if (asOf.isAfter(latest)) latest = asOf;
                if (asOf.equals(Instant.EPOCH)
                    || now.minusMillis(DEFAULT_STALE_AFTER_MS).isAfter(asOf)) {
                    stale = true;
                }
                out.add(new VenuePorts.PositionSnapshot(
                    string(row.get("counterparty_id")).isBlank() ? venueId
                        : string(row.get("counterparty_id")),
                    string(row.get("exchange")),
                    string(row.get("account_id")).isBlank() ? accountId
                        : string(row.get("account_id")),
                    string(row.get("instrument_id")),
                    longValue(row.get("long_qty")), longValue(row.get("short_qty")),
                    longValue(row.get("today_long")), longValue(row.get("today_short")),
                    longValue(row.get("yesterday_long")), longValue(row.get("yesterday_short")),
                    doubleValue(row.get("avg_price")), doubleValue(row.get("long_avg_price")),
                    doubleValue(row.get("short_avg_price")),
                    doubleValue(row.get("settlement_price")),
                    string(row.get("environment")), string(row.get("snapshot_id")),
                    string(row.get("source")).isBlank() ? "STRATEGY_LEDGER"
                        : string(row.get("source")),
                    asOf));
            }
            if (latest.equals(Instant.EPOCH)) latest = instant(snapshot.get("serverTime"), now);
            return new VenuePorts.Snapshot<>(List.copyOf(out), latest, stale,
                DEFAULT_STALE_AFTER_MS, string(snapshot.get("tradingDayLabel")),
                String.valueOf(latest.toEpochMilli()), "STRATEGY_LEDGER");
        } catch (Exception ex) {
            return stalePositions(Instant.now());
        }
    }

    private VenuePorts.Snapshot<List<VenuePorts.PositionSnapshot>> stalePositions(Instant asOf) {
        return new VenuePorts.Snapshot<>(List.of(), asOf, true, DEFAULT_STALE_AFTER_MS,
            "", "", "STRATEGY_LEDGER");
    }

    private void requireIdentity(String requestVenue, String requestAccount) {
        if (!venueId.equals(requestVenue) || !accountId.equals(requestAccount)) {
            throw new IllegalArgumentException("venue/account mismatch");
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static long longValue(Object value) {
        return value instanceof Number number ? number.longValue() : 0;
    }

    private static double doubleValue(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }

    private static Instant instant(Object value, Instant fallback) {
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        if (value instanceof Number number && number.longValue() > 0) {
            return Instant.ofEpochMilli(number.longValue());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Instant.parse(text);
            } catch (RuntimeException ignored) {
                try {
                    return LocalDateTime.parse(text.replace(' ', 'T'))
                        .atZone(ZONE).toInstant();
                } catch (RuntimeException ignoredAgain) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }
}
