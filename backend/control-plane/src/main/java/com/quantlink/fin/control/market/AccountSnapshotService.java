package com.quantlink.fin.control.market;

import com.quantlink.fin.control.mapper.AccountSnapshotMapper;
import org.springframework.stereotype.Service;

import java.util.Map;

/** Persists authoritative venue account-equity snapshots for reconciliation. */
@Service
public class AccountSnapshotService {
    private final AccountSnapshotMapper mapper;

    public AccountSnapshotService(AccountSnapshotMapper mapper) {
        this.mapper = mapper;
    }

    public void record(String accountId, double balance, double available, double margin,
                       double commission, long snapshotAtNanos) {
        if (accountId == null || accountId.isBlank() || snapshotAtNanos <= 0) return;
        mapper.insert(accountId, balance, available, margin, commission, snapshotAtNanos);
        Map<String, Object> pnl = mapper.pnlComponents(accountId, snapshotAtNanos);
        double realized = pnl == null ? 0 : number(pnl.get("realized"));
        double fees = pnl == null ? 0 : number(pnl.get("fees"));
        mapper.insertPnlSnapshot(accountId, balance, available, margin, commission,
            realized, fees, snapshotAtNanos);
    }

    public Map<String, Object> latest(String accountId) {
        return mapper.latest(accountId);
    }

    private static double number(Object value) {
        return value instanceof Number number ? number.doubleValue() : 0;
    }
}
