package com.quantlink.fin.indicator.slice;

import java.util.concurrent.atomic.AtomicLong;

/**
 * CAS-like lease authority for the slice. tokenEpoch models a PITR/reset
 * generation; fencingToken models per-acquire ordering.
 */
public final class FakeLeaseAuthority implements LeaseAuthority {
    private final long ttlMillis;
    private final AtomicLong fencing = new AtomicLong();
    private long tokenEpoch;
    private Lease active;

    public FakeLeaseAuthority(long tokenEpoch, long ttlMillis) {
        this.tokenEpoch = tokenEpoch;
        this.ttlMillis = ttlMillis;
    }

    @Override
    public synchronized Lease acquire(String engineId) {
        long now = System.currentTimeMillis();
        if (active != null && active.expiresAtMillis() > now) {
            return null;
        }
        active = new Lease(engineId, tokenEpoch, fencing.incrementAndGet(), now + ttlMillis);
        return active;
    }

    @Override
    public synchronized boolean renew(Lease lease) {
        if (!isCurrent(lease)) return false;
        active = new Lease(lease.engineId(), lease.tokenEpoch(), lease.fencingToken(),
            System.currentTimeMillis() + ttlMillis);
        return true;
    }

    @Override
    public synchronized void release(Lease lease) {
        if (isCurrent(lease)) active = null;
    }

    @Override
    public synchronized boolean isCurrent(Lease lease) {
        return lease != null
            && active != null
            && active.engineId().equals(lease.engineId())
            && active.tokenEpoch() == lease.tokenEpoch()
            && active.fencingToken() == lease.fencingToken()
            && active.expiresAtMillis() > System.currentTimeMillis();
    }

    @Override
    public synchronized void bumpEpochAndFence() {
        tokenEpoch++;
        active = null;
    }

    public synchronized Lease current() {
        return active;
    }
}
