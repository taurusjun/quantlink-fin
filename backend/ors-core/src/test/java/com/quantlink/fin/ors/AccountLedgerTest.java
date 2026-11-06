package com.quantlink.fin.ors;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccountLedgerTest {
    @Test
    void fillsUpdateCashPositionFeesAndMargin() {
        AccountLedger ledger = new AccountLedger(1_000_000, 0.10);
        InstrumentRegistry.Instrument instrument = new InstrumentRegistry.Instrument(
            "au2612", "SHFE", "au", InstrumentRegistry.Type.FUTURE,
            null, 0, 0, null, 10, 0.02, 1);

        ledger.applyFill("TEST-001", instrument, AccountLedger.Side.BUY, 100, 2, 2);
        AccountLedger.Account afterBuy = ledger.account("TEST-001");
        assertEquals(997_998, afterBuy.balance(), 1e-9);
        assertEquals(200, afterBuy.margin(), 1e-9);
        assertEquals(997_798, afterBuy.available(), 1e-9);
        assertEquals(2, ledger.position("TEST-001", "au2612").netQty());

        ledger.mark("au2612", 110);
        ledger.applyFill("TEST-001", instrument, AccountLedger.Side.SELL, 110, 1, 1);
        AccountLedger.Account afterSell = ledger.account("TEST-001");
        assertEquals(999_097, afterSell.balance(), 1e-9);
        assertEquals(110, afterSell.margin(), 1e-9);
        assertEquals(1, ledger.position("TEST-001", "au2612").netQty());
        assertEquals(10, afterSell.realisedPnl(), 1e-9);
    }
}
