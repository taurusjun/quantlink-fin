package com.quantlink.fin.indicator.slice;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Latest-value KV with fencing checks. */
public final class ValueStore {
    public record Value(
        String indicatorId,
        double value,
        long asOf,
        long seq,
        long tokenEpoch,
        long fencingToken
    ) {
    }

    private final LeaseAuthority authority;
    private final Map<String, Value> values = new ConcurrentHashMap<>();

    public ValueStore(LeaseAuthority authority) {
        this.authority = authority;
    }

    public boolean publish(Lease lease, String indicatorId, double value, long asOf, long seq) {
        if (!authority.isCurrent(lease)) return false;
        Value previous = values.get(indicatorId);
        if (previous != null && asOf < previous.asOf()) return false;
        values.put(indicatorId, new Value(indicatorId, value, asOf, seq,
            lease.tokenEpoch(), lease.fencingToken()));
        return true;
    }

    public Value get(String indicatorId) {
        return values.get(indicatorId);
    }

    public Map<String, Value> values() {
        return Map.copyOf(values);
    }

    public LeaseAuthority leaseAuthority() {
        return authority;
    }
}
