package com.quantlink.fin.indicator.slice;

public interface LeaseAuthority {
    Lease acquire(String engineId);

    boolean renew(Lease lease);

    void release(Lease lease);

    boolean isCurrent(Lease lease);

    void bumpEpochAndFence();
}
