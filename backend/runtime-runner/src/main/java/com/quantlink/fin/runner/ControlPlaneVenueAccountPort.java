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
 * Snapshot-only VenueAccountPort backed by the account/venue projection
 * (positions table), not the strategy-ledger projection. It is intended for
 * bootstrap/reconciliation and drain; it is never a hot-path source.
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
    public VenuePorts.Snapshot<VenuePorts.AccountSnapshot> account(String requestVenue,
                                                                   String requestAccount) {
        requireIdentity(requestVenue, requestAccount);
        try {
            Map<String, Object> response = client.accountSnapshot(accountId);
            Object accountValue = response.get("account");
            if (!(accountValue instanceof Map<?, ?> account)) {
                return staleAccount();
            }
            Instant asOf = instant(response.get("serverTime"), Instant.EPOCH);
            boolean stale = asOf.equals(Instant.EPOCH)
                || Instant.now().minusMillis(DEFAULT_STALE_AFTER_MS).isAfter(asOf);
            String tradingDay = tradingDay(response);
            VenuePorts.AccountSnapshot value = new VenuePorts.AccountSnapshot(
                venueId, accountId,
                doubleValue(account.get("balance")),
                doubleValue(account.get("available")),
                tradingDay,
                String.valueOf(asOf.toEpochMilli()),
                "ACCOUNT_POSITION", asOf);
            return new VenuePorts.Snapshot<>(value, asOf, stale, DEFAULT_STALE_AFTER_MS,
                tradingDay, value.snapshotId(), "ACCOUNT_POSITION");
        } catch (Exception ex) {
            return staleAccount();
        }
    }

    @Override
    public VenuePorts.Snapshot<List<VenuePorts.PositionSnapshot>> positions(
        String requestVenue, String requestAccount) {
        requireIdentity(requestVenue, requestAccount);
        try {
            Map<String, Object> response = client.accountSnapshot(accountId);
            Object raw = response.get("positions");
            if (!(raw instanceof List<?> rows)) {
                return stalePositions();
            }
            Instant asOf = instant(response.get("serverTime"), Instant.EPOCH);
            boolean stale = asOf.equals(Instant.EPOCH)
                || Instant.now().minusMillis(DEFAULT_STALE_AFTER_MS).isAfter(asOf);
            String tradingDay = tradingDay(response);
            List<VenuePorts.PositionSnapshot> out = new ArrayList<>();
            for (Object item : rows) {
                if (!(item instanceof Map<?, ?> row)) continue;
                Instant positionAsOf = instant(row.get("updated_at"), Instant.EPOCH);
                out.add(new VenuePorts.PositionSnapshot(
                    venueId,
                    string(row.get("exchange")),
                    string(row.get("account_id")).isBlank() ? accountId
                        : string(row.get("account_id")),
                    string(row.get("instrument_id")),
                    longValue(row.get("long_qty")), longValue(row.get("short_qty")),
                    longValue(row.get("today_long")), longValue(row.get("today_short")),
                    longValue(row.get("yesterday_long")),
                    longValue(row.get("yesterday_short")),
                    doubleValue(row.get("avg_price")),
                    doubleValue(row.get("long_avg_price")),
                    doubleValue(row.get("short_avg_price")),
                    0, "SHADOW", "", "ACCOUNT_POSITION", positionAsOf));
            }
            return new VenuePorts.Snapshot<>(List.copyOf(out), asOf, stale,
                DEFAULT_STALE_AFTER_MS, tradingDay,
                String.valueOf(asOf.toEpochMilli()), "ACCOUNT_POSITION");
        } catch (Exception ex) {
            return stalePositions();
        }
    }

    private VenuePorts.Snapshot<VenuePorts.AccountSnapshot> staleAccount() {
        Instant asOf = Instant.EPOCH;
        VenuePorts.AccountSnapshot value = new VenuePorts.AccountSnapshot(
            venueId, accountId, 0, 0, "", "", "ACCOUNT_POSITION", asOf);
        return new VenuePorts.Snapshot<>(value, asOf, true, DEFAULT_STALE_AFTER_MS,
            "", "", "ACCOUNT_POSITION");
    }

    private VenuePorts.Snapshot<List<VenuePorts.PositionSnapshot>> stalePositions() {
        return new VenuePorts.Snapshot<>(List.of(), Instant.EPOCH, true,
            DEFAULT_STALE_AFTER_MS, "", "", "ACCOUNT_POSITION");
    }

    private static String tradingDay(Map<String, Object> response) {
        Object pnl = response.get("accountPnl");
        if (pnl instanceof Map<?, ?> map && map.get("trading_day") != null) {
            return String.valueOf(map.get("trading_day"));
        }
        return "";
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
