package com.quantlink.fin.ors;

import com.quantlink.fin.aeron.MarketDataMessage;
import com.quantlink.fin.sim.SimExchange;
import com.quantlink.fin.sim.SimOrderRequest;
import com.quantlink.fin.sim.SimSide;
import com.quantlink.fin.sim.SimTimeInForce;

/**
 * Small local throughput benchmark. Not a JMH benchmark; used for the
 * pre-production sanity check and regression trend.
 */
// CLI output: intentionally uses stdout/stderr, not application logging.
public final class OrsBench {
    public static void main(String[] args) {
        int orders = Integer.parseInt(args.length > 0 ? args[0] : "100000");
        InstrumentRegistry registry = new InstrumentRegistry();
        registry.add(new InstrumentRegistry.Instrument(
            "au2612", "SHFE", "au", InstrumentRegistry.Type.FUTURE,
            null, 0, 0, null, 1000, 0.02, 1));
        AccountLedger ledger = new AccountLedger(1_000_000, 0.1);
        OrsCore core = new OrsCore(registry, ledger, 0.0001);
        core.registerExchange("SHFE", new SimExchangeAdapter("SHFE-SIM", new SimExchange(1_000_000, 0)));

        core.onMarketData(new MarketDataMessage(
            "au2612", 1L, 918.42, 0, 0,
            new double[]{918.40, 0, 0, 0, 0}, new int[]{1_000_000, 0, 0, 0, 0},
            new double[]{918.44, 0, 0, 0, 0}, new int[]{1_000_000, 0, 0, 0, 0}, false));

        long start = System.nanoTime();
        for (int i = 0; i < orders; i++) {
            core.submit(new SimOrderRequest(i + 1, "au2612", SimSide.BUY, 918.44, 1,
                false, SimTimeInForce.FAK), System.nanoTime());
        }
        long elapsed = System.nanoTime() - start;
        double seconds = elapsed / 1_000_000_000.0;
        System.out.printf("orders=%d elapsed_ms=%.2f throughput=%.0f orders/s position=%d cash=%.2f%n",
            orders, elapsed / 1_000_000.0, orders / seconds,
            ledger.position("TEST-001", "au2612").netQty(), ledger.account("TEST-001").balance());
    }
}
