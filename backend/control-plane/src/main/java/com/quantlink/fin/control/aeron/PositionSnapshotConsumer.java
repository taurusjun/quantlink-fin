package com.quantlink.fin.control.aeron;

import com.quantlink.fin.aeron.AeronStreams;
import com.quantlink.fin.sbe.MessageHeaderDecoder;
import com.quantlink.fin.sbe.PositionSnapshotDecoder;
import io.aeron.Aeron;
import io.aeron.Subscription;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Receives CTP position snapshots and replaces the local position book for the
 * snapshot account. A zero-length instrumentId is the end-of-snapshot marker.
 */
@Component
public class PositionSnapshotConsumer {
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final String aeronDir;
    private record Row(String instrument, int longQty, int shortQty, int todayLong,
                       int todayShort, int yesterdayLong, int yesterdayShort, double avgPrice) {
    }

    private final Map<String, List<Row>> buffers = new HashMap<>();
    private Aeron aeron;
    private Subscription subscription;
    private Thread worker;
    private volatile boolean running;

    public PositionSnapshotConsumer(JdbcTemplate jdbc,
                                    @Value("${qf.aeron.enabled:false}") boolean enabled,
                                    @Value("${qf.aeron.dir:}") String aeronDir) {
        this.jdbc = jdbc;
        this.enabled = enabled;
        this.aeronDir = aeronDir;
    }

    @PostConstruct
    public void start() {
        if (!enabled) return;
        try {
            Aeron.Context context = new Aeron.Context();
            if (aeronDir != null && !aeronDir.isBlank()) context.aeronDirectoryName(aeronDir);
            aeron = Aeron.connect(context);
            subscription = aeron.addSubscription(AeronStreams.CHANNEL, AeronStreams.POSITION_SNAPSHOT);
            running = true;
            worker = new Thread(this::run, "qf-position-snapshots");
            worker.setDaemon(true);
            worker.start();
        } catch (Exception ex) {
            running = false;
        }
    }

    private void run() {
        while (running) {
            subscription.poll((buffer, offset, length, header) -> {
                try {
                    PositionSnapshotDecoder decoder = new PositionSnapshotDecoder()
                        .wrapAndApplyHeader(buffer, offset, new MessageHeaderDecoder());
                    String account = trim(decoder.accountId());
                    String instrument = trim(decoder.instrumentId());
                    if (instrument.isEmpty()) {
                        apply(account);
                    } else {
                        buffers.computeIfAbsent(account, ignored -> new ArrayList<>()).add(new Row(
                            instrument, decoder.longQty(), decoder.shortQty(),
                            decoder.todayLong(), decoder.todayShort(),
                            decoder.yesterdayLong(), decoder.yesterdayShort(), decoder.avgPrice()));
                    }
                } catch (RuntimeException ex) {
                    System.err.println("[position-snapshot] " + ex.getMessage());
                }
            }, 10);
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void apply(String account) {
        List<Row> rows = buffers.remove(account);
        if (rows == null) return;
        jdbc.update("""
            INSERT INTO position_history (account_id, ors_id, snapshot_json)
            SELECT ?, NULL, COALESCE(jsonb_agg(to_jsonb(p)), '[]'::jsonb)
            FROM positions p WHERE p.account_id = ?
            """, account, account);
        jdbc.update("DELETE FROM positions WHERE account_id = ?", account);
        for (Row row : rows) {
            jdbc.update("""
                INSERT INTO positions (account_id, instrument_id, long_qty, short_qty,
                                       today_long, today_short, yesterday_long, yesterday_short,
                                       avg_price, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (account_id, instrument_id) DO UPDATE SET
                    long_qty=EXCLUDED.long_qty, short_qty=EXCLUDED.short_qty,
                    today_long=EXCLUDED.today_long, today_short=EXCLUDED.today_short,
                    yesterday_long=EXCLUDED.yesterday_long,
                    yesterday_short=EXCLUDED.yesterday_short,
                    avg_price=EXCLUDED.avg_price, updated_at=now()
                """, account, row.instrument(), row.longQty(), row.shortQty(),
                row.todayLong(), row.todayShort(), row.yesterdayLong(), row.yesterdayShort(),
                row.avgPrice());
        }
    }

    private static String trim(String value) {
        int end = 0;
        while (end < value.length() && value.charAt(end) != 0) end++;
        return value.substring(0, end).trim();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (worker != null) worker.interrupt();
        if (subscription != null) subscription.close();
        if (aeron != null) aeron.close();
    }
}
