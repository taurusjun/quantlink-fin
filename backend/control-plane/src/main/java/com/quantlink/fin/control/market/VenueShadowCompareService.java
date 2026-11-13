package com.quantlink.fin.control.market;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Read-only comparison between venue truth (positions, published by
 * PositionSnapshotV2) and the local execution ledger. It is intentionally not
 * on the order path; operators use it before switching a venue from shadow to
 * active execution.
 */
@Service
public class VenueShadowCompareService {
    private final JdbcTemplate jdbc;
    private final boolean enabled;

    public VenueShadowCompareService(JdbcTemplate jdbc,
                                     @Value("${qf.venue.shadow-compare.enabled:true}")
                                     boolean enabled) {
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    public Map<String, Object> compare() {
        if (!enabled) {
            return Map.of("enabled", false, "passed", true, "differences", List.of());
        }
        List<Map<String, Object>> differences = jdbc.queryForList("""
            SELECT COALESCE(p.account_id, l.account_id) AS account_id,
                   COALESCE(p.instrument_id, l.instrument_id) AS instrument_id,
                   p.long_qty AS venue_long, l.long_qty AS ledger_long,
                   p.short_qty AS venue_short, l.short_qty AS ledger_short
            FROM positions p
            FULL OUTER JOIN position_ledger l
              ON l.account_id = p.account_id AND l.instrument_id = p.instrument_id
            WHERE COALESCE(p.long_qty, 0) <> COALESCE(l.long_qty, 0)
               OR COALESCE(p.short_qty, 0) <> COALESCE(l.short_qty, 0)
            ORDER BY 1, 2
            """);
        return Map.of("enabled", true, "passed", differences.isEmpty(),
            "differences", differences);
    }
}
