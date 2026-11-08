package com.quantlink.fin.control.ledger;

import com.quantlink.fin.control.mapper.AeronOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Minimal double-entry postings for trade cash movements.
 *
 * <p>Fees: DEBIT fee_expense / CREDIT cash.
 * <p>Realised PnL: DEBIT cash / CREDIT realised_pnl (profit), reverse for loss.
 *
 * <p>Margin is a reservation, not a cash movement; it is tracked separately in
 * accounts.margin and instrument_margins.
 */
@Service
public class LedgerService {
    private final AeronOrderMapper orders;

    public LedgerService(AeronOrderMapper orders) {
        this.orders = orders;
    }

    @Transactional
    public void recordFee(String accountId, String tradeId, double fee) {
        if (fee <= 0) return;
        if (insertPair(accountId, tradeId, "TRADE_FEE", "FEE_EXPENSE", "CASH", fee,
            "trade fee")) {
            orders.applyCashDelta(accountId, -fee);
        }
    }

    @Transactional
    public void recordRealizedPnl(String accountId, String tradeId, double pnl) {
        if (Math.abs(pnl) < 1e-9) return;
        if (pnl > 0) {
            if (insertPair(accountId, tradeId, "REALIZED_PNL", "CASH", "REALIZED_PNL", pnl,
                "realised pnl")) {
                orders.applyCashDelta(accountId, pnl);
            }
        } else {
            if (insertPair(accountId, tradeId, "REALIZED_PNL", "REALIZED_PNL", "CASH", -pnl,
                "realised pnl")) {
                orders.applyCashDelta(accountId, pnl);
            }
        }
    }

    private boolean insertPair(String accountId, String tradeId, String type,
                               String debitAccount, String creditAccount, double amount,
                               String description) {
        int debit = orders.insertLedgerEntry(accountId, tradeId, type, "DEBIT", debitAccount,
            amount, description);
        int credit = orders.insertLedgerEntry(accountId, tradeId, type, "CREDIT", creditAccount,
            amount, description);
        return debit > 0 && credit > 0;
    }
}
