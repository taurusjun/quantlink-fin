package com.quantlink.fin.control.market;

import com.quantlink.logging.QuantLinkLog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fail-closed startup check for venue stream allocation. ORS rows are the
 * single source of truth; two writers on the same (channel, stream) would
 * silently cross-attribute venue data.
 */
@Component
public class VenueStreamGuard {
    private static final Logger log = LoggerFactory.getLogger(VenueStreamGuard.class);
    private static final String[] STREAM_COLUMNS = {
        "md_stream", "order_stream", "cancel_stream", "update_stream",
        "trade_stream", "position_stream", "account_stream", "session_stream",
        "order_snapshot_stream", "trade_snapshot_stream"
    };

    private final JdbcTemplate jdbc;
    private volatile boolean checked;

    public VenueStreamGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        validate();
    }

    public synchronized void validate() {
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT ors_id, md_channel, order_channel, cancel_channel, update_channel, "
                + "trade_channel, position_channel, " + String.join(", ", STREAM_COLUMNS)
                + " FROM ors_instances WHERE status IN ('RUNNING','STARTING')");
        Map<String, String> writers = new HashMap<>();
        for (Map<String, Object> row : rows) {
            String ors = String.valueOf(row.get("ors_id"));
            for (String column : STREAM_COLUMNS) {
                Object value = row.get(column);
                if (!(value instanceof Number number) || number.intValue() <= 0) continue;
                String role = column.substring(0, column.length() - "_stream".length());
                String channelColumn = switch (role) {
                    case "md" -> "md_channel";
                    case "order" -> "order_channel";
                    case "cancel" -> "cancel_channel";
                    case "update" -> "update_channel";
                    case "trade" -> "trade_channel";
                    case "position" -> "position_channel";
                    case "account", "order_snapshot", "trade_snapshot" -> "account_channel";
                    default -> null;
                };
                String channel = channelColumn == null ? "aeron:ipc"
                    : String.valueOf(row.getOrDefault(channelColumn, "aeron:ipc"));
                String key = role + "|" + channel + "|" + number.intValue();
                String previous = writers.putIfAbsent(key, ors);
                if (previous != null && !previous.equals(ors)) {
                    throw new IllegalStateException("venue writer conflict " + key
                        + ": " + previous + " and " + ors);
                }
            }
        }
        checked = true;
        log.info("[venue-streams] validated running ORS writers={}", rows.size(), QuantLinkLog.event("fin.control.market_data.venue_stream_guard"));
    }

    public boolean checked() {
        return checked;
    }
}
