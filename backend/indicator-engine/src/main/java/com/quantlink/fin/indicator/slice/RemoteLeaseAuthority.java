package com.quantlink.fin.indicator.slice;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/** LeaseAuthority backed by control-plane lease/fencing endpoints. */
public final class RemoteLeaseAuthority implements LeaseAuthority {
    private final ControlPlaneIndicatorClient client;
    private final String counterpartyId;
    private final String agentId;
    private final long ttlSeconds;
    private Lease lease;
    private Instant expiresAt = Instant.EPOCH;

    public RemoteLeaseAuthority(ControlPlaneIndicatorClient client, String counterpartyId,
                                String agentId, long ttlSeconds) {
        this.client = client;
        this.counterpartyId = counterpartyId;
        this.agentId = agentId;
        this.ttlSeconds = ttlSeconds;
    }

    @Override
    public synchronized Lease acquire(String engineId) {
        JsonNode node = client.acquireLease(counterpartyId, engineId, agentId, ttlSeconds);
        lease = new Lease(engineId, node.path("tokenEpoch").asLong(),
            node.path("fencingToken").asLong(), Instant.now().plusSeconds(ttlSeconds).toEpochMilli());
        expiresAt = Instant.now().plusSeconds(ttlSeconds);
        return lease;
    }

    @Override
    public synchronized boolean renew(Lease ignored) {
        if (!isCurrent(lease)) return false;
        client.renewLease(counterpartyId, lease.engineId(), lease.fencingToken(), ttlSeconds);
        expiresAt = Instant.now().plusSeconds(ttlSeconds);
        lease = new Lease(lease.engineId(), lease.tokenEpoch(), lease.fencingToken(),
            expiresAt.toEpochMilli());
        return true;
    }

    @Override
    public synchronized void release(Lease ignored) {
        if (lease != null) {
            client.releaseLease(counterpartyId, lease.engineId(), lease.fencingToken());
            lease = null;
            expiresAt = Instant.EPOCH;
        }
    }

    @Override
    public synchronized boolean isCurrent(Lease candidate) {
        return candidate != null && lease != null
            && candidate.engineId().equals(lease.engineId())
            && candidate.tokenEpoch() == lease.tokenEpoch()
            && candidate.fencingToken() == lease.fencingToken()
            && expiresAt.isAfter(Instant.now());
    }

    @Override
    public synchronized void bumpEpochAndFence() {
        lease = null;
        expiresAt = Instant.EPOCH;
    }
}
