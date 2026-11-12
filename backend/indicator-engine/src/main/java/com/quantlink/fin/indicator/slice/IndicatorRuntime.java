package com.quantlink.fin.indicator.slice;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * P3 runtime scaffold: register, acquire lease, load catalog, apply deltas,
 * ACK, and delegate events to the single-writer IndicatorEngine.
 */
public final class IndicatorRuntime implements AutoCloseable {
    private final IndicatorEngine engine;
    private final Archive archive;
    private final ControlPlaneIndicatorClient client;
    private final RemoteLeaseAuthority leases;
    private final String engineId;
    private final String counterpartyId;
    private final String agentId;
    private Lease lease;
    private long catalogVersion;
    private PendingAck pendingAck;

    public IndicatorRuntime(Archive archive, ValueStore values,
                            ControlPlaneIndicatorClient client,
                            String counterpartyId, String engineId, String agentId,
                            long ttlSeconds) {
        this.archive = archive;
        this.client = client;
        this.engineId = engineId;
        this.counterpartyId = counterpartyId;
        this.agentId = agentId;
        this.leases = new RemoteLeaseAuthority(client, counterpartyId, agentId, ttlSeconds);
        this.engine = new IndicatorEngine(archive, leases, values);
    }

    public synchronized void start() {
        client.register(engineId, counterpartyId, agentId);
        lease = leases.acquire(engineId);
        engine.start(lease);
        engine.seedLiveCut(archive.lastCut());
        for (IndicatorSpec spec : loadCatalog()) {
            engine.addIndicator(spec);
        }
        applyAndAckDelta();
        client.heartbeat(engineId);
    }

    public synchronized void start(MarketDataFeed feed) {
        start();
        feed.subscribe(this::onEvent);
    }

    public synchronized void onEvent(MarketEvent event) {
        engine.onEvent(event);
        if (pendingAck != null && hasReadyValue()) {
            client.ack(engineId, counterpartyId, "engine-" + engineId + "-" + pendingAck.version,
                pendingAck.deltaId, pendingAck.epoch, pendingAck.version, "READY",
                pendingAck.checksum, "");
            pendingAck = null;
        }
    }

    public synchronized EngineSnapshot.Snapshot snapshot() {
        return engine.snapshot();
    }

    public synchronized void renew() {
        if (lease == null || !leases.renew(lease)) {
            throw new IllegalStateException("lease renewal failed");
        }
    }

    private List<IndicatorSpec> loadCatalog() {
        JsonNode rows = client.catalog(counterpartyId);
        List<IndicatorSpec> out = new ArrayList<>();
        for (JsonNode row : rows) {
            JsonNode spec = row.has("spec_json") ? read(row.get("spec_json").asText()) : row;
            String timeframe = spec.path("timeframe").asText("1m");
            if (!"1m".equals(timeframe)) {
                continue;
            }
            out.add(new IndicatorSpec(
                spec.path("indicatorId").asText(row.path("indicator_id").asText()),
                spec.path("counterpartyId").asText(counterpartyId),
                spec.path("exchange").asText("SHFE"),
                spec.path("instrumentId").asText(),
                timeframe,
                spec.path("params").path("period").asInt(13)));
        }
        return out;
    }

    private void applyAndAckDelta() {
        JsonNode rows = client.delta(counterpartyId, catalogVersion);
        for (JsonNode row : rows) {
            long version = row.path("catalog_version").asLong();
            long deltaId = row.path("id").asLong();
            String epoch = row.path("catalog_epoch").asText();
            String checksum = row.path("payload_sha256").asText();
            client.ack(engineId, counterpartyId, "engine-" + engineId + "-" + version,
                deltaId, epoch, version, "APPLIED", checksum, "");
            pendingAck = new PendingAck(deltaId, epoch, version, checksum);
            catalogVersion = Math.max(catalogVersion, version);
        }
    }

    private boolean hasReadyValue() {
        return catalogVersion > 0;
    }

    private record PendingAck(long deltaId, String epoch, long version, String checksum) {
    }

    private static JsonNode read(String json) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
        } catch (Exception ex) {
            throw new IllegalStateException("invalid catalog spec", ex);
        }
    }

    @Override
    public void close() {
        if (lease != null) leases.release(lease);
    }
}
