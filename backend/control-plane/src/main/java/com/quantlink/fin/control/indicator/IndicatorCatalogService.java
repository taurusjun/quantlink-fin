package com.quantlink.fin.control.indicator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.quantlink.fin.control.market.MarketDataBroadcaster;
import org.springframework.dao.DataAccessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class IndicatorCatalogService {
    private static final ObjectMapper MAPPER = new ObjectMapper()
        .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private final JdbcTemplate jdbc;
    private final TokenEpochHwm hwm;
    private final MarketDataBroadcaster broadcaster;

    public IndicatorCatalogService(JdbcTemplate jdbc,
                                   @Value("${qf.indicator.hwm-file:/var/lib/quantlink-fin/indicator-token-epoch.hwm}")
                                   String hwmFile,
                                   MarketDataBroadcaster broadcaster) {
        this.jdbc = jdbc;
        this.hwm = new TokenEpochHwm(java.nio.file.Path.of(hwmFile));
        this.broadcaster = broadcaster;
    }

    public record CreateRequest(String counterpartyId, String exchange, String instrumentId,
                                String timeframe, int period, String displayName) {
    }

    public record CreateResult(String indicatorId, boolean created, long catalogVersion,
                               String catalogEpoch) {
    }

    public record AckRequest(String engineId, String counterpartyId, String requestId,
                             String targetType, Long deltaId, String snapshotId,
                             String catalogEpoch, long catalogVersion, String status,
                             String appliedChecksum, String operatorSetHash,
                             String errorCode, String errorDetail) {
    }

    public record LeaseRequest(String counterpartyId, String engineId, String agentId,
                               long ttlSeconds) {
    }

    public record Lease(String counterpartyId, String leaseId, String ownerEngineId,
                        long tokenEpoch, long fencingToken, String status,
                        Instant expiresAt) {
    }

    @Transactional
    public CreateResult create(CreateRequest request, String actor) {
        IndicatorCanonicalizer.Canonical canonical = IndicatorCanonicalizer.ema(
            request.counterpartyId(), request.exchange(), request.instrumentId(),
            request.timeframe(), request.period());
        Map<String, Object> existing = jdbc.query(
            "SELECT indicator_id FROM indicator WHERE spec_hash=?",
            rs -> rs.next() ? Map.of("indicator_id", rs.getString(1)) : null,
            canonical.specHash());
        if (existing != null) {
            Map<String, Object> state = requireState(request.counterpartyId());
            return new CreateResult((String) existing.get("indicator_id"), false,
                ((Number) state.get("catalog_version")).longValue(),
                String.valueOf(state.get("catalog_epoch")));
        }
        requireOperator();
        Map<String, Object> state = lockState(request.counterpartyId());
        long version = ((Number) state.get("catalog_version")).longValue() + 1;
        String epoch = String.valueOf(state.get("catalog_epoch"));
        String displayName = request.displayName() == null || request.displayName().isBlank()
            ? "EMA(" + request.period() + ") " + request.instrumentId() + " " + request.timeframe()
            : request.displayName().trim();
        String displayKey = "EMA(" + request.period() + ") " + request.instrumentId() + " "
            + request.timeframe() + "#" + canonical.indicatorId().substring(18);

        jdbc.update("""
            INSERT INTO indicator
              (indicator_id, counterparty_id, operator_code, operator_version, key_schema_version,
               inputs_json, params_json, timeframe, display_name, display_key, enabled,
               spec_canonical, spec_json, spec_hash, created_by)
            VALUES (?,?,?,?,1,?::jsonb,?::jsonb,?,?,?,true,?,?::jsonb,?,?)
            """, canonical.indicatorId(), request.counterpartyId(), "EMA", 1,
            json(Map.of("exchange", request.exchange(), "instrumentId", request.instrumentId())),
            json(Map.of("period", request.period())), request.timeframe(), displayName,
            displayKey, canonical.serialized(), canonical.serialized(), canonical.specHash(),
            actor == null ? "system" : actor);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "DELTA");
        payload.put("counterpartyId", request.counterpartyId());
        payload.put("catalogEpoch", epoch);
        payload.put("catalogVersion", version);
        payload.put("indicators", List.of(Map.of(
            "indicatorId", canonical.indicatorId(),
            "specCanonical", canonical.serialized(),
            "specHash", canonical.specHash(),
            "displayName", displayName,
            "enabled", true)));
        emitOutbox(request.counterpartyId(), epoch, version, payload);
        jdbc.update("""
            UPDATE indicator_catalog_state
            SET catalog_version=?, checksum=?, updated_at=now()
            WHERE counterparty_id=?
            """, version, sha(payload), request.counterpartyId());
        return new CreateResult(canonical.indicatorId(), true, version, epoch);
    }

    public List<Map<String, Object>> list(String counterpartyId) {
        return queryList("WHERE i.counterparty_id=? ORDER BY i.indicator_id", counterpartyId);
    }

    public List<Map<String, Object>> listAll() {
        return queryList("ORDER BY i.counterparty_id, i.indicator_id");
    }

    private List<Map<String, Object>> queryList(String suffix, Object... args) {
        return jdbc.queryForList("""
            SELECT i.indicator_id, i.indicator_id AS id, i.counterparty_id,
                   i.operator_code, i.operator_version, i.timeframe,
                   i.display_name, i.display_name AS name,
                   i.operator_code AS indicator_type,
                   COALESCE(i.inputs_json->>'instrumentId', i.counterparty_id) AS symbol,
                   i.enabled, i.retired_at, i.spec_hash, i.spec_json::text AS spec_json,
                   i.spec_json::text AS params_json,
                   '' AS unit, '' AS color, NULL::numeric AS warning_threshold,
                   NULL::numeric AS critical_threshold,
                   l.value, l.status, l.reason AS message,
                   l.event_as_of AS value_ts, i.created_at
            FROM indicator i
            LEFT JOIN indicator_latest l ON l.indicator_id=i.indicator_id
            """ + suffix, args);
    }

    public List<Map<String, Object>> engines() {
        return jdbc.queryForList("""
            SELECT engine_id, counterparty_id, agent_id, status, replay_stream_id,
                   replay_epoch, replay_session_id, last_heartbeat
            FROM indicator_engine ORDER BY counterparty_id
            """);
    }

    public List<Map<String, Object>> leases() {
        return jdbc.queryForList("""
            SELECT counterparty_id, lease_id, owner_engine_id, token_epoch, fencing_token,
                   status, expires_at, last_renew_at
            FROM indicator_lease ORDER BY counterparty_id
            """);
    }

    public List<Map<String, Object>> acknowledgements(int limit) {
        return jdbc.queryForList("""
            SELECT engine_id, counterparty_id, request_id, target_type, delta_id,
                   catalog_epoch, catalog_version, status, error_code, error_detail,
                   applied_at
            FROM indicator_catalog_ack ORDER BY id DESC LIMIT ?
            """, Math.max(1, Math.min(limit, 500)));
    }

    public Map<String, Object> get(String indicatorId) {
        List<Map<String, Object>> rows = queryList("WHERE i.indicator_id=?", indicatorId);
        if (rows.isEmpty()) throw new IllegalArgumentException("unknown indicator: " + indicatorId);
        return rows.get(0);
    }

    public List<Map<String, Object>> history(String indicatorId, int limit) {
        return jdbc.queryForList("""
            SELECT event_as_of AS ts, seq AS version, value, status, reason AS message
            FROM indicator_value_history
            WHERE indicator_id=?
            ORDER BY event_as_of DESC, seq DESC LIMIT ?
            """, indicatorId, Math.max(1, Math.min(limit, 1000)));
    }

    @Transactional
    public Map<String, Object> bind(String strategyId, String indicatorId, Long deploymentId) {
        Map<String, Object> indicator = jdbc.query("""
            SELECT counterparty_id FROM indicator WHERE indicator_id=?
            """, rs -> rs.next() ? Map.of("counterparty_id", rs.getString(1)) : null,
            indicatorId);
        if (indicator == null) throw new IllegalArgumentException("unknown indicator");
        Map<String, Object> strategy = jdbc.query("""
            SELECT bound_counterparty_id, bound_account_id FROM strategies WHERE id=?
            """, rs -> rs.next() ? Map.of(
                "counterparty", String.valueOf(rs.getString(1)),
                "account", String.valueOf(rs.getString(2))) : null, strategyId);
        if (strategy == null) throw new IllegalArgumentException("unknown strategy");
        String counterparty = String.valueOf(strategy.get("counterparty"));
        if (counterparty != null && !counterparty.isBlank() && !"null".equals(counterparty)
            && !counterparty.equals(indicator.get("counterparty_id"))) {
            throw new IllegalStateException("indicator counterparty does not match strategy");
        }
        jdbc.update("""
            INSERT INTO strategy_indicator_binding
              (strategy_id, indicator_id, deployment_id, created_by)
            VALUES (?,?,?, 'api')
            ON CONFLICT DO NOTHING
            """, strategyId, indicatorId, deploymentId);
        return Map.of("strategyId", strategyId, "indicatorId", indicatorId, "bound", true);
    }

    public List<Map<String, Object>> delta(String counterpartyId, long fromVersion) {
        return jdbc.queryForList("""
            SELECT id, catalog_version, event_type, payload_json::text AS payload_json,
                   payload_sha256, created_at
            FROM indicator_catalog_outbox
            WHERE counterparty_id=? AND catalog_version>? ORDER BY catalog_version
            """, counterpartyId, fromVersion);
    }

    @Transactional
    public Map<String, Object> setEnabled(String indicatorId, boolean enabled) {
        Map<String, Object> row = jdbc.query("""
            SELECT counterparty_id, enabled, retired_at FROM indicator WHERE indicator_id=?
            """, rs -> rs.next() ? Map.of(
                "counterparty_id", rs.getString(1),
                "enabled", rs.getBoolean(2),
                "retired_at", rs.getObject(3)) : null, indicatorId);
        if (row == null) throw new IllegalArgumentException("unknown indicator: " + indicatorId);
        if (row.get("retired_at") != null) throw new IllegalStateException("indicator is retired");
        jdbc.update("UPDATE indicator SET enabled=?, updated_at=now() WHERE indicator_id=?",
            enabled, indicatorId);
        emitSimpleEvent(indicatorId, String.valueOf(row.get("counterparty_id")),
            enabled ? "ENABLE" : "DISABLE", enabled);
        return Map.of("indicatorId", indicatorId, "enabled", enabled);
    }

    public Map<String, Object> rename(String indicatorId, String displayName) {
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName is required");
        }
        int changed = jdbc.update(
            "UPDATE indicator SET display_name=?, updated_at=now() WHERE indicator_id=?",
            displayName.trim(), indicatorId);
        if (changed == 0) throw new IllegalArgumentException("unknown indicator: " + indicatorId);
        return Map.of("indicatorId", indicatorId, "displayName", displayName.trim());
    }

    @Transactional
    public Map<String, Object> delete(String indicatorId) {
        Integer bindings = jdbc.queryForObject(
            "SELECT count(*) FROM strategy_indicator_binding WHERE indicator_id=?",
            Integer.class, indicatorId);
        if (bindings != null && bindings > 0) {
            throw new IllegalStateException("indicator is bound to a strategy");
        }
        Map<String, Object> row = jdbc.query("""
            SELECT counterparty_id FROM indicator WHERE indicator_id=?
            """, rs -> rs.next() ? Map.of("counterparty_id", rs.getString(1)) : null, indicatorId);
        if (row == null) throw new IllegalArgumentException("unknown indicator: " + indicatorId);
        jdbc.update("""
            UPDATE indicator SET enabled=false, retired_at=now(), updated_at=now()
            WHERE indicator_id=?
            """, indicatorId);
        emitSimpleEvent(indicatorId, String.valueOf(row.get("counterparty_id")), "DELETE", false);
        return Map.of("indicatorId", indicatorId, "retired", true);
    }

    @Transactional
    public Map<String, Object> acknowledge(AckRequest request) {
        if (request.engineId() == null || request.requestId() == null) {
            throw new IllegalArgumentException("engineId/requestId are required");
        }
        String status = request.status();
        if (status == null || !java.util.Set.of("APPLIED", "READY",
            "REJECTED_RETRYABLE", "REJECTED_FINAL").contains(status)) {
            throw new IllegalArgumentException("unsupported ACK status: " + status);
        }
        String errorCode = request.errorCode() == null ? "" : request.errorCode();
        String errorDetail = request.errorDetail() == null ? "" : request.errorDetail();
        // P1-7: an engine that applied a different operator set must never be
        // promoted to APPLIED. Keep the first rejection final.
        if ("APPLIED".equals(status) || "READY".equals(status)) {
            String expected = operatorSetHash();
            String reported = request.operatorSetHash() == null ? "" : request.operatorSetHash();
            if (!reported.isBlank() && !expected.equals(reported)) {
                status = "REJECTED_FINAL";
                errorCode = "OPERATOR_SET_MISMATCH";
                errorDetail = "reported=" + reported + " expected=" + expected;
            }
        }
        jdbc.update("""
            INSERT INTO indicator_catalog_ack
              (engine_id, counterparty_id, request_id, target_type, delta_id, snapshot_id,
               catalog_epoch, catalog_version, status, applied_checksum, operator_set_hash,
               error_code, error_detail, applied_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,CASE WHEN ? IN ('APPLIED','READY') THEN now() END)
            ON CONFLICT (engine_id, request_id) DO UPDATE SET
              status=EXCLUDED.status,
              applied_checksum=EXCLUDED.applied_checksum,
              operator_set_hash=EXCLUDED.operator_set_hash,
              error_code=EXCLUDED.error_code,
              error_detail=EXCLUDED.error_detail,
              applied_at=EXCLUDED.applied_at
            """, request.engineId(), request.counterpartyId(), request.requestId(),
            request.targetType() == null ? "DELTA" : request.targetType(),
            request.deltaId(), request.snapshotId(),
            request.catalogEpoch() == null ? "" : request.catalogEpoch(),
            request.catalogVersion(), status,
            request.appliedChecksum() == null ? "" : request.appliedChecksum(),
            request.operatorSetHash() == null ? "" : request.operatorSetHash(),
            errorCode, errorDetail, status);
        if (request.deltaId() != null && ("APPLIED".equals(status)
            || "READY".equals(status))) {
            jdbc.update("""
                UPDATE indicator_catalog_outbox SET status='APPLIED', applied_at=now()
                WHERE id=? AND status IN ('PENDING','PUBLISHED','FAILED')
                """, request.deltaId());
        } else if (request.deltaId() != null && "REJECTED_RETRYABLE".equals(status)) {
            jdbc.update("""
                UPDATE indicator_catalog_outbox
                SET status='PENDING', attempts=attempts+1
                WHERE id=? AND status IN ('PENDING','PUBLISHED','FAILED')
                """, request.deltaId());
        } else if (request.deltaId() != null && "REJECTED_FINAL".equals(status)) {
            jdbc.update("""
                UPDATE indicator_catalog_outbox SET status='FAILED'
                WHERE id=? AND status IN ('PENDING','PUBLISHED','FAILED')
                """, request.deltaId());
        }
        return Map.of("engineId", request.engineId(), "requestId", request.requestId(),
            "status", status, "errorCode", errorCode);
    }

    @Transactional
    public Lease acquireLease(LeaseRequest request) {
        if (request.ttlSeconds() <= 0) throw new IllegalArgumentException("ttlSeconds must be > 0");
        Map<String, Object> current = jdbc.query("""
            SELECT * FROM indicator_lease WHERE counterparty_id=? FOR UPDATE
            """, rs -> rs.next() ? Map.of(
                "lease_id", String.valueOf(rs.getString("lease_id")),
                "owner_engine_id", String.valueOf(rs.getString("owner_engine_id")),
                "token_epoch", rs.getLong("token_epoch"),
                "fencing_token", rs.getLong("fencing_token"),
                "status", rs.getString("status"),
                "expires_at", rs.getTimestamp("expires_at").toInstant()) : null,
            request.counterpartyId());
        if (current != null && "ACTIVE".equals(current.get("status"))
            && ((Instant) current.get("expires_at")).isAfter(Instant.now())
            && !request.engineId().equals(current.get("owner_engine_id"))) {
            throw new IllegalStateException("lease is held by " + current.get("owner_engine_id"));
        }
        long tokenEpoch = current == null || ((Number) current.get("token_epoch")).longValue() == 0
            ? next("indicator_token_epoch_seq")
            : ((Number) current.get("token_epoch")).longValue();
        long fencing = next("indicator_lease_token_seq");
        String leaseId = current == null ? UUID.randomUUID().toString()
            : String.valueOf(current.get("lease_id"));
        if (leaseId == null || leaseId.isBlank() || "null".equals(leaseId)) {
            leaseId = UUID.randomUUID().toString();
        }
        jdbc.update("""
            INSERT INTO indicator_lease
              (counterparty_id, lease_id, owner_agent_id, owner_engine_id, producer_epoch,
               token_epoch, fencing_token, status, expires_at, last_renew_at, updated_at)
            VALUES (?,?,?,?,?,?,?,'ACTIVE', now() + (? * interval '1 second'), now(), now())
            ON CONFLICT (counterparty_id) DO UPDATE SET
              lease_id=EXCLUDED.lease_id, owner_agent_id=EXCLUDED.owner_agent_id,
              owner_engine_id=EXCLUDED.owner_engine_id, producer_epoch=EXCLUDED.producer_epoch,
              token_epoch=EXCLUDED.token_epoch, fencing_token=EXCLUDED.fencing_token,
              status='ACTIVE', expires_at=EXCLUDED.expires_at,
              last_renew_at=now(), updated_at=now()
            """, request.counterpartyId(), leaseId, request.agentId(), request.engineId(),
            request.engineId() + ":" + tokenEpoch, tokenEpoch, fencing, request.ttlSeconds());
        return new Lease(request.counterpartyId(), leaseId, request.engineId(), tokenEpoch,
            fencing, "ACTIVE", Instant.now().plusSeconds(request.ttlSeconds()));
    }

    @Transactional
    public Lease renewLease(String counterpartyId, String engineId, long fencingToken,
                            long ttlSeconds) {
        Map<String, Object> row = jdbc.query("""
            SELECT token_epoch, lease_id FROM indicator_lease
            WHERE counterparty_id=? AND owner_engine_id=? AND fencing_token=? AND status='ACTIVE'
            FOR UPDATE
            """, rs -> rs.next() ? Map.of(
                "token_epoch", rs.getLong(1), "lease_id", rs.getString(2)) : null,
            counterpartyId, engineId, fencingToken);
        if (row == null) throw new IllegalStateException("lease is not current");
        jdbc.update("""
            UPDATE indicator_lease SET expires_at=now() + (? * interval '1 second'),
              last_renew_at=now(), updated_at=now() WHERE counterparty_id=?
            """, ttlSeconds, counterpartyId);
        return new Lease(counterpartyId, String.valueOf(row.get("lease_id")), engineId,
            ((Number) row.get("token_epoch")).longValue(), fencingToken, "ACTIVE",
            Instant.now().plusSeconds(ttlSeconds));
    }

    @Transactional
    public Map<String, Object> releaseLease(String counterpartyId, String engineId,
                                            long fencingToken) {
        int changed = jdbc.update("""
            UPDATE indicator_lease SET status='EXPIRED', updated_at=now()
            WHERE counterparty_id=? AND owner_engine_id=? AND fencing_token=? AND status='ACTIVE'
            """, counterpartyId, engineId, fencingToken);
        if (changed == 0) throw new IllegalStateException("lease is not current");
        return Map.of("counterpartyId", counterpartyId, "released", true);
    }

    @Transactional
    public Map<String, Object> publishValue(String engineId, String counterpartyId,
                                            String indicatorId, double value,
                                            long eventAsOfMillis, long seq,
                                            long tokenEpoch, long fencingToken,
                                            String status) {
        Map<String, Object> row = jdbc.query("""
            SELECT counterparty_id FROM indicator WHERE indicator_id=?
            """, rs -> rs.next() ? Map.of("counterparty_id", rs.getString(1)) : null,
            indicatorId);
        if (row == null || !counterpartyId.equals(row.get("counterparty_id"))) {
            throw new IllegalArgumentException("indicator/counterparty mismatch");
        }
        Map<String, Object> state = requireState(counterpartyId);
        requireActiveLease(counterpartyId, tokenEpoch, fencingToken);
        String effectiveStatus = status == null || status.isBlank() ? "OK" : status;
        int changed = jdbc.update("""
            INSERT INTO indicator_latest
              (indicator_id, value, status, source, event_as_of, seq, producer_id,
               token_epoch, fencing_token, catalog_epoch, catalog_version)
            VALUES (?,?,?, 'PRODUCER', to_timestamp(? / 1000.0), ?, ?, ?, ?, ?, ?)
            ON CONFLICT (indicator_id) DO UPDATE SET
              value=EXCLUDED.value, status=EXCLUDED.status, source='PRODUCER',
              event_as_of=EXCLUDED.event_as_of,
              -- seq is a producer-local counter and resets on engine restart.
              -- The stored watermark must stay globally monotonic.
              seq=GREATEST(indicator_latest.seq + 1, EXCLUDED.seq),
              producer_id=EXCLUDED.producer_id, token_epoch=EXCLUDED.token_epoch,
              fencing_token=EXCLUDED.fencing_token,
              catalog_epoch=EXCLUDED.catalog_epoch,
              catalog_version=EXCLUDED.catalog_version, updated_at=now()
            WHERE indicator_latest.event_as_of IS NULL
               OR EXCLUDED.event_as_of > indicator_latest.event_as_of
               OR (EXCLUDED.event_as_of = indicator_latest.event_as_of
                   AND EXCLUDED.seq >= indicator_latest.seq)
            """, indicatorId, value, effectiveStatus, eventAsOfMillis, seq, engineId,
            tokenEpoch, fencingToken, state.get("catalog_epoch"),
            ((Number) state.get("catalog_version")).longValue());
        if (changed > 0) {
            try {
                broadcaster.broadcast(MAPPER.writeValueAsString(Map.of(
                    "type", "indicator", "id", indicatorId, "value", value,
                    "unit", "", "status", effectiveStatus,
                    "timestampMs", eventAsOfMillis)));
            } catch (Exception ignored) {
                // UI fan-out must never fail a producer ACK path.
            }
        }
        return Map.of("indicatorId", indicatorId, "status", effectiveStatus, "seq", seq);
    }

    private void requireActiveLease(String counterpartyId, long tokenEpoch, long fencingToken) {
        Map<String, Object> lease = jdbc.query("""
            SELECT status, token_epoch, fencing_token, expires_at
            FROM indicator_lease WHERE counterparty_id=?
            """, rs -> rs.next() ? Map.of(
                "status", rs.getString(1),
                "token_epoch", rs.getLong(2),
                "fencing_token", rs.getLong(3),
                "expires_at", rs.getTimestamp(4).toInstant()) : null, counterpartyId);
        if (lease == null || !"ACTIVE".equals(lease.get("status"))) {
            throw new IllegalStateException("producer lease is not active");
        }
        if (((Number) lease.get("token_epoch")).longValue() != tokenEpoch
            || ((Number) lease.get("fencing_token")).longValue() != fencingToken) {
            throw new IllegalStateException("stale/fenced producer token");
        }
        if (((java.time.Instant) lease.get("expires_at")).isBefore(java.time.Instant.now())) {
            throw new IllegalStateException("producer lease expired");
        }
    }

    @Transactional
    public Map<String, Object> advanceTokenEpoch(String counterpartyId, String reason) {
        if (counterpartyId == null || counterpartyId.isBlank()) {
            throw new IllegalArgumentException("counterpartyId is required");
        }
        requireState(counterpartyId);
        long database = maximumTokenEpoch();
        long file;
        try {
            file = hwm.read();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
        long next = next("indicator_token_epoch_seq");
        if (file > database) {
            // Database was restored below the durable HWM: force a new epoch.
            next = Math.max(next, file + 1);
            jdbc.update("SELECT setval('indicator_token_epoch_seq', ?, true)", next);
        } else {
            next = Math.max(next, database + 1);
        }
        jdbc.update("""
            UPDATE indicator_catalog_state
            SET restore_generation = restore_generation + 1,
                token_epoch_bumped_for = ?, updated_at = now()
            WHERE counterparty_id = ?
            """, reason == null ? "" : reason, counterpartyId);
        jdbc.update("""
            UPDATE indicator_lease
            SET status='FENCED', expires_at=now(), updated_at=now()
            WHERE counterparty_id=? AND status='ACTIVE'
            """, counterpartyId);
        try {
            hwm.ensureAtLeast(next);
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("cannot persist tokenEpoch HWM", ex);
        }
        return Map.of("counterpartyId", counterpartyId, "tokenEpoch", next,
            "restoreGeneration", restoreGeneration(counterpartyId), "hwmFile", file);
    }

    public Map<String, Object> hwmStatus(String counterpartyId) {
        Map<String, Object> state = requireState(counterpartyId);
        long database = maximumTokenEpoch();
        long file;
        try {
            hwm.ensureAtLeast(database);
            file = hwm.read();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
        return Map.of("counterpartyId", counterpartyId, "hwmFile", file,
            "databaseMax", database,
            "restoreGeneration", ((Number) state.get("restore_generation")).longValue());
    }

    private long maximumTokenEpoch() {
        Long value = jdbc.queryForObject("""
            SELECT GREATEST(
              COALESCE((SELECT max(token_epoch) FROM indicator_lease), 0),
              COALESCE((SELECT max(replay_epoch) FROM indicator_engine), 0),
              COALESCE((SELECT last_value FROM indicator_token_epoch_seq), 0))
            """, Long.class);
        return value == null ? 0 : value;
    }

    private long restoreGeneration(String counterpartyId) {
        Long value = jdbc.queryForObject(
            "SELECT restore_generation FROM indicator_catalog_state WHERE counterparty_id=?",
            Long.class, counterpartyId);
        return value == null ? 0 : value;
    }

    private Map<String, Object> requireState(String counterpartyId) {
        Map<String, Object> state = jdbc.query("""
            SELECT catalog_epoch, catalog_version, restore_generation
            FROM indicator_catalog_state WHERE counterparty_id=?
            """, rs -> rs.next() ? Map.of(
                "catalog_epoch", rs.getString(1),
                "catalog_version", rs.getLong(2),
                "restore_generation", rs.getLong(3)) : null, counterpartyId);
        if (state == null) throw new IllegalArgumentException("unknown counterparty: " + counterpartyId);
        return state;
    }

    private Map<String, Object> lockState(String counterpartyId) {
        Map<String, Object> state = jdbc.query("""
            SELECT catalog_epoch, catalog_version FROM indicator_catalog_state
            WHERE counterparty_id=? FOR UPDATE
            """, rs -> rs.next() ? Map.of(
                "catalog_epoch", rs.getString(1),
                "catalog_version", rs.getLong(2)) : null, counterpartyId);
        if (state == null) throw new IllegalArgumentException("unknown counterparty: " + counterpartyId);
        return state;
    }

    private void requireOperator() {
        Integer count = jdbc.queryForObject("""
            SELECT count(*) FROM indicator_operator WHERE code='EMA' AND version=1 AND status='ACTIVE'
            """, Integer.class);
        if (count == null || count == 0) {
            throw new IllegalStateException("operator EMA/1 is not ACTIVE");
        }
    }

    private void emitSimpleEvent(String indicatorId, String counterpartyId, String event, boolean enabled) {
        Map<String, Object> state = lockState(counterpartyId);
        long version = ((Number) state.get("catalog_version")).longValue() + 1;
        String epoch = String.valueOf(state.get("catalog_epoch"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "DELTA");
        payload.put("counterpartyId", counterpartyId);
        payload.put("catalogEpoch", epoch);
        payload.put("catalogVersion", version);
        payload.put("event", event);
        payload.put("indicatorId", indicatorId);
        payload.put("enabled", enabled);
        emitOutbox(counterpartyId, epoch, version, payload);
        jdbc.update("""
            UPDATE indicator_catalog_state SET catalog_version=?, checksum=?, updated_at=now()
            WHERE counterparty_id=?
            """, version, sha(payload), counterpartyId);
    }

    private void emitOutbox(String counterpartyId, String epoch, long version,
                            Map<String, Object> payload) {
        String json = json(payload);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        String hash = IndicatorCanonicalizer.sha256Hex(bytes);
        jdbc.update("""
            INSERT INTO indicator_catalog_outbox
              (counterparty_id, catalog_epoch, catalog_version, event_type, event_count,
               checksum, operator_set_hash, payload_json, payload_jcs, payload_sha256, status)
            VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,'PENDING')
            """, counterpartyId, epoch, version, "DELTA", 1, hash,
            operatorSetHash(), json, bytes, hash);
    }

    private String operatorSetHash() {
        Map<String, Object> row = jdbc.query("""
            SELECT schema_hash, code_hash FROM indicator_operator
            WHERE code='EMA' AND version=1
            """, rs -> rs.next() ? Map.of(
                "schema", rs.getString(1), "code", rs.getString(2)) : null);
        return IndicatorCanonicalizer.sha256Hex(
            ("EMA\n1\n" + row.get("schema") + "\n" + row.get("code"))
                .getBytes(StandardCharsets.UTF_8));
    }

    private long next(String sequence) {
        Long value = jdbc.queryForObject("SELECT nextval('" + sequence + "')", Long.class);
        return value == null ? 1 : value;
    }

    private static String json(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("json serialization failed", ex);
        }
    }

    private static String sha(Object value) {
        return IndicatorCanonicalizer.sha256Hex(json(value).getBytes(StandardCharsets.UTF_8));
    }

    @Transactional
    public Map<String, Object> registerEngine(String engineId, String counterpartyId,
                                              String agentId, String hostname) {
        if (engineId == null || engineId.isBlank() || counterpartyId == null
            || counterpartyId.isBlank() || agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("engineId/counterpartyId/agentId are required");
        }
        Map<String, Object> existing = jdbc.query("""
            SELECT engine_id, replay_stream_id, replay_epoch, replay_session_id, status
            FROM indicator_engine WHERE counterparty_id=?
            """, rs -> rs.next() ? Map.of(
                "engine_id", rs.getString(1),
                "replay_stream_id", rs.getInt(2),
                "replay_epoch", rs.getLong(3),
                "replay_session_id", String.valueOf(rs.getString(4)),
                "status", rs.getString(5)) : null, counterpartyId);
        if (existing != null) {
            if (engineId.equals(existing.get("engine_id"))) return existing;
            throw new IllegalStateException("counterparty already has engine "
                + existing.get("engine_id"));
        }
        Integer stream = jdbc.queryForObject("""
            SELECT gs FROM generate_series(9001, 9999) gs
            WHERE NOT EXISTS (
              SELECT 1 FROM indicator_engine
              WHERE replay_stream_id=gs AND replay_state <> 'RECLAIMABLE')
            ORDER BY gs LIMIT 1
            """, Integer.class);
        if (stream == null) throw new IllegalStateException("no replay stream slot");
        long epoch = next("indicator_token_epoch_seq");
        String session = "replay-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO indicator_engine
              (engine_id, counterparty_id, agent_id, hostname, replay_stream_id,
               replay_channel, replay_epoch, replay_session_id, replay_state, status,
               last_heartbeat)
            VALUES (?,?,?,?,?, 'aeron:ipc', ?,?, 'ALLOCATED', 'STARTING', now())
            """, engineId, counterpartyId, agentId, hostname == null ? "" : hostname,
            stream, epoch, session);
        return Map.of("engineId", engineId, "counterpartyId", counterpartyId,
            "replayStreamId", stream, "replayEpoch", epoch,
            "replaySessionId", session, "status", "STARTING");
    }

    public Map<String, Object> heartbeat(String engineId) {
        int changed = jdbc.update("""
            UPDATE indicator_engine SET status='ACTIVE', last_heartbeat=now(), updated_at=now()
            WHERE engine_id=?
            """, engineId);
        if (changed == 0) throw new IllegalArgumentException("unknown engine: " + engineId);
        return Map.of("engineId", engineId, "status", "ACTIVE");
    }

    @Transactional
    public int sweepExpiredProducers() {
        List<String> expired = jdbc.queryForList("""
            SELECT DISTINCT counterparty_id FROM indicator_lease
            WHERE status='ACTIVE' AND expires_at < now()
            """, String.class);
        for (String counterpartyId : expired) {
            producerLost(counterpartyId);
            jdbc.update("""
                UPDATE indicator_engine SET status='FAILED', updated_at=now()
                WHERE counterparty_id=? AND status='ACTIVE'
                """, counterpartyId);
        }
        return expired.size();
    }

    @Transactional
    public Map<String, Object> producerLost(String counterpartyId) {
        int values = jdbc.update("""
            UPDATE indicator_latest l SET status='PRODUCER_LOST', reason='control producer lost',
              source='CONTROL', updated_at=now()
            FROM indicator i
            WHERE i.indicator_id=l.indicator_id AND i.counterparty_id=?
              AND l.source='PRODUCER'
            """, counterpartyId);
        jdbc.update("""
            UPDATE indicator_lease SET status='FENCED', updated_at=now()
            WHERE counterparty_id=? AND status='ACTIVE'
            """, counterpartyId);
        return Map.of("counterpartyId", counterpartyId, "latestFenced", values);
    }
}
